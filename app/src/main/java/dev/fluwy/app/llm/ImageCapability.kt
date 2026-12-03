package dev.fluwy.app.llm

import dev.fluwy.app.data.Settings
import dev.fluwy.app.llm.auth.ProviderAuth
import java.net.URI
import java.security.MessageDigest

/**
 * Capacidade de gerar imagem por credencial. O Sign in with ChatGPT (developers.openai.com/siwc, "Unsupported tools")
 * não permite geração de imagem; outras credenciais que o provedor recusar com limite de autorização
 * (rejected_by_hardened_oauth_boundary / scope_not_authorized) ficam marcadas e não são retentadas.
 */
object ImageCapability {
    /** Persistência das recusas (o app liga em SharedPreferences; nos testes fica só em memória). */
    interface Store { fun load(): Set<String>; fun save(keys: Set<String>) }

    @Volatile var store: Store? = null
    private val denied = mutableSetOf<String>()
    @Volatile private var loaded = false

    private val BOUNDARY = Regex("(?i)rejected_by_hardened_oauth_boundary|scope_not_authorized|not authorized for the requested operation")

    /** Recusa definitiva da credencial (não é falha transitória): não retentar. */
    fun isBoundaryRejection(message: String?): Boolean = message != null && BOUNDARY.containsMatchIn(message)

    /** Política documentada: SIWC não gera imagem. */
    fun forbiddenByPolicy(apiKey: String): Boolean = ProviderAuth.sentinelId(apiKey) == "chatgpt"

    fun credentialKey(baseUrl: String, apiKey: String): String {
        val host = runCatching { URI(baseUrl.trim()).host?.lowercase() }.getOrNull().orEmpty()
        val who = ProviderAuth.sentinelId(apiKey)?.let { "oauth:$it" }
            ?: MessageDigest.getInstance("SHA-256").digest(apiKey.trim().toByteArray()).take(6).joinToString("") { "%02x".format(it) }
        return "$host|$who"
    }

    private fun ensureLoaded() = synchronized(denied) {
        if (!loaded) { loaded = true; store?.let { st -> runCatching { denied += st.load() } } }
    }

    fun allowed(baseUrl: String, apiKey: String): Boolean {
        if (forbiddenByPolicy(apiKey)) return false
        ensureLoaded()
        return synchronized(denied) { credentialKey(baseUrl, apiKey) !in denied }
    }

    fun markDenied(baseUrl: String, apiKey: String) {
        ensureLoaded()
        val snap = synchronized(denied) { denied += credentialKey(baseUrl, apiKey); denied.toSet() }
        store?.let { runCatching { it.save(snap) } }
    }

    /** Só para testes. */
    fun resetForTests() = synchronized(denied) { denied.clear(); loaded = false; store = null }

    /** Credenciais candidatas: a do modelo ativo primeiro, depois os outros provedores salvos (com o modelo de cada um). */
    fun candidates(s: Settings, model: String): List<Pair<Settings, String>> {
        val first = ProviderRoute.route(s, model.ifBlank { s.model })
        val seen = mutableSetOf(first.first.baseUrl.trim() + "|" + first.first.apiKey.trim())
        val rest = s.savedProviders.values.mapNotNull { v ->
            val key = v.getOrNull(0).orEmpty(); val base = v.getOrNull(1).orEmpty()
            if (base.isBlank() || !seen.add(base.trim() + "|" + key.trim())) null
            else s.copy(baseUrl = base, apiKey = key) to v.getOrNull(2).orEmpty()
        }
        return listOf(first) + rest
    }

    private val GENERATOR = Regex("(?i)(?:^|[_\\s-])(image|imagem|img|draw|desenh)")
    private val NOT_GENERATOR = Regex("(?i)download|send|enviar|upload|read|ler|ocr|describe")

    /** Web API que gera imagem (pelo slug/nome), ex.: duck_image. */
    fun isImageGenerator(slug: String, name: String): Boolean = GENERATOR.containsMatchIn("$slug $name") && !NOT_GENERATOR.containsMatchIn(slug)

    /** Mensagem curta, sem JSON cru: só o campo "message" do erro do provedor, quando houver. */
    fun shortError(message: String?): String {
        val m = message.orEmpty()
        val inner = Regex("\"message\"\\s*:\\s*\"([^\"]{1,200})\"").find(m)?.groupValues?.get(1)
        val code = Regex("HTTP (\\d{3})").find(m)?.groupValues?.get(1)
        return listOfNotNull(code?.let { "HTTP $it" }, inner ?: m.substringBefore('{').trim().trimEnd(':').take(160).ifBlank { null })
            .joinToString(": ").ifBlank { "falha desconhecida" }
    }
}
