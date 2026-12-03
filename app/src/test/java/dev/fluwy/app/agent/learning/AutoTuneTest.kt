package dev.fluwy.app.agent.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTuneTest {
    private val now = 10_000_000L
    private fun st(ok: Int, fail: Int, kinds: Map<String, Int> = emptyMap(), last: String = "") = ToolStat(ok, fail, kinds, lastKind = last)

    @Test fun seguranca() {
        assertFalse(AutoTune.safe("confirm:send"))
        assertFalse(AutoTune.safe("retries:webapi:whatsapp_send_text"))
        assertFalse(AutoTune.safe("timeout:webapi:pix_pagamento"))
        assertFalse(AutoTune.safe("antispam:limit"))
        assertTrue(AutoTune.safe("timeout:webapi:clima"))
        assertTrue(AutoTune.safe("order:web_search"))
    }

    @Test fun propoeComLimitesEMotivo() {
        val stats = mapOf("web_search" to st(19, 1), "browser_click" to st(1, 9), "webapi:clima" to st(3, 7, mapOf("rede" to 5), "rede"),
            "webapi:whatsapp_send_text" to st(0, 10, mapOf("rede" to 10), "rede"), "poll:gmail" to st(2, 8))
        val adj = AutoTune.propose(TuneState(), AutoTune.Input(stats, sensitiveApis = setOf("whatsapp_send_text")), now)
        assertEquals(AutoTune.MAX_PER_RUN, adj.size)
        assertTrue(adj.none { "whatsapp_send" in it.key })
        assertTrue(adj.all { it.reason.isNotBlank() && it.before != it.after })
        val all = generateSequence(AutoTune.apply(TuneState(), adj) to adj) { (s, _) ->
            val n = AutoTune.propose(s, AutoTune.Input(stats, setOf("whatsapp_send_text")), now + 4_000_000L); if (n.isEmpty()) null else AutoTune.apply(s, n) to n
        }.take(5).last().first
        assertTrue(AutoTune.num(all, "timeout:webapi:clima", 1.0) <= 2.5)
        assertTrue(AutoTune.num(all, "poll:gmail", 1.0) in 1.0..8.0)
    }

    @Test fun abDesligaQuandoPiora() {
        val base = mapOf("web_search" to st(19, 1))
        val adj = AutoTune.propose(TuneState(), AutoTune.Input(base), now).single()
        assertEquals("order:web_search", adj.key)
        var s = AutoTune.apply(TuneState(), listOf(adj))
        assertEquals(0.25, AutoTune.num(s, "order:web_search", 0.0), 1e-9)
        // poucos usos: continua ativo
        assertEquals(TuneAdjust.ATIVO, AutoTune.evaluate(s, mapOf("web_search" to st(20, 2))).log.single().status)
        // piorou: desliga e volta ao antes
        s = AutoTune.evaluate(s, mapOf("web_search" to st(20, 8)))
        assertEquals(TuneAdjust.DESLIGADO, s.log.single().status)
        assertNull(s.params["order:web_search"])
    }

    @Test fun abMantemEReverter() {
        val adj = AutoTune.propose(TuneState(), AutoTune.Input(mapOf("web_search" to st(19, 1))), now).single()
        var s = AutoTune.evaluate(AutoTune.apply(TuneState(), listOf(adj)), mapOf("web_search" to st(27, 1)))
        assertEquals(TuneAdjust.MANTIDO, s.log.single().status)
        s = AutoTune.revert(s, adj.id)
        assertEquals(TuneAdjust.REVERTIDO, s.log.single().status); assertNull(s.params["order:web_search"])
    }

    @Test fun modeloSoEntreOsConfigurados() {
        val stats = mapOf("model:codigo|a" to st(2, 6), "model:codigo|b" to st(8, 0), "model:codigo|x" to st(50, 0))
        val adj = AutoTune.propose(TuneState(), AutoTune.Input(stats, models = listOf("a", "b"), primaryModel = "a"), now).single()
        assertEquals("model:codigo", adj.key); assertEquals("a", adj.before); assertEquals("b", adj.after)
        val s = AutoTune.revert(AutoTune.apply(TuneState(), listOf(adj)), adj.id)
        assertEquals("a", s.params["model:codigo"])
    }

    @Test fun hooksPadraoNeutros() {
        assertEquals(1.0, TuneHooks.pollFactor("x"), 0.0); assertEquals(0, TuneHooks.extraRetries("x"))
    }
}
