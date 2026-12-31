package dev.jhonfit.ponte

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class RegrasTest {
    private val agora = Instant.parse("2027-01-10T15:00:00Z")
    private val hoje = LocalDate.parse("2027-01-10")
    private val h = 3_600_000L
    private fun em(horas: Long) = agora.toEpochMilli() + horas * h

    @Test fun `le treinos validos com resumo e ignora antigos, vazios e futuros`() {
        val d = JSONObject("""{"sessions":[
            {"id":"a","name":"Perna","start":${em(-3)},"end":${em(-2)},"items":[{"sets":[{"w":"42,5","r":10},{"w":40,"r":"10"}]}]},
            {"id":"velho","name":"x","start":${em(-2000)},"end":${em(-1999)},"items":[]},
            {"id":"zero","name":"x","start":${em(-2)},"end":${em(-2)},"items":[]},
            {"id":"futuro","name":"x","start":${em(-1)},"end":${em(1)},"items":[]}]}""")
        val t = lerTreinos(d, Instant.ofEpochMilli(em(-700)), agora)
        assertEquals(listOf("a"), t.map { it.id })
        assertEquals("1 exercícios, 2 séries, 825 kg de volume (JhonFit)", t[0].resumo)
    }

    @Test fun `peso importado do Samsung nao volta e gordura estimada nao vai`() {
        val d = JSONObject("""{"body":[
            {"id":"m","date":"2027-01-09","weight":"80,5","bf":21.3,"bfManual":""},
            {"id":"b","date":"2027-01-10","weight":80,"bfManual":20},
            {"id":"hc-2027-01-08","date":"2027-01-08","weight":81}]}""")
        assertEquals(listOf(Peso("m", LocalDate.parse("2027-01-09"), 80.5, null), Peso("b", hoje, 80.0, 20.0)), lerPesos(d, hoje.minusDays(29), hoje))
    }

    @Test fun `dados vazios nao quebram`() {
        assertTrue(lerTreinos(JSONObject(), agora, agora).isEmpty())
        assertTrue(lerPesos(JSONObject(), hoje, hoje).isEmpty())
    }

    @Test fun `peso de hoje nunca fica no futuro`() {
        val sp = ZoneId.of("America/Sao_Paulo")
        val manha = Instant.parse("2027-01-10T10:00:00Z")
        assertEquals(manha, horaDoPeso(hoje, sp, manha))
        assertEquals(Instant.parse("2027-01-09T15:00:00Z"), horaDoPeso(hoje.minusDays(1), sp, manha))
    }

    @Test fun `reconhece treino que o relogio ja registrou`() {
        val t = Treino("a", "x", Instant.ofEpochMilli(em(-2)), Instant.ofEpochMilli(em(-1)), "")
        fun i(de: Long, ate: Long) = Intervalo(t.inicio.plusSeconds(de * 60), t.inicio.plusSeconds(ate * 60))
        assertTrue(jaRegistrado(t, listOf(i(5, 58))))
        assertFalse(jaRegistrado(t, listOf(i(-30, 10), i(70, 90))))
    }

    @Test fun `sono de dois apps na mesma noite nao e somado`() {
        val s = listOf(Sono("samsung", hoje, 400), Sono("samsung", hoje, 30), Sono("outro", hoje, 410))
        assertEquals(mapOf(hoje to 430L), sonoPorDia(s))
    }

    @Test fun `envia novos e alterados e apaga so o que sumiu do JhonFit`() {
        val m = compararEnvios(mapOf("novo" to "1", "igual" to "1", "mudou" to "2"), mapOf("igual" to "1", "mudou" to "1", "sumiu" to "1", "antigo" to "1"), setOf("novo", "igual", "mudou", "antigo"))
        assertEquals(listOf("novo", "mudou"), m.enviar)
        assertEquals(listOf("sumiu"), m.apagar)
    }

    @Test fun `json tem as mesmas chaves em todos os dias`() {
        val j = paraJson(listOf(DiaDeSaude(hoje, passos = 5), DiaDeSaude(hoje, pesoKg = 80.0)), "u", agora)
        assertEquals(j.getJSONObject(0).keys().asSequence().toSet(), j.getJSONObject(1).keys().asSequence().toSet())
        assertTrue(j.getJSONObject(0).isNull("weight"))
    }
}
