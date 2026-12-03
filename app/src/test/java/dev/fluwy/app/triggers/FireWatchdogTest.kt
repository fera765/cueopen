package dev.fluwy.app.triggers

import dev.fluwy.app.triggers.FireWatchdog.Expect
import dev.fluwy.app.triggers.FireWatchdog.Fix
import dev.fluwy.app.triggers.FireWatchdog.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Relógio simulado: [now] é passado explicitamente. */
class FireWatchdogTest {
    private val min = 60_000L
    private val now = 1_000_000_000L

    @Test fun noHorarioNadaAFazer() {
        val v = FireWatchdog.check(listOf(Expect("s", Kind.SCHEDULE, nextDue = now + min), Expect("w", Kind.WORKFLOW, nextDue = now - min)), now)
        assertTrue(v.isEmpty())  // 1 min de atraso está dentro da tolerância
    }

    @Test fun disparoPerdidoRecuperaUmaVez() {
        val v = FireWatchdog.check(listOf(Expect("s", Kind.SCHEDULE, nextDue = now - 30 * min, lastFired = now - 90 * min)), now)
        assertEquals(Fix.CATCH_UP, v.single().fix)
        // Já rodou depois do horário devido: nada a recuperar.
        assertTrue(FireWatchdog.check(listOf(Expect("s", Kind.SCHEDULE, nextDue = now - 30 * min, lastFired = now - 29 * min)), now).isEmpty())
    }

    @Test fun semRajadaTetoPorVarredura() {
        val list = (1..10).map { Expect("w$it", Kind.WORKFLOW, nextDue = now - it * 10 * min) }
        val v = FireWatchdog.check(list, now, maxCatchUp = 3)
        assertEquals(3, v.count { it.fix == Fix.CATCH_UP })
        assertEquals(7, v.count { it.fix == Fix.REARM })
        // Os mais atrasados são os recuperados.
        assertEquals(setOf("w10", "w9", "w8"), v.filter { it.fix == Fix.CATCH_UP }.map { it.id }.toSet())
    }

    @Test fun politicaPularSoReagenda() {
        val v = FireWatchdog.check(listOf(Expect("s", Kind.SCHEDULE, nextDue = now - 60 * min, catchUp = false)), now)
        assertEquals(Fix.REARM, v.single().fix)
    }

    @Test fun nadaArmadoReagendaEPausadoIgnora() {
        assertEquals(Fix.REARM, FireWatchdog.check(listOf(Expect("w", Kind.WORKFLOW, nextDue = null)), now).single().fix)
        assertTrue(FireWatchdog.check(listOf(Expect("w", Kind.WORKFLOW, enabled = false, nextDue = null)), now).isEmpty())
    }

    @Test fun escutadorEPollParadosReiniciam() {
        val v = FireWatchdog.check(listOf(
            Expect("whatsapp", Kind.LISTENER, alive = false),
            Expect("gat_x", Kind.POLL, nextDue = now - 10 * min, intervalMs = min, alive = true),
            Expect("gat_ok", Kind.POLL, nextDue = now + 30_000, intervalMs = min, alive = true),
            Expect("gat_dead", Kind.POLL, nextDue = now + 30_000, intervalMs = min, alive = false)), now)
        assertEquals(setOf("whatsapp", "gat_x", "gat_dead"), v.map { it.id }.toSet())
        assertTrue(v.all { it.fix == Fix.RESTART })
    }

    @Test fun classicoAtrasadoVerificaAgora() {
        val iv = 15 * min
        assertEquals(Fix.CATCH_UP, FireWatchdog.check(listOf(Expect("c", Kind.CLASSIC, lastFired = now - 60 * min, intervalMs = iv)), now).single().fix)
        assertTrue(FireWatchdog.check(listOf(Expect("c", Kind.CLASSIC, lastFired = now - 20 * min, intervalMs = iv)), now).isEmpty())
    }
}
