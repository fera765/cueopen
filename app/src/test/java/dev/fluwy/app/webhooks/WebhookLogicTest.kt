package dev.fluwy.app.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class WebhookLogicTest {
    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject
    private val emailExample = """{"id":"m1","from":"Ana Souza <ana@x.com>","subject":"Boleto de março","snippet":"segue o boleto","total":150,"labels":["INBOX"]}"""

    // ---------- schema ----------
    @Test fun schemaInferredFromExampleValidates() {
        val s = WebhookSchema.normalize(emailExample)!!
        assertTrue(WebhookSchema.validate(s, obj(emailExample)).isEmpty())
        // Campos extras são tolerados; ausência de obrigatório e tipo errado não.
        assertTrue(WebhookSchema.validate(s, obj(emailExample.dropLast(1) + ""","extra":1}""")).isEmpty())
        val errs = WebhookSchema.validate(s, obj("""{"id":"m2","from":"x","subject":"y","snippet":"z","total":"caro","labels":[]}"""))
        assertTrue(errs.any { it.contains("total") })
        assertTrue(WebhookSchema.validate(s, obj("""{"id":"m3"}""")).any { it.contains("obrigatório") })
    }

    @Test fun jsonSchemaIsKeptAndFieldsListed() {
        val s = WebhookSchema.normalize("""{"type":"object","properties":{"a":{"type":"string"},"b":{"type":"object","properties":{"c":{"type":"number"}}}},"required":["a"]}""")!!
        assertEquals(listOf("a", "b", "b.c"), WebhookSchema.fields(s).map { it.first })
        assertTrue(WebhookSchema.validate(s, obj("""{"a":"x","b":{"c":3}}""")).isEmpty())
        assertTrue(WebhookSchema.expressions(s).contains("{{ \$json.b.c }}"))
        assertTrue(WebhookSchema.validate(s, WebhookSchema.sampleOf(s)).isEmpty())
    }

    // ---------- filtro ----------
    private val fields = listOf("id", "from", "subject", "snippet", "total", "labels")

    @Test fun conditionFromSenderBecomesStructuredRule() {
        val f = WebhookFilterLogic.parse("só e-mails de Ana", fields)
        assertEquals(listOf(FilterRule("from", "contains", "ana")), f.rules)
        assertTrue(WebhookFilterLogic.matches(f, obj(emailExample)))
        assertFalse(WebhookFilterLogic.matches(f, obj(emailExample.replace("Ana Souza <ana@x.com>", "Bruno <b@x.com>"))))
    }

    @Test fun explicitOperatorsAndConjunction() {
        val f = WebhookFilterLogic.parse("assunto contém boleto e total > 100", fields)
        assertEquals(2, f.rules.size)
        assertTrue(WebhookFilterLogic.matches(f, obj(emailExample)))
        assertFalse(WebhookFilterLogic.matches(f, obj(emailExample.replace("\"total\":150", "\"total\":50"))))
    }

    @Test fun unknownConditionFallsBackToText() {
        val f = WebhookFilterLogic.parse("urgente", listOf("x"))
        assertTrue(f.rules.isEmpty()); assertEquals("urgente", f.text)
        assertTrue(WebhookFilterLogic.matches(f, obj("""{"x":"Algo URGENTE aqui"}""")))
        assertFalse(WebhookFilterLogic.matches(f, obj("""{"x":"calmo"}""")))
    }

    @Test fun checkRejectsFieldsOutsideSchemaAndBadOps() {
        val p = WebhookFilterLogic.check(WebhookFilter(listOf(FilterRule("nope", "contains", "a"), FilterRule("from", "like", "a"))), fields)
        assertEquals(2, p.size)
    }

    // ---------- fila persistente, dedupe, dead-letter ----------
    @Test fun queuePersistsDedupesAndRetriesWithDeadLetter() {
        val dir = Files.createTempDirectory("wh").toFile()
        val q = WebhookQueue(dir, keepEvents = 3)
        q.upsertHook(HubWebhook(slug = "mails", name = "Mails", eventSchema = emailExample))
        val e = WebhookEvent("id:m1", "mails", 1L, emailExample)
        assertTrue(q.enqueue(e, listOf("flow:w1:n1", "chat:t1")))
        assertFalse("mesmo id = duplicado", q.enqueue(e.copy(receivedAt = 2L), listOf("flow:w1:n1")))
        // Reinício do app: nova instância lê o mesmo arquivo e encontra as entregas pendentes.
        val q2 = WebhookQueue(dir, keepEvents = 3)
        assertEquals(2, q2.due(10L).size)
        assertEquals(1, q2.hook("mails")!!.events)
        val d = q2.due(10L).first { it.target.startsWith("flow") }
        repeat(6) { q2.failed(d, "falhou", 10L) }
        assertEquals(1, q2.dead().size)
        assertEquals(1, q2.due(Long.MAX_VALUE).size)  // a morta não volta sozinha
        q2.retryDead(); assertEquals(2, q2.due(Long.MAX_VALUE).size)
        q2.done(q2.due(Long.MAX_VALUE).first())
        assertEquals(1, WebhookQueue(dir).state().outbox.size)
        repeat(5) { q2.enqueue(WebhookEvent("id:x$it", "mails", 10L + it, "{}"), emptyList()) }
        // 3 mais recentes + o evento m1, que ainda tem entrega pendente (payload preservado para reenvio).
        assertEquals(4, q2.events("mails").size)
    }

    @Test fun backoffGrowsAndCaps() {
        assertEquals(5_000L, WebhookQueue.backoffMs(1)); assertEquals(10_000L, WebhookQueue.backoffMs(2))
        assertEquals(30 * 60_000L, WebhookQueue.backoffMs(30))
    }

    // ---------- roteamento ----------
    @Test fun routesToMatchingFlowsAndChats() {
        val p = obj(emailExample)
        val flows = listOf(WebhookRouter.FlowNode("w1", "n1", true, "mails"), WebhookRouter.FlowNode("w2", "n1", false, "mails"), WebhookRouter.FlowNode("w3", "n1", true, "outro"))
        val chats = listOf(
            ChatWebhookTrigger(id = "a", sessionId = "s", slug = "mails", filter = WebhookFilter(listOf(FilterRule("from", "contains", "ana")))),
            ChatWebhookTrigger(id = "b", sessionId = "s", slug = "mails", filter = WebhookFilter(listOf(FilterRule("from", "contains", "bruno")))),
            ChatWebhookTrigger(id = "c", sessionId = "s", slug = "mails", enabled = false))
        assertEquals(listOf("flow:w1:n1", "chat:a"), WebhookRouter.targets("mails", p, flows, chats))
        assertEquals("id:m1", WebhookRouter.eventId(p))
    }

    // ---------- anti-tempestade ----------
    @Test fun stormGuardDebouncesAndCapsPerHour() {
        val t = ChatWebhookTrigger(sessionId = "s", slug = "mails", debounceSeconds = 60, maxPerHour = 2)
        assertEquals(StormGuard.Decision.FireNow, StormGuard.decide(t, 1_000_000))
        val t1 = StormGuard.record(t, 1_000_000)
        assertEquals(StormGuard.Decision.Defer(1_060_000), StormGuard.decide(t1, 1_010_000))
        val t2 = StormGuard.record(t1, 1_100_000)
        val d = StormGuard.decide(t2, 1_200_000)
        assertEquals(StormGuard.Decision.Defer(1_000_000 + 3_600_000), d)
        assertEquals(StormGuard.Decision.FireNow, StormGuard.decide(t2, 1_000_000 + 3_600_001))
    }

    @Test fun rateLimiterSlidingWindow() {
        val r = WebhookRateLimiter(60_000)
        repeat(3) { assertTrue(r.allow("k", 3, 1_000L + it)) }
        assertFalse(r.allow("k", 3, 2_000))
        assertTrue(r.allow("k", 3, 61_001))
    }

    // ---------- endpoint push ----------
    @Test fun pushEndpointChecksTokenHmacSizeAndRate() {
        val h = HubWebhook(slug = "loja", name = "Loja", eventSchema = """{"pedido":1}""", token = "wh_abcdef0123456789")
        val lim = WebhookRateLimiter()
        val body = """{"pedido":7}""".toByteArray()
        assertEquals(403, WebhookPushEndpoint.check(h, "wh_errado", body, null, lim, 0).code)
        assertEquals(403, WebhookPushEndpoint.check(null, "x", body, null, lim, 0).code)
        assertEquals(403, WebhookPushEndpoint.check(h.copy(origin = HubWebhook.ORIGIN_POLL), h.token, body, null, lim, 0).code)
        assertEquals(503, WebhookPushEndpoint.check(h.copy(enabled = false), h.token, body, null, lim, 0).code)
        assertEquals(413, WebhookPushEndpoint.check(h, h.token, ByteArray(HubWebhook.MAX_PAYLOAD_BYTES + 1), null, lim, 0).code)
        assertEquals(400, WebhookPushEndpoint.check(h, h.token, "[1]".toByteArray(), null, lim, 0).code)
        val ok = WebhookPushEndpoint.check(h, h.token, body, null, lim, 0)
        assertEquals(200, ok.code); assertEquals("7", ok.payload!!["pedido"].toString())
        assertFalse(ok.body.contains(h.token))
        val signed = h.copy(hmacSecret = "segredo-forte-123")
        assertEquals(401, WebhookPushEndpoint.check(signed, h.token, body, "sha256=00", lim, 0).code)
        assertEquals(200, WebhookPushEndpoint.check(signed, h.token, body, "sha256=" + WebhookSecurity.hmacHex("segredo-forte-123", body), lim, 0).code)
        val tight = h.copy(slug = "tight", ratePerMinute = 1)
        assertEquals(200, WebhookPushEndpoint.check(tight, h.token, body, null, lim, 0).code)
        assertEquals(429, WebhookPushEndpoint.check(tight, h.token, body, null, lim, 1).code)
    }

    @Test fun tokensAreRandomComparedSafelyAndRedacted() {
        val a = WebhookSecurity.newToken(); val b = WebhookSecurity.newToken()
        assertTrue(a != b && a.startsWith("wh_") && a.length == 51)
        assertTrue(WebhookSecurity.tokenEquals(a, a)); assertFalse(WebhookSecurity.tokenEquals(a, b)); assertFalse(WebhookSecurity.tokenEquals("", ""))
        assertFalse(WebhookSecurity.redact("url /hook/x/$a").contains(a))
        assertTrue(HubWebhook(slug = "s", name = "n", eventSchema = "{}", hmacSecret = "k").redacted().let { it.token.isEmpty() && it.hmacSecret.isEmpty() })
    }
}
