package dev.fluwy.app.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Verificação humana pendente de uma Web API (captcha/needs_human). Estado puro (JVM): o card do chat, a pausa do
 * agente e a retomada leem daqui. Só o usuário resolve a verificação; o app apenas reexecuta UMA vez a chamada que
 * falhou depois que ele toca em Concluir.
 */
object HumanVerifications {
    enum class Status { PENDING, CHECKING, RESOLVED }

    data class Pending(
        val id: String, val sessionId: String, val slug: String, val argsJson: String, val url: String, val domain: String,
        val status: Status = Status.PENDING, val note: String = "", val retried: Boolean = false,
        /** Aba física do pool de Web API (ex.: __webapi__) que parou no desafio: Resolver mostra ESTA view; Concluir refaz nela. */
        val tab: String = "",
    )

    private val _all = MutableStateFlow<Map<String, Pending>>(emptyMap())
    val all: StateFlow<Map<String, Pending>> = _all

    fun get(id: String): Pending? = _all.value[id]

    private fun put(p: Pending) = synchronized(this) { _all.value = (_all.value + (p.id to p)).entries.toList().takeLast(50).associate { it.key to it.value } }

    /** Saída de Web API que pede verificação humana. */
    fun needsHuman(output: String): Boolean = runCatching {
        (Json.parseToJsonElement(output) as? JsonObject)?.get("needs_human")?.let { (it as? JsonPrimitive)?.content == "true" } == true
    }.getOrDefault(output.contains("\"needs_human\":true"))

    fun urlOf(output: String): String = runCatching {
        ((Json.parseToJsonElement(output) as? JsonObject)?.get("url") as? JsonPrimitive)?.content
    }.getOrNull() ?: Regex("\"url\":\"([^\"]+)\"").find(output)?.groupValues?.get(1).orEmpty()

    /** Aba física do pool que devolveu a verificação (campo "tab" do envelope). */
    fun tabOf(output: String): String = runCatching {
        ((Json.parseToJsonElement(output) as? JsonObject)?.get("tab") as? JsonPrimitive)?.content
    }.getOrNull() ?: Regex("\"tab\":\"([^\"]+)\"").find(output)?.groupValues?.get(1).orEmpty()

    /** Abre (ou reaproveita) a pendência da conversa para o mesmo site. Devolve (pendência, nova?). */
    fun open(sessionId: String, slug: String, argsJson: String, url: String, domain: String, id: String = java.util.UUID.randomUUID().toString(), tab: String = ""): Pair<Pending, Boolean> =
        synchronized(this) {
            active(sessionId)?.takeIf { it.domain == domain }?.let { return it to false }
            Pending(id, sessionId, slug, argsJson, url, domain, tab = tab).also { put(it) } to true
        }

    /** Pendência ainda não resolvida da conversa (o agente fica pausado e não repete a chamada). */
    fun active(sessionId: String): Pending? = _all.value.values.lastOrNull { it.sessionId == sessionId && it.status != Status.RESOLVED }

    /** Pendência aberta para o site em qualquer conversa (card único por site). */
    fun activeForDomain(domain: String): Pending? = _all.value.values.lastOrNull { it.domain == domain && it.status != Status.RESOLVED }

    /** Concluir: passa a CHECKING só uma vez por vez (toques repetidos não reexecutam em paralelo). */
    fun beginCheck(id: String): Pending? = synchronized(this) {
        val p = _all.value[id]?.takeIf { it.status == Status.PENDING } ?: return null
        p.copy(status = Status.CHECKING).also { put(it) }
    }

    /** Resultado da reexecução: ainda bloqueada volta a PENDING (com aviso); senão RESOLVED. true = resolvida. */
    fun finishCheck(id: String, retryOutput: String): Boolean = synchronized(this) {
        val p = _all.value[id] ?: return false
        val ok = !needsHuman(retryOutput)
        put(p.copy(status = if (ok) Status.RESOLVED else Status.PENDING, retried = true,
            note = if (ok) "" else "A verificação ainda aparece. Resolva na página e toque em Concluir de novo."))
        ok
    }

    /**
     * Concluir conferiu a aba e o desafio ainda está lá: volta a PENDING sem refazer a chamada (nenhuma requisição ao site).
     */
    fun stillBlocked(id: String, reason: String): Boolean = synchronized(this) {
        val p = _all.value[id] ?: return false
        put(p.copy(status = Status.PENDING, note = "A verificação ainda aparece na página ($reason). Resolva-a e toque em Concluir de novo."))
        true
    }

    /**
     * Para onde o Resolver/Concluir vão: a aba travada do pool quando ela ainda existe ([tabAlive]); senão o Browser
     * do app (mesmo perfil/cookie store) abrindo a mesma URL.
     */
    fun screenKey(p: Pending, loginKey: String, tabAlive: Boolean = true): String = p.tab.takeIf { it.isNotBlank() && tabAlive } ?: loginKey

    /** Resolver vai mostrar o Browser do app (fallback) em vez da aba do pool? */
    fun usesFallback(p: Pending, tabAlive: Boolean): Boolean = p.tab.isBlank() || !tabAlive

    fun resetForTests() = synchronized(this) { _all.value = emptyMap() }
}
