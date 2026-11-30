package dev.fluwy.app.webhooks

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persistência local dos webhooks (arquivo JSON atômico em [dir]): definições, últimos N eventos por webhook,
 * ids já vistos (idempotência), entregas pendentes (outbox at-least-once com backoff) e dead-letter.
 * Tudo é gravado ANTES de entregar: se o app reiniciar, as entregas pendentes são retomadas. Puro (JVM).
 */
class WebhookQueue(private val dir: File, private val keepEvents: Int = 50, private val keepSeen: Int = 2_000) {
    @Serializable
    data class State(
        val hooks: List<HubWebhook> = emptyList(),
        val events: List<WebhookEvent> = emptyList(),
        val seen: List<String> = emptyList(),
        val outbox: List<WebhookDelivery> = emptyList(),
        val chatTriggers: List<ChatWebhookTrigger> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file get() = File(dir, "webhooks.json")
    @Volatile private var cache: State? = null

    @Synchronized fun state(): State = cache ?: runCatching { json.decodeFromString(State.serializer(), file.readText()) }.getOrDefault(State()).also { cache = it }

    @Synchronized fun update(f: (State) -> State): State {
        val n = f(state())
        dir.mkdirs()
        val tmp = File(dir, "webhooks.json.tmp")
        tmp.writeText(json.encodeToString(State.serializer(), n))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        cache = n
        return n
    }

    fun hook(slug: String) = state().hooks.firstOrNull { it.slug == slug }
    /** Atualiza um webhook a partir do estado ATUAL (não sobrescreve contadores gravados por ingest em paralelo). */
    fun updateHook(slug: String, f: (HubWebhook) -> HubWebhook) = update { s -> s.copy(hooks = s.hooks.map { if (it.slug == slug) f(it) else it }) }
    fun upsertHook(h: HubWebhook) = update { s -> s.copy(hooks = s.hooks.filterNot { it.slug == h.slug } + h) }
    fun removeHook(slug: String) = update { s -> s.copy(hooks = s.hooks.filterNot { it.slug == slug }, events = s.events.filterNot { it.slug == slug },
        outbox = s.outbox.filterNot { it.slug == slug }, chatTriggers = s.chatTriggers.filterNot { it.slug == slug }) }
    fun events(slug: String) = state().events.filter { it.slug == slug }.sortedByDescending { it.receivedAt }

    /** Chave de idempotência: o id que veio no payload ou o hash do conteúdo. */
    fun dedupeKey(slug: String, eventId: String) = "$slug|$eventId"

    /**
     * Grava o evento e suas entregas numa única escrita. Devolve false se o id já foi visto (duplicado).
     */
    @Synchronized fun enqueue(e: WebhookEvent, targets: List<String>): Boolean {
        val key = dedupeKey(e.slug, e.id)
        if (key in state().seen) return false
        update { s ->
            val outbox = s.outbox + targets.map { WebhookDelivery(e.id, e.slug, it) }
            // Eventos com entrega pendente ou em dead-letter não saem da janela (payload necessário para reenviar).
            val pinned = outbox.map { it.slug to it.eventId }.toHashSet()
            val evs = (listOf(e) + s.events).groupBy { it.slug }.flatMap { (_, l) ->
                val sorted = l.sortedByDescending { it.receivedAt }
                (sorted.take(keepEvents) + sorted.drop(keepEvents).filter { (it.slug to it.id) in pinned }.take(500))
            }
            s.copy(events = evs, seen = (listOf(key) + s.seen).take(keepSeen),
                outbox = outbox,
                hooks = s.hooks.map { if (it.slug == e.slug) it.copy(events = it.events + 1, lastEventAt = e.receivedAt) else it })
        }
        return true
    }

    fun due(now: Long): List<WebhookDelivery> = state().outbox.filter { !it.dead && it.nextAt <= now }
    fun dead(): List<WebhookDelivery> = state().outbox.filter { it.dead }
    fun event(slug: String, id: String) = state().events.firstOrNull { it.slug == slug && it.id == id }

    fun done(d: WebhookDelivery) = update { s -> s.copy(outbox = s.outbox.filterNot { it.eventId == d.eventId && it.target == d.target }) }

    /** Falha: reagenda com backoff exponencial (5 s, 10 s, 20 s … até 30 min); após [maxAttempts] vai para dead-letter. */
    fun failed(d: WebhookDelivery, error: String, now: Long, maxAttempts: Int = 6) = update { s ->
        s.copy(outbox = s.outbox.map { x ->
            if (x.eventId != d.eventId || x.target != d.target) x else {
                val n = x.attempts + 1
                x.copy(attempts = n, lastError = error.take(200), dead = n >= maxAttempts, nextAt = now + backoffMs(n))
            }
        })
    }

    /** Adia sem contar tentativa (coalescência/anti-tempestade). */
    fun defer(ds: List<WebhookDelivery>, at: Long) = update { s ->
        val keys = ds.map { it.eventId to it.target }.toSet()
        s.copy(outbox = s.outbox.map { if ((it.eventId to it.target) in keys) it.copy(nextAt = at) else it })
    }

    fun retryDead(slug: String? = null) = update { s -> s.copy(outbox = s.outbox.map { if (it.dead && (slug == null || it.slug == slug)) it.copy(dead = false, attempts = 0, nextAt = 0, lastError = "") else it }) }

    // ---------- dead-letter por webhook ----------
    fun deadFor(slug: String) = state().outbox.filter { it.dead && it.slug == slug }
    private fun same(a: WebhookDelivery, b: WebhookDelivery) = a.eventId == b.eventId && a.target == b.target
    fun retryOne(d: WebhookDelivery) = update { s -> s.copy(outbox = s.outbox.map { if (same(it, d)) it.copy(dead = false, attempts = 0, nextAt = 0, lastError = "") else it }) }
    fun discard(d: WebhookDelivery) = update { s -> s.copy(outbox = s.outbox.filterNot { same(it, d) && it.dead }) }
    fun discardDead(slug: String) = update { s -> s.copy(outbox = s.outbox.filterNot { it.dead && it.slug == slug }) }

    fun upsertChatTrigger(t: ChatWebhookTrigger) = update { s -> s.copy(chatTriggers = s.chatTriggers.filterNot { it.id == t.id } + t) }
    fun removeChatTrigger(id: String) = update { s -> s.copy(chatTriggers = s.chatTriggers.filterNot { it.id == id }, outbox = s.outbox.filterNot { it.target == "chat:$id" }) }

    companion object {
        fun backoffMs(attempt: Int): Long = (5_000L shl (attempt - 1).coerceIn(0, 10)).coerceAtMost(30 * 60_000L)
    }
}
