package dev.fluwy.app.workflow

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditoria de todos os modelos prontos + regras novas de conector/formato/base de conhecimento. */
class WfTemplatesAuditTest {
    private val values = mapOf("⟪email⟫" to "ana@gmail.com", "⟪url⟫" to "g1.globo.com", "⟪grupo⟫" to "Família")
    private val TOKEN = Regex("\\{\\{\\s*([^\\{\\}]+?)\\s*\\}\\}")
    private val NODE_REF = Regex("\\\$node\\[[\"']([^\"']+)[\"']\\]|\\\$\\([\"']([^\"']+)[\"']\\)")

    private fun ready(t: WfTemplate): Workflow {
        val w = WfTemplateSetup.fill(t.make(), values)
        return w.copy(nodes = w.nodes.map { n ->
            if (n.type == "trigger_webhook") n.copy(config = n.config + mapOf("repo" to "dono/repo", "issue" to "1", "secret" to "segredo-bem-longo-123")) else n
        })
    }

    private fun ancestors(w: Workflow, id: String): Set<String> {
        val out = mutableSetOf<String>(); val todo = ArrayDeque(listOf(id))
        while (todo.isNotEmpty()) { val x = todo.removeFirst(); w.edges.filter { it.to == x }.forEach { if (out.add(it.from)) todo += it.from } }
        return out
    }

    @Test fun `every template is valid`() {
        val all = WfTemplates.all()
        assertTrue(all.size > 10)
        all.forEach { t ->
            val w = ready(t)
            val ctx = t.title
            assertEquals("$ctx: tokens", emptyList<WfTemplateSetup.Ask>(), WfTemplateSetup.needed(w))
            assertEquals("$ctx: structural", emptyList<String>(), WfQuality.structural(w))
            val ids = w.nodes.map { it.id }.toSet()
            assertEquals("$ctx: ids únicos", w.nodes.size, ids.size)
            w.edges.forEach { e -> assertTrue("$ctx: aresta $e", e.from in ids && e.to in ids) }
            w.nodes.forEach { n ->
                assertTrue("$ctx: tipo ${n.type}", WfNodeRegistry.of(n.type) != null)
                if (!n.type.startsWith("trigger_")) assertTrue("$ctx: ${n.label} sem entrada", w.edges.any { it.to == n.id })
                val anc = ancestors(w, n.id)
                val ancLabels = w.nodes.filter { it.id in anc }.map { WfLogic.label(it).lowercase() }.toSet()
                n.config.values.forEach { v ->
                    TOKEN.findAll(v).forEach { m ->
                        val expr = m.groupValues[1]
                        if (expr.startsWith("$")) {
                            NODE_REF.findAll(expr).forEach { r ->
                                val lb = r.groupValues[1].ifEmpty { r.groupValues[2] }.lowercase()
                                assertTrue("$ctx: ${n.label} referencia \"$lb\" que não vem antes", lb in ancLabels)
                            }
                        } else {
                            val head = expr.substringBefore('|').trim().substringBefore('.')
                            assertTrue("$ctx: ${n.label} referencia {{$expr}}", head in setOf("trigger", "prev", "workflow") || head in anc)
                        }
                    }
                    // JSON de campos/args continua JSON válido depois da conversão de expressões.
                    if (v.trimStart().let { it.startsWith("{") && !it.startsWith("{{") }) assertTrue("$ctx: ${n.label} JSON inválido: $v", runCatching { Json.parseToJsonElement(v) }.isSuccess)
                }
            }
        }
    }

    @Test fun `hub wins when app connector is not logged`() {
        assertEquals(WfConnectors.HUB, WfConnectors.pickKind("app", "gmail", listOf("@activepieces/piece-gmail"), appReady = false))
        assertEquals("app", WfConnectors.pickKind("app", "gmail", listOf("@activepieces/piece-gmail"), appReady = true))
        assertEquals("app", WfConnectors.pickKind("app", "gmail", emptyList(), appReady = false))
        assertEquals(WfConnectors.HUB, WfConnectors.kindOf(mapOf("source" to "app", "conector" to "@activepieces/piece-gmail")))
    }

