package dev.fluwy.app.triggers

import dev.fluwy.app.data.MissedPolicy
import dev.fluwy.app.data.Repeat
import dev.fluwy.app.data.ScheduledTask
import dev.fluwy.app.scheduler.ScheduleCalc
import dev.fluwy.app.webhooks.WebhookEvent
import dev.fluwy.app.webhooks.WebhookQueue
import dev.fluwy.app.workflow.WfLogic
import dev.fluwy.app.workflow.WfSchedulePlan
import dev.fluwy.app.workflow.WfScheduleState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.TimeZone

/**
 * Auditoria ponta a ponta dos gatilhos com relógio simulado: alarme exato + reserva do WorkManager, reinício do
 * processo (estado persistido), boot depois de um disparo perdido, webhooks com reinício. Cada disparo acontece
 * exatamente uma vez, no horário certo, e nada some.
 */
class TriggerTimelineTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val day = 86_400_000L
    private fun at(d: Int, h: Int, m: Int = 0, s: Int = 0) = d * day + h * 3_600_000L + m * 60_000L + s * 1000L

    /** "Aparelho" com o estado persistido (SharedPreferences) e a fila de alarmes/reservas, sem Android. */
    private inner class Device(val config: Map<String, String>) {
        var st = WfScheduleState.St(null, null, null)
        val sig = config.toSortedMap().toString()
        val fires = ArrayList<Long>()
        val pending = ArrayList<Pair<Long, Long>>() // (quando chega, due)
        fun schedule(now: Long, keep: Boolean) {
            val next = WfSchedulePlan.next(config, sig, st, now, keep, utc) ?: return
            st = st.copy(next = next, sig = sig)
            pending.clear(); pending += next to next; pending += (next + 90_000L) to next // alarme exato + reserva (REPLACE)
        }
        /** Igual ao WorkflowWorker: confere duplicado, grava last, agenda o próximo ANTES de rodar. */
        fun worker(now: Long, due: Long) {
            if (!WfLogic.shouldFire(due, st.last, st.next, now)) return
            st = st.copy(last = now); fires += now
            schedule(now, keep = false)
        }
        fun runUntil(t: Long) {
            while (true) { val e = pending.filter { it.first <= t }.minByOrNull { it.first } ?: return; pending.remove(e); worker(e.first, e.second) }
        }
        fun processDied() = pending.clear() // alarmes de um processo morto/aparelho desligado não chegam
    }

    @Test fun dailyFiresOnceWithAlarmAndReserve() {
        val d = Device(mapOf("mode" to "daily", "time" to "09:00"))
        d.schedule(at(0, 8), keep = true)
        d.runUntil(at(3, 8))
        assertEquals(listOf(at(0, 9), at(1, 9), at(2, 9)), d.fires)
    }

    @Test fun restartBeforeDueKeepsPendingTime() {
        val d = Device(mapOf("mode" to "daily", "time" to "09:00"))
        d.schedule(at(0, 7), keep = true)
        d.processDied(); d.schedule(at(0, 8), keep = true) // reabrir o app às 8h
        d.runUntil(at(0, 12))
        assertEquals(listOf(at(0, 9)), d.fires)
    }

    @Test fun bootAfterMissedDailyCatchesUpExactlyOnce() {
        val d = Device(mapOf("mode" to "daily", "time" to "09:00"))
        d.schedule(at(0, 8), keep = true)
        d.processDied()                       // aparelho desligado das 8h59 às 11h
        d.schedule(at(0, 11), keep = true)    // BootReceiver → syncAll
        d.schedule(at(0, 11, 0, 0), keep = true) // abrir o app logo em seguida não duplica
        d.runUntil(at(0, 11, 5))
        assertEquals(listOf(at(0, 11, 0, 1)), d.fires)
        d.schedule(at(0, 11, 10), keep = true) // novo sync: nada a recuperar
        d.runUntil(at(1, 10))
        assertEquals(listOf(at(0, 11, 0, 1), at(1, 9)), d.fires)
    }

    @Test fun veryOldMissIsNotReplayed() {
        val d = Device(mapOf("mode" to "daily", "time" to "09:00"))
        d.schedule(at(0, 8), keep = true); d.processDied()
        d.schedule(at(2, 8), keep = true)
        d.runUntil(at(2, 10))
        assertEquals(listOf(at(2, 9)), d.fires)
    }

    @Test fun intervalAnchoredAcrossRestart() {
        val d = Device(mapOf("mode" to "interval", "minutes" to "15"))
        d.schedule(at(0, 10), keep = true)
        d.runUntil(at(0, 10, 31))
        assertEquals(listOf(at(0, 10, 15), at(0, 10, 30)), d.fires)
        d.processDied(); d.schedule(at(0, 10, 40), keep = true)
        d.runUntil(at(0, 10, 50))
        assertEquals(at(0, 10, 45), d.fires.last()); assertEquals(3, d.fires.size)
    }

    @Test fun scheduledTaskMissedRunsOnceThenResumes() {
        val t = ScheduledTask(title = "t", prompt = "p", repeat = Repeat.HOURLY, startAt = at(0, 0), nextRunAt = at(0, 9))
        val w = ScheduleCalc.onWake(t, at(0, 11, 30), java.time.ZoneOffset.UTC)
        assertTrue(w.runMissed); assertEquals(at(0, 12), w.next)
        val again = ScheduleCalc.onWake(t.copy(nextRunAt = w.next), at(0, 11, 31), java.time.ZoneOffset.UTC)
        assertFalse(again.runMissed); assertEquals(at(0, 12), again.next)
        assertFalse(ScheduleCalc.onWake(t.copy(missedPolicy = MissedPolicy.SKIP), at(0, 11, 30), java.time.ZoneOffset.UTC).runMissed)
        // Dedup: execução em curso bloqueia outra; travada há mais de 3 h libera.
        assertFalse(ScheduleCalc.canStart(at(0, 11), at(0, 11, 1)))
        assertTrue(ScheduleCalc.canStart(at(0, 7), at(0, 11)))
    }

    @Test fun webhookEventsSurviveRestartAndAreDeliveredOnce() {
        val dir = Files.createTempDirectory("wh").toFile()
        val q1 = WebhookQueue(dir)
        val e = WebhookEvent(id = "msg-1", slug = "whatsapp", receivedAt = 1, payload = "{}")
        assertTrue(q1.enqueue(e, listOf("flow:f1:n1", "chat:c1")))
        assertFalse(q1.enqueue(e, listOf("flow:f1:n1")))          // reenvio do mesmo evento (push/poll)
        val q2 = WebhookQueue(dir)                                 // processo reiniciado
        assertFalse(q2.enqueue(e, listOf("flow:f1:n1")))
        assertEquals(2, q2.due(10).size)                           // nada sumiu
        q2.done(q2.due(10).first { it.target == "chat:c1" })
        val d = q2.due(10).single()
        repeat(6) { q2.failed(d, "falhou", 10) }
        assertTrue(WebhookQueue(dir).dead().single().dead)        // status correto após reinício
        assertTrue(WebhookQueue(dir).due(Long.MAX_VALUE).isEmpty())
        q2.retryDead("whatsapp")
        assertEquals(1, WebhookQueue(dir).due(10).size)
    }
}
