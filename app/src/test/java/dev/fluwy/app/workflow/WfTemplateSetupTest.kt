package dev.fluwy.app.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WfTemplateSetupTest {
    private val send = WfNode(id = "g1", type = "connector", label = "Enviar e-mail", config = mapOf("source" to "hub", "conector" to "gmail", "acao" to "send_email",
        "campos" to "{\n  \"receiver\": [\"⟪email⟫\"],\n  \"subject\": \"Resumo\",\n  \"body_text\": \"oi\"\n}"))
    private val http = WfNode(id = "h1", type = "http", label = "Ler site", config = mapOf("url" to "⟪url⟫"))

    @Test fun `asks only what the template needs and fills it`() {
        val w = Workflow(name = "Resumo", nodes = listOf(send, http))
        assertEquals(listOf("⟪email⟫", "⟪url⟫"), WfTemplateSetup.needed(w).map { it.token })
        val f = WfTemplateSetup.fill(w, mapOf("⟪email⟫" to "ana@gmail.com, bia@uol.com.br", "⟪url⟫" to "g1.globo.com"))
        assertEquals(listOf("ana@gmail.com", "bia@uol.com.br"), WfQuality.recipients(f.nodes[0].config["campos"]!!))
        assertEquals("https://g1.globo.com", f.nodes[1].config["url"])
        assertTrue(WfTemplateSetup.needed(f).isEmpty())
        assertTrue(WfQuality.structural(f).isEmpty())
    }

    @Test fun `validates input and fixes recipient in editor`() {
        val email = WfTemplateSetup.ASKS.first { it.kind == WfTemplateSetup.Kind.EMAIL }
        assertNotNull(WfTemplateSetup.problem(email, "seu@email.com"))
        assertNull(WfTemplateSetup.problem(email, "ana@gmail.com"))
        val noRec = send.copy(config = send.config + ("campos" to "{\"subject\":\"x\",\"body_text\":\"y\"}"))
        val w = Workflow(nodes = listOf(noRec))
        assertEquals(1, WfTemplateSetup.nodesMissingRecipient(w).size)
        val fixed = w.copy(nodes = w.nodes.map { WfTemplateSetup.setRecipient(it, "ana@gmail.com") })
        assertTrue(WfTemplateSetup.nodesMissingRecipient(fixed).isEmpty())
        assertTrue(WfQuality.structural(fixed).isEmpty())
    }
}
