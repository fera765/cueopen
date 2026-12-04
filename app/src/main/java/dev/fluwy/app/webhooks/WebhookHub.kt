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
    /** Rate limit persistido em files/webhooks/rate.txt (sobrevive a reinício); trocado ao abrir a fila. */
    @Volatile var limiter = WebhookRateLimiter(); private set
    @Volatile private var started = false
    @Volatile private var q: WebhookQueue? = null
    private val _rev = MutableStateFlow(0L)
    /** Muda a cada alteração (a UI observa para recarregar). */
    val rev: StateFlow<Long> = _rev

    fun queue(ctx: Context): WebhookQueue = q ?: synchronized(this) { q ?: WebhookQueue(File(ctx.applicationContext.filesDir, "webhooks")).also {
        limiter = WebhookRateLimiter(file = File(ctx.applicationContext.filesDir, "webhooks/rate.txt")); q = it } }
    private fun changed() { _rev.value = System.nanoTime() }
    /** Notifica a UI (estado do poll mudou). */
    fun touch() = changed()

    fun all(ctx: Context): List<HubWebhook> { ensureWhatsApp(ctx); return queue(ctx).state().hooks.sortedBy { it.createdAt } }
    fun find(ctx: Context, slug: String) = all(ctx).firstOrNull { it.slug == slug.trim() }

    /** Schema nativo do WhatsApp: só id/chat obrigatórios; demais campos anuláveis (o WhatsApp Web manda null). */
    fun whatsAppSchema(): JsonObject = WebhookSchemaHealth.objectSchema(WhatsAppHub.SCHEMA, WA_REQUIRED)
    private val WA_REQUIRED = listOf("id", "chat")
    @Volatile private var migrated = false

    /** O webhook do WhatsApp existente vira um item do Hub; schema antigo é atualizado e erros de formato antigos somem. */
    private fun ensureWhatsApp(ctx: Context) {
        val qq = queue(ctx)
        val schema = whatsAppSchema().toString()
        val cur = qq.hook(HubWebhook.WHATSAPP_SLUG)
        if (cur == null) qq.upsertHook(HubWebhook(slug = HubWebhook.WHATSAPP_SLUG, name = "WhatsApp · mensagem recebida", origin = HubWebhook.ORIGIN_WHATSAPP,
            description = "Cada mensagem recebida no WhatsApp (mesmas regras de API Hub › WhatsApp).", eventSchema = schema,
            sample = WhatsAppHub.sample(WhatsAppHub.config(ctx)).toString(), ratePerMinute = 120, createdAt = 0))
        else if (cur.eventSchema != schema) qq.upsertHook(cur.copy(eventSchema = schema))
        if (!migrated) { migrated = true
            qq.state().hooks.filter { WebhookSchemaHealth.isSchemaError(it.lastError) }.forEach { qq.upsertHook(it.copy(lastError = "")) }
            qq.state().chatTriggers.filter { WebhookSchemaHealth.isSchemaError(it.lastError) }.forEach { qq.upsertChatTrigger(it.copy(lastError = "")) }
        }
    }

    fun localUrl(h: HubWebhook) = "http://127.0.0.1:${WaLocalServer.port}/hook/${h.slug}/${h.token}"

    fun schemaOf(h: HubWebhook): JsonObject = WebhookSchema.normalize(h.eventSchema) ?: JsonObject(emptyMap())
    fun sampleOf(h: HubWebhook): JsonObject = (WebhookSchema.parse(h.sample) ?: WebhookSchema.sampleOf(schemaOf(h)) as? JsonObject) ?: JsonObject(emptyMap())

    /** Grava sem reagendar o poll (estado/estatísticas). */
    fun persist(ctx: Context, h: HubWebhook) { queue(ctx).upsertHook(h); changed() }
    fun save(ctx: Context, h: HubWebhook) {
        queue(ctx).upsertHook(h); WebhookPollWorker.cancel(ctx, h.slug); changed()
        (ctx.applicationContext as? dev.fluwy.app.FluwyApp)?.let { WebhookPollLoop.sync(it); WebhookPollLoop.pokeNow(h.slug) }
    }
    fun remove(ctx: Context, slug: String) {
        if (slug == HubWebhook.WHATSAPP_SLUG) return
        WebhookPollWorker.cancel(ctx, slug); queue(ctx).removeHook(slug); changed()
        (ctx.applicationContext as? dev.fluwy.app.FluwyApp)?.let { WebhookPollLoop.sync(it) }
    }
    fun setEnabled(ctx: Context, slug: String, on: Boolean) = find(ctx, slug)?.let { save(ctx, it.copy(enabled = on, lastError = if (on) "" else it.lastError, failures = 0, retryUntil = 0, nextPollAt = null, pollStatus = "")) }
    /** Configuração do poll pela UI (intervalo em s, pausa por bateria). */
    fun setPollOptions(ctx: Context, slug: String, intervalSeconds: Int? = null, pauseOnPowerSave: Boolean? = null) = find(ctx, slug)?.let { h ->
        save(ctx, h.copy(intervalSeconds = (intervalSeconds ?: h.intervalSeconds).coerceIn(WebhookPollPolicy.MIN_INTERVAL_S, WebhookPollPolicy.MAX_INTERVAL_S),
            pauseOnPowerSave = pauseOnPowerSave ?: h.pauseOnPowerSave, nextPollAt = if (intervalSeconds != null) null else h.nextPollAt)) }
    fun pollNow(ctx: Context, slug: String) { (ctx.applicationContext as? dev.fluwy.app.FluwyApp)?.let { WebhookPollLoop.sync(it) }; WebhookPollLoop.pokeNow(slug) }

    // ---------- dead-letter ----------
    fun deadLetters(ctx: Context, slug: String) = queue(ctx).deadFor(slug).map { it to queue(ctx).event(it.slug, it.eventId) }
    fun retryDead(ctx: Context, d: WebhookDelivery) { queue(ctx).retryOne(d); changed(); kick() }
    fun retryAllDead(ctx: Context, slug: String) { queue(ctx).retryDead(slug); changed(); kick() }
    fun discardDead(ctx: Context, d: WebhookDelivery) { queue(ctx).discard(d); changed() }
    fun discardAllDead(ctx: Context, slug: String) { queue(ctx).discardDead(slug); changed() }
    fun regenerateToken(ctx: Context, slug: String) = find(ctx, slug)?.let { save(ctx, it.copy(token = WebhookSecurity.newToken())) }

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        dev.fluwy.app.workflow.WfQuality.hubWebhookFields = { slug -> find(app, slug)?.let { WebhookSchema.fields(schemaOf(it)) }.orEmpty() }
        all(app).forEach { WebhookPollWorker.cancel(app, it.slug) }  // agendamentos antigos de 15 min
        (app as? dev.fluwy.app.FluwyApp)?.let { WebhookPollLoop.sync(it) }
        WebhookTunnel.restore(app)
        // Servidor local global (todas as rotas: /hook/<slug>/<token>, /whatsapp, /webapi): health check a cada 30 s.
        scope.launch {
            while (true) {
                runCatching { WebhookServerHealth.ensure(app) }.onFailure { ErrorLog.log("webhooks", it, "health check do servidor local") }
                runCatching { WhatsAppHub.watchdog(app) }.onFailure { ErrorLog.log("webhooks", it, "watchdog do escutador do WhatsApp") }
                dev.fluwy.app.triggers.TriggerWatchdog.sweep(app)  // escutadores/loops/agendas que deveriam ter disparado
                kotlinx.coroutines.delay(30_000)
            }
        }
        runCatching { if (wantsWhatsApp(app)) WhatsAppHub.start(app) }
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
        if (!h.enabled) { WebhookAudit.log("evento ignorado slug=$slug origem=$source: webhook pausado"); return IngestResult(false, "webhook pausado") }
        // Nunca guardar/entregar tokens que tenham vindo no payload (ex.: URL do webhook do WhatsApp).
        val payload = WebhookSchema.normalizePayload(schemaOf(h), JsonObject(payload0 - "webhook" - "__token")) as JsonObject
        val raw = payload.toString()
        if (raw.toByteArray().size > HubWebhook.MAX_PAYLOAD_BYTES) return IngestResult(false, "payload grande demais")
        val now = System.currentTimeMillis()
        if (rateLimited && source != "push" && !limiter.allow("in|$slug", h.ratePerMinute, now)) {
            ErrorLog.log("webhooks", "rate limit: evento descartado em $slug ($source)"); WebhookAudit.log("evento descartado slug=$slug: limite por minuto"); return IngestResult(false, "limite de eventos por minuto")
        }
        val warnings = WebhookSchema.validate(schemaOf(h), payload).take(10)
        val id = WebhookRouter.eventId(payload)
        val ev = WebhookEvent(id = id, slug = slug, receivedAt = now, payload = raw, warnings = warnings, source = source)
        val targets = WebhookRouter.targets(slug, payload, flowNodes(ctx), queue(ctx).state().chatTriggers)
        WebhookAudit.routing(slug, source, id, payload, flowNodes(ctx), queue(ctx).state().chatTriggers, targets)
        if (!queue(ctx).enqueue(ev, targets)) { WebhookAudit.log("evento duplicado slug=$slug id=${WebhookAudit.short(id)} (já recebido)"); return IngestResult(true, "duplicado (já recebido)", id) }
        android.util.Log.i("FluwyWebhook", "evento slug=$slug origem=$source id=${id.take(40)} destinos=${targets.size} avisos=${warnings.size}")
        // Formato divergente é só aviso no evento (o evento segue roteado); limpa erro de formato antigo.
        if (WebhookSchemaHealth.isSchemaError(h.lastError)) persist(ctx, (find(ctx, slug) ?: h).copy(lastError = ""))
        changed(); wake.trySend(Unit)
        return IngestResult(true, "${targets.size} destino(s)", id)
    }

    fun test(ctx: Context, slug: String): IngestResult {
        val h = find(ctx, slug) ?: return IngestResult(false, "webhook não existe")
        val p = JsonObject(sampleOf(h) + ("id" to JsonPrimitive("teste_" + System.currentTimeMillis())))
        return ingest(ctx, slug, p, "teste", rateLimited = false)
    }

    private fun flowNodes(ctx: Context): List<WebhookRouter.FlowNode> = WorkflowStore.flows.value.flatMap { w ->
        w.nodes.filter { it.type == NODE_TYPE }.map { n ->
            val slug = n.config["webhook"].orEmpty().trim()
            WebhookRouter.FlowNode(w.id, n.id, w.enabled, slug, WebhookFlowFilter.of(n.config, find(ctx, slug)?.let { WebhookSchema.fields(schemaOf(it)).map { f -> f.first } }.orEmpty()))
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

    /** Algum gatilho de chat ou fluxo ativo consome este webhook? Sem consumidor, o poll não gasta a aba das Web APIs. */
    fun hasConsumers(ctx: Context, slug: String): Boolean =
        queue(ctx).state().chatTriggers.any { it.enabled && it.slug == slug } ||
            WorkflowStore.flows.value.any { w -> w.enabled && w.nodes.any { it.type == NODE_TYPE && it.config["webhook"].orEmpty().trim() == slug } }

    /** O escutador do WhatsApp precisa rodar mesmo com o "webhook do WhatsApp" desligado se algo consome o item whatsapp. */
    fun wantsWhatsApp(ctx: Context): Boolean {
        val h = queue(ctx).hook(HubWebhook.WHATSAPP_SLUG) ?: return false
        if (!h.enabled) return false
        return queue(ctx).state().chatTriggers.any { it.enabled && it.slug == HubWebhook.WHATSAPP_SLUG } ||
            WorkflowStore.flows.value.any { w -> w.enabled && w.nodes.any { it.type == NODE_TYPE && it.config["webhook"].orEmpty().trim() == HubWebhook.WHATSAPP_SLUG } }
    }

    /** Busca tolerante (agente): slug, id ou nome, sem diferenciar maiúsculas. */
    fun resolve(ctx: Context, key: String): HubWebhook? {
        val k = key.trim(); if (k.isEmpty()) return null
        val all = all(ctx)
        return all.firstOrNull { it.slug.equals(k, true) } ?: all.firstOrNull { it.id.equals(k, true) } ?: all.firstOrNull { it.name.equals(k, true) }
            ?: all.firstOrNull { WebhookFilterLogic.norm(it.name) == WebhookFilterLogic.norm(k) } ?: all.singleOrNull { WebhookFilterLogic.norm(it.name).contains(WebhookFilterLogic.norm(k)) }
    }

    /** Resumo para o modelo (sem token): slug, origem, estado, formato de saída e expressões. */
    fun describeForModel(ctx: Context, h: HubWebhook): String {
        val s = schemaOf(h)
        return "- ${h.slug} · ${h.name} · origem ${h.origin}" + (if (h.origin == HubWebhook.ORIGIN_POLL) " (${if (h.pollKind == "webapi") "web api " + h.webApiSlug else h.piece + "/" + h.action}, a cada ${WebhookPollPolicy.intervalMs(h) / 1000} s)" else "") +
            " · ${h.state}\n  ${h.description}\n  formato de saída (campos):\n" + WebhookSchema.describe(s).prependIndent("  ") +
            "\n  exemplo: " + sampleOf(h).toString().take(800) + "\n  expressões: " + WebhookSchema.expressions(s).take(15).joinToString(" ")
    }

    private val pretty = Json { prettyPrint = true }
    fun pretty(s: String): String = runCatching { pretty.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), Json.parseToJsonElement(s)) }.getOrDefault(s)
}
