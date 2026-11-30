package dev.fluwy.app.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.random.Random

class WebhookProductionTest {
    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject
    private val fields = listOf("id", "from", "subject", "snippet", "total", "date", "status")
    private val types = mapOf("id" to "string", "from" to "string", "subject" to "string", "snippet" to "string", "total" to "number", "date" to "string", "status" to "string")
    private val mail = obj("""{"id":"m1","from":"Ana <ana@x.com>","subject":"Boleto de março","snippet":"pague até sexta","total":150,"date":"2026-11-20T10:00:00Z","status":"pago"}""")
    private val now = java.time.Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()

    // ---------- parser pt-BR ----------
    @Test fun synonymsBecomeOperators() {
        val f = WebhookFilterParser.parse("valor acima de R$ 100 e assunto inclui boleto", fields)
        assertEquals(listOf(FilterRule("total", "gt", "100"), FilterRule("subject", "contains", "boleto")), f.rules)
        assertTrue(WebhookFilterLogic.matches(f, mail, now))
        assertEquals(FilterRule("total", "gte", "150"), WebhookFilterParser.parse("total pelo menos 150", fields).rules.single())
        assertEquals(FilterRule("subject", "ends_with", "marco"), WebhookFilterParser.parse("assunto termina com março", fields).rules.single())
        assertEquals(FilterRule("status", "in", "pago|pendente"), WebhookFilterParser.parse("status é um de pago, pendente", fields).rules.single())
        assertEquals(FilterRule("status", "neq", "cancelado"), WebhookFilterParser.parse("status diferente de cancelado", fields).rules.single())
        assertEquals(FilterRule("snippet", "exists", ""), WebhookFilterParser.parse("texto existe", fields).rules.single())
    }

    @Test fun orModeAndDates() {
        val f = WebhookFilterParser.parse("assunto contém boleto ou total > 1000", fields)
        assertEquals("any", f.mode); assertEquals(2, f.rules.size)
        assertTrue(WebhookFilterLogic.matches(f, mail, now))
        val d = WebhookFilterParser.parse("data depois de 2026-11-01", fields)
        assertEquals(FilterRule("date", "after", "2026-11-01"), d.rules.single())
        assertTrue(WebhookFilterLogic.matches(d, mail, now))
        assertFalse(WebhookFilterLogic.matches(d.copy(rules = listOf(FilterRule("date", "after", "7d"))), mail, now))
        assertTrue(WebhookFilterLogic.matches(d.copy(rules = listOf(FilterRule("date", "before", "hoje"))), mail, now))
    }

    @Test fun datesParseManyFormats() {
        val z = ZoneOffset.UTC
        assertEquals(java.time.Instant.parse("2026-11-20T00:00:00Z").toEpochMilli(), WebhookDates.parse("20/11/2026", now, z))
        assertEquals(java.time.Instant.parse("2026-11-03T13:00:00Z").toEpochMilli(), WebhookDates.parse("Tue, 3 Nov 2026 10:00:00 -0300", now, z))
        assertEquals(1_700_000_000_000L, WebhookDates.parse("1700000000", now, z))
        assertEquals(now - 2 * 3_600_000L, WebhookDates.parse("2h", now, z))
        assertNull(WebhookDates.parse("amanhã talvez", now, z))
    }

    // ---------- regex segura ----------
    @Test fun safeRegexLimits() {
        assertTrue(SafeRegex.find("bolet[oa]", "Boleto"))
        assertNotNull(SafeRegex.problem("(a+)+$"))
        assertNotNull(SafeRegex.problem("(x)\\1"))
        assertNotNull(SafeRegex.problem("a".repeat(201)))
        assertNotNull(SafeRegex.problem("[unclosed"))
        assertFalse(SafeRegex.find("(a+)+$", "a".repeat(5000) + "b"))
        val f = WebhookFilter(listOf(FilterRule("subject", "regex", "(a+)+")))
        assertTrue(WebhookFilterLogic.check(f, fields, types).any { it.contains("aninhado") })
    }

    // ---------- validação e prévia ----------
    @Test fun checkValidatesAgainstSchemaTypes() {
        val bad = WebhookFilter(listOf(FilterRule("subject", "gt", "10"), FilterRule("total", "gt", "muito"), FilterRule("nada", "eq", "x"), FilterRule("date", "after", "ontem à noite")))
        val p = WebhookFilterLogic.check(bad, fields, types, now)
        assertTrue(p.any { it.contains("subject é string") })
        assertTrue(p.any { it.contains("não numérico") })
        assertTrue(p.any { it.contains("fora do formato") })
        assertTrue(p.any { it.contains("data inválida") })
        val pv = WebhookFilterLogic.preview(WebhookFilter(listOf(FilterRule("total", "gt", "100"))), fields, types, mail,
            listOf(mail, obj("""{"total":5}""")), now)
        assertTrue(pv.problems.isEmpty()); assertTrue(pv.sampleMatches); assertEquals(1, pv.matched); assertEquals(2, pv.total)
    }

