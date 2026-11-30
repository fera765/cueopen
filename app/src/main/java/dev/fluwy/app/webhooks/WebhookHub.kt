package dev.fluwy.app.webhooks

import android.content.Context
import dev.fluwy.app.browser.WaLocalServer
import dev.fluwy.app.browser.WhatsAppHub
import dev.fluwy.app.diag.ErrorLog
import dev.fluwy.app.workflow.WorkflowEngine
import dev.fluwy.app.workflow.WorkflowStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Webhooks do API Hub (Android): recebe eventos (push local, poll, WhatsApp), valida contra o schema, deduplica,
 * persiste na fila e entrega aos fluxos e aos chats com retry/backoff, dead-letter e anti-tempestade.
 */
object WebhookHub {
    const val NODE_TYPE = "trigger_hub_webhook"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    val limiter = WebhookRateLimiter()
    @Volatile private var started = false
    @Volatile private var q: WebhookQueue? = null
    private val _rev = MutableStateFlow(0L)
    /** Muda a cada alteração (a UI observa para recarregar). */
    val rev: StateFlow<Long> = _rev

    fun queue(ctx: Context): WebhookQueue = q ?: synchronized(this) { q ?: WebhookQueue(File(ctx.applicationContext.filesDir, "webhooks")).also { q = it } }
    private fun changed() { _rev.value = System.nanoTime() }

    fun all(ctx: Context): List<HubWebhook> { ensureWhatsApp(ctx); return queue(ctx).state().hooks.sortedBy { it.createdAt } }
    fun find(ctx: Context, slug: String) = all(ctx).firstOrNull { it.slug == slug.trim() }

    /** O webhook do WhatsApp existente vira um item do Hub (o caminho antigo continua igual). */
    private fun ensureWhatsApp(ctx: Context) {
        val qq = queue(ctx)
        if (qq.hook(HubWebhook.WHATSAPP_SLUG) != null) return
        val schema = buildJsonObject {
            put("type", "object")
            put("properties", JsonObject(WhatsAppHub.SCHEMA.associate { (k, t, d) -> k to buildJsonObject { put("type", t); put("description", d) } }))
            put("required", JsonArray(listOf("id", "chat", "text").map { JsonPrimitive(it) }))
        }
        qq.upsertHook(HubWebhook(slug = HubWebhook.WHATSAPP_SLUG, name = "WhatsApp · mensagem recebida", origin = HubWebhook.ORIGIN_WHATSAPP,
            description = "Cada mensagem recebida no WhatsApp (mesmas regras de API Hub › WhatsApp).", eventSchema = schema.toString(),
            sample = WhatsAppHub.sample(WhatsAppHub.config(ctx)).toString(), ratePerMinute = 120, createdAt = 0))
    }

    fun localUrl(h: HubWebhook) = "http://127.0.0.1:${WaLocalServer.port}/hook/${h.slug}/${h.token}"

    fun schemaOf(h: HubWebhook): JsonObject = WebhookSchema.normalize(h.eventSchema) ?: JsonObject(emptyMap())
    fun sampleOf(h: HubWebhook): JsonObject = (WebhookSchema.parse(h.sample) ?: WebhookSchema.sampleOf(schemaOf(h)) as? JsonObject) ?: JsonObject(emptyMap())