    @Test fun `action name accepts prefixed variant`() {
        val acts = listOf("gmail_send_email", "gmail_search_email")
        assertEquals("gmail_send_email", WfConnectors.normalizeAction("send_email", acts, "@activepieces/piece-gmail"))
        assertEquals("send_email", WfConnectors.normalizeAction("gmail_send_email", listOf("send_email"), "gmail"))
        assertEquals("gmail_search_email", WfConnectors.normalizeAction("gmail_search_email", acts, "gmail"))
        assertEquals("x", WfConnectors.normalizeAction("x", acts, "gmail"))
    }

    @Test fun `autofill email subject and body from previous node`() {
        val a = WfNode(id = "a1", type = "ai", label = "Resumir", config = mapOf("prompt" to "oi"))
        val g = WfNode(id = "g1", type = "connector", label = "Enviar", config = mapOf("conector" to "gmail", "acao" to "send_email", "campos" to "{\"receiver\":[\"ana@gmail.com\"]}"))
        val w = Workflow(name = "Diário", nodes = listOf(WfNode(id = "t", type = "trigger_manual"), a, g), edges = listOf(WfEdge(from = "t", to = "a1"), WfEdge(from = "a1", to = "g1")))
        assertEquals(1, WfTemplateSetup.nodesMissingContent(w).size)
        val f = WfTemplateSetup.autofillEmail(w)
        val o = Json.parseToJsonElement(f.nodes[2].config["campos"]!!) as JsonObject
        assertEquals("Diário · {{trigger.time}}", (o["subject"] as JsonPrimitive).content)
        assertEquals("{{a1}}", (o["body_text"] as JsonPrimitive).content)
        assertTrue(WfTemplateSetup.nodesMissingContent(f).isEmpty())
        assertTrue(WfQuality.structural(f).isEmpty())
    }

    @Test fun `format per destination`() {
        val md = "# Título\n\nTexto **forte** e *leve*.\n\n- um\n- [site](https://x.com)"
        val wa = WfOutputFormat.whatsapp(md)
        assertTrue(wa, wa.startsWith("*Título*"))
        assertTrue(wa, wa.contains("*forte*") && wa.contains("_leve_") && wa.contains("• um") && wa.contains("site: https://x.com"))
        assertFalse(wa.contains("#") || wa.contains("**"))
        assertEquals("*Oi* tudo", WfOutputFormat.whatsapp("<p><strong>Oi</strong> tudo</p>"))
        val mail = WfOutputFormat.forConnector(mapOf("conector" to "@activepieces/piece-gmail", "acao" to "send_email"),
            JsonObject(mapOf("subject" to JsonPrimitive("s"), "body_text" to JsonPrimitive(md))), setOf("body", "body_type", "subject", "receiver"))
        assertEquals("html", (mail["body_type"] as JsonPrimitive).content)
        assertTrue((mail["body"] as JsonPrimitive).content.contains("<h1"))
        val html = "<div><b>pronto</b></div>"
        assertEquals(html, WfOutputFormat.article(html, html = true))
        assertTrue(WfOutputFormat.article("## A", html = true).contains("<h2"))
        assertEquals(WfOutputFormat.Target.WHATSAPP, WfOutputFormat.targetOf(mapOf("conector" to "whatsapp", "acao" to "send_message")))
    }

    @Test fun `knowledge is optional in saved flows`() {
        val j = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val w = j.decodeFromString(Workflow.serializer(), "{\"id\":\"x\",\"name\":\"n\"}")
        assertEquals("", w.knowledge)
        assertEquals("kb", j.decodeFromString(Workflow.serializer(), j.encodeToString(Workflow.serializer(), w.copy(knowledge = "kb"))).knowledge)
    }
}
