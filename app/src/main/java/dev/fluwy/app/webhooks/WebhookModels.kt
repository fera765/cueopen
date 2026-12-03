package dev.fluwy.app.webhooks

import kotlinx.serialization.Serializable

/**
 * Webhook do API Hub: fonte de eventos com formato de saída bem definido ([eventSchema]).
 * Origens: "push" (POST local em 127.0.0.1), "poll" (verificação periódica de uma Web API/conector, 1 evento por item NOVO)
 * e "whatsapp" (o webhook do WhatsApp existente, exposto como item do Hub).
 */
@Serializable
data class HubWebhook(
    val id: String = java.util.UUID.randomUUID().toString().take(12),
    val slug: String,
    val name: String,
    val description: String = "",
    /** "push" | "poll" | "whatsapp". */
    val origin: String = ORIGIN_PUSH,
    /** JSON Schema (type/properties/required) OU um exemplo do payload; obrigatório. */
    val eventSchema: String,
    /** Payload de exemplo (para Testar e para o teste do fluxo). Vazio = gerado do schema. */
    val sample: String = "",
    /** Segredo do endereço push. Nunca vai ao modelo nem a logs. */
    val token: String = WebhookSecurity.newToken(),
    /** Segredo HMAC opcional: quando preenchido, o POST precisa de X-Fluwy-Signature: sha256=<hex>. */
    val hmacSecret: String = "",
    val enabled: Boolean = true,
    /** Poll: "webapi" (slug do Hub) ou "connector" (peça/ação). */
    val pollKind: String = "",
    val webApiSlug: String = "",
    val piece: String = "",
    val action: String = "",
    val input: String = "{}",
    val connection: String = "",
    /** Legado (WorkManager ≥ 15 min); o loop usa [intervalSeconds]. */
    val intervalMinutes: Int = 15,
    /** Poll: intervalo do loop em segundos (padrão 60, mínimo 15). */
    val intervalSeconds: Int = 60,
    /** Próxima verificação agendada pelo loop (UI: "próximo"). */
    val nextPollAt: Long? = null,
    /** Falhas seguidas (backoff exponencial com jitter). */
    val failures: Int = 0,
    /** Fonte pediu para esperar (429/Retry-After) até este instante. */
    val retryUntil: Long = 0,
    /** Pausar o poll quando o aparelho estiver em economia de bateria (só se o usuário ligar). */
    val pauseOnPowerSave: Boolean = false,
    /** Cursor incremental (epoch s da última verificação OK) para consultas "after:" (Gmail). */
    val cursorSec: Long = 0,
    /** Situação do loop para a UI: "verificando", "aguardando", "recuo", "limite da fonte", "pausado (bateria)". */
    val pollStatus: String = "",
    val baselineDone: Boolean = false,
    val seen: List<String> = emptyList(),
    /** Máximo de eventos aceitos por minuto (rate limit por webhook). */
    val ratePerMinute: Int = 30,
    val lastError: String = "",
    val lastEventAt: Long? = null,
    val lastPollAt: Long? = null,
    val events: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    /** Estado para a UI: pausado, erro ou ativo. */
    val state: String get() = when { !enabled -> "pausado"; lastError.isNotBlank() -> "erro"; else -> "ativo" }

    /** Cópia segura para o modelo/logs: sem token nem segredo HMAC. */
    fun redacted() = copy(token = "", hmacSecret = "")

    companion object {
        const val ORIGIN_PUSH = "push"
        const val ORIGIN_POLL = "poll"
        const val ORIGIN_WHATSAPP = "whatsapp"
        const val WHATSAPP_SLUG = "whatsapp"
        const val MAX_PAYLOAD_BYTES = 256 * 1024
    }
}

/** Evento recebido (persistido): id único, quando chegou, payload validado. */
@Serializable
data class WebhookEvent(
    val id: String,
    val slug: String,
    val receivedAt: Long,
    val payload: String,
    /** Avisos de validação (campos faltando/tipo errado); campos extras são tolerados. */
    val warnings: List<String> = emptyList(),
    val source: String = "",
)

/** Entrega pendente de um evento a um destino (fluxo ou chat): at-least-once com retry e dead-letter. */
@Serializable
data class WebhookDelivery(
    val eventId: String,
    val slug: String,
    /** "flow:<workflowId>:<nodeId>" ou "chat:<triggerId>". */
    val target: String,
    val attempts: Int = 0,
    val nextAt: Long = 0,
    val lastError: String = "",
    val dead: Boolean = false,
)

/** Regra de filtro estruturado sobre o payload (campo/operador/valor). */
@Serializable
data class FilterRule(val field: String, val op: String, val value: String = "")

@Serializable
data class WebhookFilter(
    val rules: List<FilterRule> = emptyList(),
    /** "all" (E) ou "any" (OU). */
    val mode: String = "all",
    /** Fallback: palavras que precisam aparecer em qualquer lugar do payload (vazio = sem fallback). */
    val text: String = "",
)

/** Gatilho de chat: acorda a sessão quando chega um evento do webhook que casa com o filtro. */
@Serializable
data class ChatWebhookTrigger(
    val id: String = java.util.UUID.randomUUID().toString().take(12),
    val sessionId: String,
    val slug: String,
    val condition: String = "",
    val filter: WebhookFilter = WebhookFilter(),
    val instruction: String = "",
    val enabled: Boolean = true,
    /** Janela de coalescência: eventos dentro dela viram UMA mensagem. */
    val debounceSeconds: Int = 60,
    val maxPerHour: Int = 12,
    val firedAt: List<Long> = emptyList(),
    val fired: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    /** Último evento que casou com o filtro (diagnóstico). */
    val lastEventAt: Long? = null,
    /** Último problema ao entregar (ex.: conversa não encontrada); limpo no próximo disparo. */
    val lastError: String = "",
)
