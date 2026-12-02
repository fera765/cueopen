package dev.fluwy.app.llm.auth

import dev.fluwy.app.llm.ProviderCatalog

/** Como o usuário entra no provedor (equivalente aos "signIn kinds" dos drivers do OpenBot). */
enum class AuthKind(val label: String) {
    API_KEY("Chave de API"),
    OIDC_PKCE("Login oficial (OAuth + PKCE)"),
    KEY_EXCHANGE_PKCE("Login (OAuth PKCE → chave da sua conta)"),
    DEVICE_CODE("Login por código (app OAuth seu)"),
    NONE("Sem credencial (local)"),
}

/** Formato do fio de inferência. */
enum class WireProtocol { CHAT_COMPLETIONS, RESPONSES, ANTHROPIC_MESSAGES }

data class ProviderDescriptor(
    val id: String,
    val displayName: String,
    val authKind: AuthKind,
    val wire: WireProtocol = WireProtocol.CHAT_COMPLETIONS,
    val signInMessage: String = "",
    /** Linha curta sobre termos do fornecedor (mostrada no card). */
    val terms: String = "",
    /** Endpoint RFC 7009, quando o fornecedor publica um. */
    val revokeUrl: String? = null,
)

/** Tabela de descritores: uma linha por provedor; os não listados caem no padrão pelo [ProviderCatalog]. */
object ProviderDescriptors {
    const val NO_SUBSCRIPTION = "Assinatura não permitida em apps de terceiros pelo fornecedor — use API key"

    private val table: Map<String, ProviderDescriptor> = listOf(
        ProviderDescriptor("chatgpt", "ChatGPT", AuthKind.OIDC_PKCE, WireProtocol.RESPONSES,
            signInMessage = "Entrar com ChatGPT",
            terms = "Usa o seu plano do ChatGPT pelo Sign in with ChatGPT oficial (app open source)"),
        ProviderDescriptor("claude", "Claude (Anthropic)", AuthKind.API_KEY, WireProtocol.ANTHROPIC_MESSAGES, terms = NO_SUBSCRIPTION),
        ProviderDescriptor("gemini", "Google Gemini", AuthKind.API_KEY, terms = NO_SUBSCRIPTION),
        ProviderDescriptor("meta", "Meta Model API", AuthKind.API_KEY, terms = NO_SUBSCRIPTION),
        ProviderDescriptor("openrouter", "OpenRouter", AuthKind.KEY_EXCHANGE_PKCE, signInMessage = "Entrar com OpenRouter",
            terms = "Login oficial gera uma chave da sua conta"),
        ProviderDescriptor("opencode-go", "OpenCode Go", AuthKind.API_KEY, terms = "Chave de API do console OpenCode"),
        ProviderDescriptor("opencode-zen", "OpenCode Zen", AuthKind.API_KEY, terms = "Chave de API do console OpenCode"),
    ).associateBy { it.id }

    fun of(id: String): ProviderDescriptor = table[id] ?: ProviderCatalog.byId(id).let { p ->
        val kind = when {
            p == null -> AuthKind.API_KEY
            !p.needsKey -> AuthKind.NONE
            p.device != null -> AuthKind.DEVICE_CODE
            else -> AuthKind.API_KEY
        }
        ProviderDescriptor(id, p?.name ?: "Personalizado", kind)
    }

    /** Protocolo pela Base URL (o provedor pode estar ativo ou roteado). */
    fun wireFor(baseUrl: String): WireProtocol = ProviderCatalog.byBaseUrl(baseUrl)?.id?.let { of(it).wire } ?: WireProtocol.CHAT_COMPLETIONS
}
