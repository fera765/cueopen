package dev.fluwy.app.triggers

import dev.fluwy.app.webhooks.ChatWebhookTrigger
import dev.fluwy.app.webhooks.WebhookQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TriggerSessionsTest {
    private val full = "5137f098-1c2d-4e5f-9a0b-123456789abc"
    private val worker = "aaaa1111-0000-0000-0000-000000000000"
    private val known = listOf(full, worker, "5137f0ff-0000-0000-0000-000000000000")
    private val parent: (String) -> String? = { if (it == worker) full else null }

    @Test fun idCurtoResolveParaCompletoQuandoUnico() {
        assertEquals(full, TriggerSessions.resolve("5137f098", known))
        assertNull(TriggerSessions.resolve("5137f0", known))  // ambíguo
        assertNull(TriggerSessions.resolve("5137", known))    // curto demais
        assertEquals(full, TriggerSessions.resolve(full, known))
    }

    @Test fun workerSobeParaConversaDona() {
        assertEquals(full, TriggerSessions.canonical(worker, known, parent))
        assertTrue(TriggerSessions.sameScope(worker, full, known, parent))
        assertTrue(TriggerSessions.sameScope("5137f098", full, known, parent))
        assertFalse(TriggerSessions.sameScope(full, "5137f0ff-0000-0000-0000-000000000000", known, parent))
    }

    @Test fun cicloNaoTrava() {
        assertTrue(TriggerSessions.owner("a") { if (it == "a") "b" else "a" } in setOf("a", "b"))
    }

    @Test fun gatilhoSobreviveAoReinicioDoProcesso() {
        val dir = Files.createTempDirectory("wh").toFile()
        val t = ChatWebhookTrigger(sessionId = full, slug = "whatsapp", condition = "x")
        WebhookQueue(dir).upsertChatTrigger(t)
        // Novo processo: nova instância lê do disco (sem cache) e acha pelo id completo e pelo curto.
        val reloaded = WebhookQueue(dir).state().chatTriggers
        assertEquals(listOf(t.id), reloaded.map { it.id })
        assertTrue(reloaded.all { TriggerSessions.sameScope(it.sessionId, full, known, parent) })
        assertTrue(reloaded.all { TriggerSessions.sameScope(it.sessionId, "5137f098", known, parent) })
    }

    @Test fun statusMostraErroUltimoEventoEDisparo() {
        val v = TriggerView("t1", "whatsapp", "WhatsApp", full, true, lastEventAt = 0L, lastFiredAt = null, fired = 2, error = "conversa não encontrada")
        assertEquals("erro", v.state)
        val line = TriggerStatus.line(v, java.time.ZoneOffset.UTC)
        assertTrue(line.contains("último evento: 01/01 00:00") && line.contains("último disparo: nunca") && line.contains("erro: conversa"))
        assertEquals("pausado", v.copy(enabled = false).state)
        assertEquals("Nenhum gatilho nesta conversa.", TriggerStatus.list(emptyList()))
    }
}
