package dev.fluwy.app.scheduler

import dev.fluwy.app.agent.ScheduleDraft
import dev.fluwy.app.data.Repeat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class NaturalScheduleTest {
    private val z = ZoneId.of("America/Sao_Paulo")
    private val now = LocalDateTime.of(2026, 12, 1, 10, 0).atZone(z).toInstant().toEpochMilli() // terça
    private fun p(s: String) = NaturalSchedule.parse(s, now, z).getOrThrow()
    private fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(z).toLocalDateTime()

    @Test fun frequencias() {
        assertEquals("0 8 * * *", p("todo dia às 8h me mande as notícias de IA").cron)
        assertEquals("30 9 * * 1", p("toda segunda às 9h30").cron)
        assertEquals("0 19 * * 1,3,5", p("todas as segundas, quartas e sextas às 7 da noite").cron)
        assertEquals("0 7 * * 1-5", p("dias úteis às 07:00").cron)
        assertEquals("0 10 5 * *", p("todo mês dia 5 às 10h").cron)
        assertEquals("0 10 5 * *", p("todo dia 5 às 10h").cron)
        assertEquals(NaturalSchedule.Freq.HOURLY, p("a cada hora").freq)
        assertEquals("0 8 * * 1", p("cron: 0 8 * * 1").cron)
        assertTrue(NaturalSchedule.parse("cron: 99 * * * *", now, z).isFailure)
    }

    @Test fun umaVez() {
        val a = p("amanhã às 15h")
        assertEquals(Repeat.ONCE, a.repeat); assertEquals(LocalDateTime.of(2026, 12, 2, 15, 0), local(a.startAt))
        assertEquals(LocalDateTime.of(2026, 12, 10, 9, 0), local(p("dia 10/12 às 9h").startAt))
        assertEquals(LocalDateTime.of(2026, 12, 1, 18, 0), local(p("hoje às 18h").startAt))
        assertTrue(NaturalSchedule.parse("hoje às 8h", now, z).isFailure) // já passou
        assertEquals(LocalDateTime.of(2026, 12, 2, 9, 0), local(p("às 9h").startAt)) // hoje já passou → amanhã
        assertEquals(LocalDateTime.of(2026, 12, 7, 9, 0), local(p("na segunda às 9h").startAt))
        assertTrue(NaturalSchedule.parse("quando der", now, z).isFailure)
    }

    @Test fun rascunhoComPreviaEProximas() {
        val a = Json.parseToJsonElement("""{"title":"Notícias","prompt":"Resuma as notícias de IA","when":"todo dia às 8h"}""") as JsonObject
        val t = ScheduleDraft.build(a, "s1", null, now, z).getOrThrow()
        assertEquals("0 8 * * *", t.cron); assertEquals("s1", t.sourceSessionId)
        val prev = ScheduleDraft.preview(t, now, z)
        assertTrue(prev, prev.contains("Notícias") && prev.contains("próximas"))
        assertEquals(LocalDateTime.of(2026, 12, 2, 8, 0), local(ScheduleCalc.next(t, now, z)!!))
        assertTrue(ScheduleDraft.build(Json.parseToJsonElement("""{"title":"x","prompt":"y"}""") as JsonObject, null, null, now, z).isFailure)
        val edit = ScheduleDraft.build(Json.parseToJsonElement("""{"when":"toda sexta às 18h"}""") as JsonObject, null, null, now, z, base = t).getOrThrow()
        assertEquals("0 18 * * 5", edit.cron); assertEquals(t.id, edit.id); assertEquals("Notícias", edit.title)
    }
}