    // ---------- nó de fluxo ----------
    @Test fun flowNodeFilterUsesStructuredOrParsesText() {
        val f = WebhookFilter(listOf(FilterRule("subject", "contains", "boleto")))
        val cfg = WebhookFlowFilter.withFilter(mapOf("webhook" to "g", "filter" to "x"), f)
        assertFalse(cfg.containsKey("filter"))
        assertEquals(f, WebhookFlowFilter.of(cfg, fields))
        assertEquals(FilterRule("total", "gt", "100"), WebhookFlowFilter.of(mapOf("filter" to "total > 100"), fields).rules.single())
        assertTrue(WebhookFlowFilter.validate(mapOf("filter_json" to "{quebrado"), fields).isNotEmpty())
        assertTrue(WebhookFlowFilter.validate(mapOf("filter_json" to WebhookFlowFilter.encode(WebhookFilter(listOf(FilterRule("zzz", "eq", "1"))))), fields).isNotEmpty())
        val router = WebhookRouter.targets("g", mail, listOf(WebhookRouter.FlowNode("w", "n", true, "g", WebhookFilter(listOf(FilterRule("total", "lt", "10"))))), emptyList())
        assertTrue(router.isEmpty())
    }

    // ---------- loop de poll ----------
    @Test fun pollIntervalBackoffAndJitter() {
        val h = HubWebhook(slug = "g", name = "g", eventSchema = "{}", origin = HubWebhook.ORIGIN_POLL, intervalSeconds = 5)
        assertEquals(15_000L, WebhookPollPolicy.intervalMs(h))
        assertEquals(60_000L, WebhookPollPolicy.intervalMs(h.copy(intervalSeconds = 0)))
        repeat(50) {
            val b = WebhookPollPolicy.backoffMs(60_000, 3, Random(it))
            assertTrue(b in 192_000..288_000)
        }
        assertTrue(WebhookPollPolicy.backoffMs(60_000, 30, Random(1)) <= 36 * 60_000L)
        val ok = WebhookPollPolicy.next(h.copy(intervalSeconds = 60), 1_000, ok = true, retryAfterMs = null)
        assertEquals(61_000L, ok.at)
        val rl = WebhookPollPolicy.next(h.copy(intervalSeconds = 60), 0, ok = false, retryAfterMs = 600_000, rnd = Random(2))
        assertEquals(600_000L, rl.at); assertEquals("limite da fonte", rl.status)
    }

    @Test fun retryAfterParsing() {
        assertEquals(30_000L, WebhookPollPolicy.retryAfterMs("""{"ok":false,"retry_after_s":30}"""))
        assertEquals(120_000L, WebhookPollPolicy.retryAfterMs("HTTP 503 Retry-After: 120"))
        assertEquals(60_000L, WebhookPollPolicy.retryAfterMs("erro 429 Too Many Requests"))
        assertNull(WebhookPollPolicy.retryAfterMs("timeout"))
    }

    @Test fun batteryPauseOnlyWhenConfigured() {
        val h = HubWebhook(slug = "g", name = "g", eventSchema = "{}")
        assertFalse(WebhookPollPolicy.pausedByBattery(h, true))
        assertTrue(WebhookPollPolicy.pausedByBattery(h.copy(pauseOnPowerSave = true), true))
        assertFalse(WebhookPollPolicy.pausedByBattery(h.copy(pauseOnPowerSave = true), false))
        assertTrue(WebhookPollPolicy.overdue(h.copy(nextPollAt = 0, intervalSeconds = 60), 300_000))
        assertFalse(WebhookPollPolicy.overdue(h.copy(nextPollAt = 0, intervalSeconds = 60), 100_000))
    }

    @Test fun gmailIncrementalQuery() {
        val inp = obj("""{"query":"from:ana","max":10}""")
        val out = WebhookPollPolicy.incrementalInput("gmail", inp, 10_000)
        assertEquals("from:ana after:${10_000 - WebhookPollPolicy.CURSOR_OVERLAP_S}", (out["query"] as JsonPrimitive).content)
        assertEquals(inp, WebhookPollPolicy.incrementalInput("gmail", inp, 0))
        assertEquals(inp, WebhookPollPolicy.incrementalInput("slack", inp, 10_000))
        assertEquals(obj("""{"max":10}"""), WebhookPollPolicy.incrementalInput("gmail", obj("""{"max":10}"""), 10_000))
        val already = obj("""{"q":"newer_than:1d"}""")
        assertEquals(already, WebhookPollPolicy.incrementalInput("gmail", already, 10_000))
    }

    // ---------- rate limit persistente ----------
    @Test fun rateLimiterSurvivesRestart() {
        val f = Files.createTempDirectory("rl").toFile().resolve("rate.txt")
        val a = WebhookRateLimiter(60_000, f)
        assertTrue(a.allow("k", 2, 1_000)); assertTrue(a.allow("k", 2, 1_001))
        val b = WebhookRateLimiter(60_000, f)
        assertFalse(b.allow("k", 2, 2_000))
        assertTrue(b.allow("k", 2, 61_500))
    }