    /** Grava sem reagendar o poll (estado/estatísticas). */
    fun persist(ctx: Context, h: HubWebhook) { queue(ctx).upsertHook(h); changed() }
    fun save(ctx: Context, h: HubWebhook) { queue(ctx).upsertHook(h); WebhookPollWorker.sync(ctx, h); changed() }
    fun remove(ctx: Context, slug: String) {
        if (slug == HubWebhook.WHATSAPP_SLUG) return
        WebhookPollWorker.cancel(ctx, slug); queue(ctx).removeHook(slug); changed()
    }
    fun setEnabled(ctx: Context, slug: String, on: Boolean) = find(ctx, slug)?.let { save(ctx, it.copy(enabled = on, lastError = if (on) "" else it.lastError)) }
    fun regenerateToken(ctx: Context, slug: String) = find(ctx, slug)?.let { save(ctx, it.copy(token = WebhookSecurity.newToken())) }

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        all(app).forEach { WebhookPollWorker.sync(app, it) }
        scope.launch {
            while (true) {
                runCatching { deliverDue(app) }.onFailure { ErrorLog.log("webhooks", it, "entrega") }
                val next = queue(app).state().outbox.filter { !it.dead }.minOfOrNull { it.nextAt }
                val waitMs = ((next ?: Long.MAX_VALUE) - System.currentTimeMillis()).coerceIn(500, 60_000)
                withTimeoutOrNull(waitMs) { wake.receive() }
            }
        }
    }

    data class IngestResult(val ok: Boolean, val note: String, val eventId: String = "")

    /** Entrada única de eventos (push, poll, WhatsApp, teste). */
    fun ingest(ctx: Context, slug: String, payload0: JsonObject, source: String, rateLimited: Boolean = true): IngestResult {
        val h = find(ctx, slug) ?: return IngestResult(false, "webhook não existe")
        if (!h.enabled) return IngestResult(false, "webhook pausado")
        // Nunca guardar/entregar tokens que tenham vindo no payload (ex.: URL do webhook do WhatsApp).
        val payload = JsonObject(payload0 - "webhook" - "__token")
        val raw = payload.toString()
        if (raw.toByteArray().size > HubWebhook.MAX_PAYLOAD_BYTES) return IngestResult(false, "payload grande demais")
        val now = System.currentTimeMillis()
        if (rateLimited && source != "push" && !limiter.allow("in|$slug", h.ratePerMinute, now)) {
            ErrorLog.log("webhooks", "rate limit: evento descartado em $slug ($source)"); return IngestResult(false, "limite de eventos por minuto")
        }
        val warnings = WebhookSchema.validate(schemaOf(h), payload).take(10)
        val id = WebhookRouter.eventId(payload)
        val ev = WebhookEvent(id = id, slug = slug, receivedAt = now, payload = raw, warnings = warnings, source = source)
        val targets = WebhookRouter.targets(slug, payload, flowNodes(), queue(ctx).state().chatTriggers)
        if (!queue(ctx).enqueue(ev, targets)) return IngestResult(true, "duplicado (já recebido)", id)
        android.util.Log.i("FluwyWebhook", "evento slug=$slug origem=$source id=${id.take(40)} destinos=${targets.size} avisos=${warnings.size}")
        if (warnings.isNotEmpty()) persist(ctx, (find(ctx, slug) ?: h).copy(lastError = "fora do formato: " + warnings.first()))
        changed(); wake.trySend(Unit)
        return IngestResult(true, "${targets.size} destino(s)", id)
    }

    fun test(ctx: Context, slug: String): IngestResult {
        val h = find(ctx, slug) ?: return IngestResult(false, "webhook não existe")
        val p = JsonObject(sampleOf(h) + ("id" to JsonPrimitive("teste_" + System.currentTimeMillis())))
        return ingest(ctx, slug, p, "teste", rateLimited = false)
    }

    private fun flowNodes(): List<WebhookRouter.FlowNode> = WorkflowStore.flows.value.flatMap { w ->
        w.nodes.filter { it.type == NODE_TYPE }.map { n ->
            WebhookRouter.FlowNode(w.id, n.id, w.enabled, n.config["webhook"].orEmpty().trim(),
                n.config["filter"].orEmpty().takeIf { it.isNotBlank() }?.let { WebhookFilter(text = it) } ?: WebhookFilter())
        }
    }

    private fun deliverDue(ctx: Context) {
        val qq = queue(ctx); val now = System.currentTimeMillis()
        val due = qq.due(now)
        if (due.isEmpty()) return
        due.filter { it.target.startsWith("flow:") }.forEach { d ->
            val (wf, node) = d.target.removePrefix("flow:").split(':').let { it[0] to it.getOrElse(1) { "" } }
            val ev = qq.event(d.slug, d.eventId) ?: run { qq.done(d); return@forEach }  // evento saiu da janela: nada a entregar
            WorkflowEngine.start(wf, trigger = "hub_webhook", triggerNodeId = node, payload = ev.payload)
                .onSuccess { qq.done(d) }
                .onFailure { e ->
                    val busy = e.message?.contains("já está em execução") == true
                    if (!busy && WorkflowStore.flows.value.none { it.id == wf }) qq.done(d) else qq.failed(d, e.message.orEmpty(), now, maxAttempts = if (busy) 40 else 6)
                    if (!busy) ErrorLog.log("webhooks", "entrega ao fluxo falhou (${d.slug}): ${WebhookSecurity.redact(e.message.orEmpty()).take(200)}")
                }
        }
        due.filter { it.target.startsWith("chat:") }.groupBy { it.target.removePrefix("chat:") }.forEach { (tid, list) ->
            runCatching { WebhookChatWake.deliver(ctx, qq, tid, list, now) }.onFailure { e ->
                list.forEach { qq.failed(it, e.message.orEmpty(), now) }
                ErrorLog.log("webhooks", e, "acordar chat ($tid)")
            }
        }
        changed()
    }

    fun kick() { wake.trySend(Unit) }

    /** Resumo para o modelo (sem token): slug, origem, estado, formato de saída e expressões. */
    fun describeForModel(ctx: Context, h: HubWebhook): String {
        val s = schemaOf(h)
        return "- ${h.slug} · ${h.name} · origem ${h.origin}" + (if (h.origin == HubWebhook.ORIGIN_POLL) " (${if (h.pollKind == "webapi") "web api " + h.webApiSlug else h.piece + "/" + h.action}, a cada ${h.intervalMinutes} min)" else "") +
            " · ${h.state}\n  ${h.description}\n  formato de saída (campos):\n" + WebhookSchema.describe(s).prependIndent("  ") +
            "\n  exemplo: " + sampleOf(h).toString().take(800) + "\n  expressões: " + WebhookSchema.expressions(s).take(15).joinToString(" ")
    }

    private val pretty = Json { prettyPrint = true }
    fun pretty(s: String): String = runCatching { pretty.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), Json.parseToJsonElement(s)) }.getOrDefault(s)
}
