package dev.jhonfit.ponte

import android.content.Context
import androidx.core.content.edit
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class Sincronizador(private val context: Context) {
    private val nuvem = Supabase(context)
    private val saude = Saude(context)
    private val estado = context.getSharedPreferences("estado", Context.MODE_PRIVATE)

    val ultimoResultado: String get() = estado.getString("resultado", null) ?: "Ainda não sincronizou."

    suspend fun sincronizar(emSegundoPlano: Boolean): String = TRAVA.withLock {
        try {
            executar(emSegundoPlano).also { registrar(it) }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            registrar(if (e is IOException) "Sem conexão. Vou tentar de novo depois." else e.message ?: "Algo deu errado.")
            throw e
        }
    }
    private fun registrar(texto: String) {
        val hora = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.forLanguageTag("pt-BR")).format(java.util.Date())
        estado.edit { putString("resultado", "$hora · $texto") }
    }

    private suspend fun executar(emSegundoPlano: Boolean): String {
        val usuario = nuvem.usuario ?: throw PrecisaEntrar()
        val ok = saude.concedidas()
        val agora = Instant.now()
        val hoje = LocalDate.now()
        val desde = hoje.minusDays(DIAS)
        val inicio = desde.atStartOfDay(ZoneId.systemDefault()).toInstant()
        val podeLer = !emSegundoPlano || Saude.SEGUNDO_PLANO in ok
        var treinos = 0; var pesos = 0; var dias = 0

        val dados = nuvem.dadosDoApp()
        if (dados != null && Saude.ESCREVER_TREINO in ok) {
            val atuais = lerTreinos(dados, inicio, agora).associateBy { it.id }
            val enviados = lerEnviados(usuario, "treinos")
            val m = compararEnvios(atuais.mapValues { it.value.toString() }, enviados, idsDe(dados, "sessions"))
            val outros = if (podeLer && m.enviar.isNotEmpty() && saude.podeLer(ok, ExerciseSessionRecord::class)) saude.treinosDeOutrosApps(inicio, agora) else emptyList()
            for (id in m.enviar) {
                val t = atuais.getValue(id)
                if (id !in enviados && jaRegistrado(t, outros)) continue   // o relógio já registrou
                saude.gravarTreino(t); enviados[id] = t.toString(); treinos++
                gravarEnviados(usuario, "treinos", enviados)
            }
            if (m.apagar.isNotEmpty()) { saude.apagarTreinos(m.apagar); m.apagar.forEach(enviados::remove); gravarEnviados(usuario, "treinos", enviados) }
        }
        if (dados != null && Saude.ESCREVER_PESO in ok) {
            val gordura = Saude.ESCREVER_GORDURA in ok
            val atuais = lerPesos(dados, desde, hoje).associateBy { it.id }
            val enviados = lerEnviados(usuario, "pesos")
            val m = compararEnvios(atuais.mapValues { it.value.toString() }, enviados, idsDe(dados, "body"))
            for (id in m.enviar) {
                val p = atuais.getValue(id)
                saude.gravarPeso(p, gordura); enviados[id] = p.toString(); pesos++
                gravarEnviados(usuario, "pesos", enviados)
            }
            if (m.apagar.isNotEmpty()) { saude.apagarPesos(m.apagar, gordura); m.apagar.forEach(enviados::remove); gravarEnviados(usuario, "pesos", enviados) }
        }
        if (podeLer) {
            val lidos = saude.lerDias(desde, hoje, ok)
            if (lidos.isNotEmpty()) nuvem.gravarSaude(paraJson(lidos, usuario, agora))
            dias = lidos.size
        }
        return "Enviados: $treinos treinos e $pesos pesos. Recebidos: $dias dias de saúde."
    }

    private fun lerEnviados(usuario: String, tipo: String): MutableMap<String, String> {
        val j = JSONObject(estado.getString("$tipo.$usuario", null) ?: "{}")
        return j.keys().asSequence().associateWith { j.getString(it) }.toMutableMap()
    }
    private fun gravarEnviados(usuario: String, tipo: String, m: Map<String, String>) =
        estado.edit { putString("$tipo.$usuario", JSONObject(m).toString()) }

    companion object {
        /** O Health Connect só libera leitura de 30 dias antes da permissão; usamos a mesma janela nos dois sentidos. */
        const val DIAS = 29L
        private val TRAVA = Mutex()   // tela e segundo plano nunca sincronizam ao mesmo tempo

        fun agendar(context: Context) = WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "sincronizar", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<Tarefa>(3, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        fun cancelar(context: Context) = WorkManager.getInstance(context).cancelUniqueWork("sincronizar")
    }
}

class Tarefa(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        if (Saude.disponivel(applicationContext)) Sincronizador(applicationContext).sincronizar(emSegundoPlano = true)
        Result.success()
    } catch (e: CancellationException) { throw e
    } catch (e: IOException) { Result.retry()
    } catch (e: Exception) { Result.success()   // o motivo fica visível na tela; a próxima execução tenta de novo
    }
}