    // ---------- dead-letter ----------
    @Test fun deadLetterRetryDiscardAndPinnedPayload() {
        val q = WebhookQueue(Files.createTempDirectory("dl").toFile(), keepEvents = 1)
        q.upsertHook(HubWebhook(slug = "s", name = "s", eventSchema = "{}"))
        q.enqueue(WebhookEvent("e1", "s", 1, "{\"a\":1}"), listOf("flow:w:n", "chat:t"))
        q.due(0).forEach { q.failed(it, "boom", 0, maxAttempts = 1) }
        assertEquals(2, q.deadFor("s").size)
        q.enqueue(WebhookEvent("e2", "s", 2, "{}"), emptyList())
        assertNotNull("payload em dead-letter não sai da janela", q.event("s", "e1"))
        q.retryOne(q.deadFor("s").first()); assertEquals(1, q.deadFor("s").size); assertEquals(1, q.due(Long.MAX_VALUE).size)
        q.discard(q.deadFor("s").first()); assertTrue(q.deadFor("s").isEmpty())
        q.due(0).forEach { q.failed(it, "x", 0, maxAttempts = 1) }
        q.retryDead("s"); assertTrue(q.deadFor("s").isEmpty())
        q.due(0).forEach { q.failed(it, "x", 0, maxAttempts = 1) }
        q.discardDead("s"); assertTrue(q.state().outbox.isEmpty())
    }

    @Test fun updateHookKeepsConcurrentCounters() {
        val q = WebhookQueue(Files.createTempDirectory("uh").toFile())
        q.upsertHook(HubWebhook(slug = "s", name = "s", eventSchema = "{}"))
        q.enqueue(WebhookEvent("e1", "s", 5, "{}"), emptyList())
        q.updateHook("s") { it.copy(pollStatus = "aguardando") }
        assertEquals(1, q.hook("s")!!.events); assertEquals("aguardando", q.hook("s")!!.pollStatus)
    }

    // ---------- túnel ----------
    @Test fun tunnelPolicyRequiresExplicitConsentAndValidConfig() {
        val tok = "eyJhIjoiYWJjZGVmZ2hpamtsbW5vcCJ9"
        val base = WebhookTunnelConfig(hostname = "hooks.exemplo.com")
        assertFalse(base.enabled)
        assertTrue(WebhookTunnelPolicy.validate(base, tok).any { it.contains("avisos") })
        assertTrue(WebhookTunnelPolicy.validate(base.copy(acknowledgedAt = 1), "").isNotEmpty())
        assertTrue(WebhookTunnelPolicy.validate(base.copy(acknowledgedAt = 1, hostname = "nada"), tok).isNotEmpty())
        assertTrue(WebhookTunnelPolicy.validate(base.copy(acknowledgedAt = 1, hostname = "https://Hooks.Exemplo.com/"), tok).isEmpty())
        assertTrue(WebhookTunnelPolicy.validate(WebhookTunnelConfig(provider = "ngrok", acknowledgedAt = 1), tok).isEmpty())
        val h = HubWebhook(slug = "loja", name = "Loja", eventSchema = "{}", token = "wh_abc")
        assertEquals("https://hooks.exemplo.com/hook/loja/wh_abc", WebhookTunnelPolicy.publicUrl(WebhookTunnelPolicy.baseUrl(base, "")!!, h))
        val ngLog = """{"lvl":"info","msg":"started tunnel","url":"https://ab12-cd.ngrok-free.app"}"""
        assertEquals("https://ab12-cd.ngrok-free.app", WebhookTunnelPolicy.baseUrl(WebhookTunnelConfig(provider = "ngrok"), ngLog))
        assertNull(WebhookTunnelPolicy.baseUrl(WebhookTunnelConfig(provider = "ngrok"), "starting"))
        assertEquals("token=***", WebhookTunnelPolicy.redact("token=$tok", tok))
    }

    // ---------- agrupamento no Hub ----------
    @Test fun webhooksLiveInsideTheirApiGroup() {
        val wa = HubWebhook(slug = "whatsapp", name = "WA", eventSchema = "{}", origin = HubWebhook.ORIGIN_WHATSAPP)
        val gm = HubWebhook(slug = "novos_emails", name = "Gmail", eventSchema = "{}", origin = HubWebhook.ORIGIN_POLL, pollKind = "webapi", webApiSlug = "gmail_novos_emails")
        val gc = HubWebhook(slug = "mails2", name = "Gmail 2", eventSchema = "{}", origin = HubWebhook.ORIGIN_POLL, pollKind = "connector", piece = "@activepieces/piece-gmail")
        val loja = HubWebhook(slug = "loja_pedidos", name = "Loja", eventSchema = "{}")
        val g = WebhookGrouping.groups(listOf("whatsapp_send", "whatsapp_read", "gmail_novos_emails", "clima_hoje"), listOf(wa, gm, gc, loja))
        assertEquals(listOf("whatsapp", "gmail", "loja", ""), g.map { it.key })
        assertEquals(listOf("novos_emails", "mails2"), g[1].hooks.map { it.slug })
        assertEquals(listOf("clima_hoje"), g.last().apis)
        assertEquals(1, g.sumOf { gr -> gr.hooks.count { it.slug == "whatsapp" } })
    }
}
