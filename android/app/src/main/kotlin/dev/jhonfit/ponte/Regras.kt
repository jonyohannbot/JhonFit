package dev.jhonfit.ponte

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/* Regras puras da ponte: sem Android e sem rede, para poderem ser testadas sozinhas. */

/** Prefixo dos registros de peso que o app web criou a partir do Samsung Health. Eles nunca voltam para lá. */
const val PREFIXO_IMPORTADO = "hc-"

data class Treino(val id: String, val nome: String, val inicio: Instant, val fim: Instant, val resumo: String)
data class Peso(val id: String, val dia: LocalDate, val kg: Double, val gordura: Double?)
data class Intervalo(val inicio: Instant, val fim: Instant)
data class Sono(val origem: String, val dia: LocalDate, val minutos: Long)
data class DiaDeSaude(
    val dia: LocalDate, val passos: Long? = null, val sonoMin: Long? = null,
    val fcMin: Long? = null, val fcMedia: Long? = null, val fcMax: Long? = null,
    val pesoKg: Double? = null, val gordura: Double? = null,
) {
    val vazio get() = listOf(passos, sonoMin, fcMedia, pesoKg, gordura).all { it == null }
}

/** O app web grava números como número ou como texto com vírgula ("80,5"). */
fun numero(v: Any?): Double = when (v) {
    is Number -> v.toDouble()
    is String -> v.trim().replace(',', '.').toDoubleOrNull() ?: 0.0
    else -> 0.0
}

private fun JSONArray?.objetos(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

fun lerTreinos(dados: JSONObject, desde: Instant, agora: Instant): List<Treino> =
    dados.optJSONArray("sessions").objetos().mapNotNull { s ->
        val id = s.optString("id")
        val inicio = Instant.ofEpochMilli(s.optLong("start"))
        val fim = Instant.ofEpochMilli(s.optLong("end"))
        if (id.isEmpty() || inicio < desde || fim <= inicio || fim > agora) return@mapNotNull null
        val itens = s.optJSONArray("items").objetos()
        val series = itens.flatMap { it.optJSONArray("sets").objetos() }
        val volume = series.sumOf { numero(it.opt("w")) * numero(it.opt("r")) }.toLong()
        Treino(id, s.optString("name").ifBlank { "Treino" }, inicio, fim,
            "${itens.size} exercícios, ${series.size} séries, $volume kg de volume (JhonFit)")
    }

/** Só a gordura MEDIDA vai para o Samsung Health; a estimada por fórmula fica no JhonFit. */
fun lerPesos(dados: JSONObject, desde: LocalDate, hoje: LocalDate): List<Peso> =
    dados.optJSONArray("body").objetos().mapNotNull { b ->
        val id = b.optString("id")
        val dia = runCatching { LocalDate.parse(b.optString("date")) }.getOrNull()
        val kg = numero(b.opt("weight"))
        if (id.isEmpty() || id.startsWith(PREFIXO_IMPORTADO) || dia == null || dia < desde || dia > hoje || kg !in 20.0..400.0) return@mapNotNull null
        Peso(id, dia, kg, numero(b.opt("bfManual")).takeIf { it > 2 && it < 70 })
    }

/** Horário do registro de peso: meio-dia, ou agora se ainda não deu meio-dia (o Health Connect recusa o futuro). */
fun horaDoPeso(dia: LocalDate, zona: ZoneId, agora: Instant): Instant =
    minOf(dia.atTime(12, 0).atZone(zona).toInstant(), agora)

/** O relógio já registrou este treino? Verdadeiro quando outro app cobre pelo menos metade da duração. */
fun jaRegistrado(t: Treino, outros: List<Intervalo>): Boolean {
    val metade = (t.fim.toEpochMilli() - t.inicio.toEpochMilli()) / 2
    return outros.any { minOf(it.fim, t.fim).toEpochMilli() - maxOf(it.inicio, t.inicio).toEpochMilli() >= metade }
}

/** Dois apps podem registrar a mesma noite: soma por app e fica com o que registrou mais, sem somar um com o outro. */
fun sonoPorDia(sonos: List<Sono>): Map<LocalDate, Long> =
    sonos.groupBy { it.dia }.mapValues { (_, doDia) -> doDia.groupBy { it.origem }.values.maxOf { o -> o.sumOf { it.minutos } } }

/** O que mudou desde o último envio. [enviados] guarda, para cada id, o conteúdo que foi enviado. */
data class Mudancas(val enviar: List<String>, val apagar: List<String>)
fun compararEnvios(atuais: Map<String, String>, enviados: Map<String, String>, todosNoJhonFit: Set<String>) = Mudancas(
    enviar = atuais.filter { (id, conteudo) -> enviados[id] != conteudo }.keys.toList(),
    apagar = enviados.keys.filter { it !in todosNoJhonFit },
)

fun idsDe(dados: JSONObject, lista: String): Set<String> =
    dados.optJSONArray(lista).objetos().map { it.optString("id") }.toSet()

fun paraJson(dias: List<DiaDeSaude>, usuario: String, agora: Instant) = JSONArray(dias.map { d ->
    fun n(v: Any?) = v ?: JSONObject.NULL
    JSONObject().put("user_id", usuario).put("day", d.dia.toString())
        .put("steps", n(d.passos)).put("sleep_min", n(d.sonoMin))
        .put("hr_min", n(d.fcMin)).put("hr_avg", n(d.fcMedia)).put("hr_max", n(d.fcMax))
        .put("weight", n(d.pesoKg)).put("body_fat", n(d.gordura)).put("updated_at", agora.toString())
})
