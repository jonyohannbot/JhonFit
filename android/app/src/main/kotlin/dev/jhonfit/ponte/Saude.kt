package dev.jhonfit.ponte

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlin.reflect.KClass

/** Conversa com o Health Connect, que por sua vez sincroniza com o Samsung Health. */
class Saude(private val context: Context) {
    val cliente by lazy { HealthConnectClient.getOrCreate(context) }
    private val zona: ZoneId get() = ZoneId.systemDefault()

    companion object {
        val ESCREVER_TREINO = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val ESCREVER_PESO = HealthPermission.getWritePermission(WeightRecord::class)
        val ESCREVER_GORDURA = HealthPermission.getWritePermission(BodyFatRecord::class)
        const val SEGUNDO_PLANO = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
        private fun ler(tipo: KClass<out Record>) = HealthPermission.getReadPermission(tipo)
        val PERMISSOES = setOf(
            ESCREVER_TREINO, ESCREVER_PESO, ESCREVER_GORDURA,
            ler(ExerciseSessionRecord::class), ler(StepsRecord::class), ler(SleepSessionRecord::class),
            ler(HeartRateRecord::class), ler(WeightRecord::class), ler(BodyFatRecord::class),
        )
        fun disponivel(context: Context) = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }

    fun permissoesAPedir(): Set<String> {
        val segundoPlano = cliente.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)
        return if (segundoPlano == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) PERMISSOES + SEGUNDO_PLANO else PERMISSOES
    }
    suspend fun concedidas(): Set<String> = cliente.permissionController.getGrantedPermissions()

    /* ---------------- JhonFit → Samsung Health ---------------- */

    private fun offset(quando: Instant) = zona.rules.getOffset(quando)

    /* O id do JhonFit vai junto: gravar de novo ATUALIZA o registro em vez de criar outro. */
    suspend fun gravarTreino(t: Treino) {
        cliente.insertRecords(listOf(ExerciseSessionRecord(
            startTime = t.inicio, startZoneOffset = offset(t.inicio), endTime = t.fim, endZoneOffset = offset(t.fim),
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, title = t.nome, notes = t.resumo,
            metadata = Metadata.activelyRecorded(
                clientRecordId = "treino-${t.id}", clientRecordVersion = System.currentTimeMillis(), device = Device(type = Device.TYPE_PHONE)),
        )))
    }
    suspend fun apagarTreinos(ids: List<String>) =
        cliente.deleteRecords(ExerciseSessionRecord::class, emptyList(), ids.map { "treino-$it" })

    suspend fun gravarPeso(p: Peso, comGordura: Boolean) {
        val quando = horaDoPeso(p.dia, zona, Instant.now())
        fun meta(id: String) = Metadata.manualEntry(clientRecordId = id, clientRecordVersion = System.currentTimeMillis())
        cliente.insertRecords(listOf(WeightRecord(time = quando, zoneOffset = offset(quando), weight = Mass.kilograms(p.kg), metadata = meta("peso-${p.id}"))))
        if (!comGordura) return
        if (p.gordura != null) cliente.insertRecords(listOf(BodyFatRecord(time = quando, zoneOffset = offset(quando), percentage = Percentage(p.gordura), metadata = meta("gordura-${p.id}"))))
        else cliente.deleteRecords(BodyFatRecord::class, emptyList(), listOf("gordura-${p.id}"))
    }
    suspend fun apagarPesos(ids: List<String>, comGordura: Boolean) {
        cliente.deleteRecords(WeightRecord::class, emptyList(), ids.map { "peso-$it" })
        if (comGordura) cliente.deleteRecords(BodyFatRecord::class, emptyList(), ids.map { "gordura-$it" })
    }

    /* ---------------- Samsung Health → JhonFit ---------------- */

    private suspend inline fun <reified T : Record> ler(de: Instant, ate: Instant): List<T> {
        val tudo = mutableListOf<T>()
        var pagina: String? = null
        do {
            val r = cliente.readRecords(ReadRecordsRequest(T::class, TimeRangeFilter.between(de, ate), pageToken = pagina))
            tudo += r.records; pagina = r.pageToken
        } while (!pagina.isNullOrEmpty())
        return tudo
    }

    /** Exercícios registrados por outros apps (ex.: o relógio, via Samsung Health). */
    suspend fun treinosDeOutrosApps(de: Instant, ate: Instant): List<Intervalo> =
        ler<ExerciseSessionRecord>(de, ate).filter { it.metadata.dataOrigin.packageName != context.packageName }.map { Intervalo(it.startTime, it.endTime) }

    suspend fun lerDias(desde: LocalDate, hoje: LocalDate, ok: Set<String>): List<DiaDeSaude> {
        val dias = generateSequence(desde) { it.plusDays(1) }.takeWhile { it <= hoje }.associateWith { DiaDeSaude(it) }.toMutableMap()
        fun mudar(dia: LocalDate, f: (DiaDeSaude) -> DiaDeSaude) { dias[dia]?.let { dias[dia] = f(it) } }
        val inicio = desde.atStartOfDay(zona).toInstant()
        val agora = Instant.now()

        // Passos e batimentos: o próprio Health Connect agrega por dia e elimina repetição entre celular e relógio.
        val metricas = buildSet {
            if (ler(StepsRecord::class) in ok) add(StepsRecord.COUNT_TOTAL)
            if (ler(HeartRateRecord::class) in ok) { add(HeartRateRecord.BPM_MIN); add(HeartRateRecord.BPM_AVG); add(HeartRateRecord.BPM_MAX) }
        }
        if (metricas.isNotEmpty()) cliente.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
            metrics = metricas, timeRangeFilter = TimeRangeFilter.between(desde.atStartOfDay(), hoje.plusDays(1).atStartOfDay()), timeRangeSlicer = Period.ofDays(1),
        )).forEach { g ->
            mudar(g.startTime.toLocalDate()) {
                it.copy(passos = g.result[StepsRecord.COUNT_TOTAL], fcMin = g.result[HeartRateRecord.BPM_MIN], fcMedia = g.result[HeartRateRecord.BPM_AVG], fcMax = g.result[HeartRateRecord.BPM_MAX])
            }
        }

        // Sono: conta no dia em que a pessoa acordou, descontando o tempo acordado.
        if (ler(SleepSessionRecord::class) in ok) {
            val acordado = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)
            sonoPorDia(ler<SleepSessionRecord>(inicio, agora).map { s ->
                val fora = s.stages.filter { it.stage in acordado }.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
                Sono(s.metadata.dataOrigin.packageName, s.endTime.atZone(zona).toLocalDate(), Duration.between(s.startTime, s.endTime).toMinutes() - fora)
            }).forEach { (dia, min) -> mudar(dia) { it.copy(sonoMin = min) } }
        }

        // Peso e gordura: o último do dia, ignorando o que esta própria ponte gravou.
        if (ler(WeightRecord::class) in ok) ler<WeightRecord>(inicio, agora).filter { it.metadata.dataOrigin.packageName != context.packageName }
            .sortedBy { it.time }.forEach { p -> mudar(p.time.atZone(zona).toLocalDate()) { it.copy(pesoKg = p.weight.inKilograms) } }
        if (ler(BodyFatRecord::class) in ok) ler<BodyFatRecord>(inicio, agora).filter { it.metadata.dataOrigin.packageName != context.packageName }
            .sortedBy { it.time }.forEach { g -> mudar(g.time.atZone(zona).toLocalDate()) { it.copy(gordura = g.percentage.value) } }

        return dias.values.filterNot { it.vazio }
    }

    fun podeLer(ok: Set<String>, tipo: KClass<out Record>) = ler(tipo) in ok
}
