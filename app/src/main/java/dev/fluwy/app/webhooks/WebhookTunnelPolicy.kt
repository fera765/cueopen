package dev.fluwy.app.webhooks

import kotlinx.serialization.Serializable

/**
 * Túnel opcional para receber webhooks push da internet. DESLIGADO por padrão; só o usuário liga (tela do Hub),
 * com a própria conta: Cloudflare Tunnel (token do túnel + hostname público configurado no painel) ou ngrok
 * (authtoken, domínio opcional). O túnel aponta para uma porta "portão" que só atende /hook/<slug>/<token>
 * (nada de /webapi ou /whatsapp). Token na URL continua obrigatório; HMAC opcional. Puro (JVM).
 */
@Serializable
data class WebhookTunnelConfig(
    /** "cloudflare" | "ngrok". */
    val provider: String = PROVIDER_CLOUDFLARE,
    val enabled: Boolean = false,
    /** Cloudflare: hostname público do túnel (ex.: hooks.meudominio.com). ngrok: domínio reservado opcional. */
    val hostname: String = "",
    /** Momento em que o usuário confirmou os avisos de exposição (0 = nunca). */
    val acknowledgedAt: Long = 0,
) {
    companion object {
        const val PROVIDER_CLOUDFLARE = "cloudflare"
        const val PROVIDER_NGROK = "ngrok"
    }
}

object WebhookTunnelPolicy {
    val WARNINGS = listOf(
        "Qualquer pessoa na internet que souber a URL completa (com o token) poderá enviar eventos para este aparelho.",
        "Os eventos disparam fluxos e acordam chats: trate o conteúdo como não confiável e ative o HMAC quando o serviço de origem suportar.",
        "O tráfego passa pelos servidores do provedor escolhido (Cloudflare ou ngrok), sob a sua conta e os termos dele.",
        "Só as rotas /hook/<slug>/<token> ficam expostas; regenere o token se a URL vazar e desligue o túnel quando não precisar.",
    )

    private val HOST = Regex("^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")

    fun normalizeHost(s: String): String = s.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/').trimEnd('.')

    /** Problemas antes de ligar; vazio = pode ligar. */
    fun validate(c: WebhookTunnelConfig, token: String): List<String> = listOfNotNull(
        if (c.provider !in setOf(WebhookTunnelConfig.PROVIDER_CLOUDFLARE, WebhookTunnelConfig.PROVIDER_NGROK)) "provedor inválido" else null,
        if (token.isBlank()) (if (c.provider == WebhookTunnelConfig.PROVIDER_NGROK) "informe o authtoken do ngrok" else "informe o token do Cloudflare Tunnel") else null,
        if (token.isNotBlank() && (token.length < 20 || token.any { it.isWhitespace() })) "token com formato inválido" else null,
        if (c.provider == WebhookTunnelConfig.PROVIDER_CLOUDFLARE && !HOST.matches(normalizeHost(c.hostname))) "informe o hostname público do túnel (ex.: hooks.seudominio.com)" else null,
        if (c.provider == WebhookTunnelConfig.PROVIDER_NGROK && c.hostname.isNotBlank() && !HOST.matches(normalizeHost(c.hostname))) "domínio do ngrok inválido" else null,
        if (c.acknowledgedAt <= 0) "confirme os avisos de exposição" else null,
    )

    private val NGROK_URL = Regex("\"url\"\\s*:\\s*\"(https://[a-z0-9.-]+)\"")

    /** URL pública base: Cloudflare = hostname configurado; ngrok = última URL do log (ou domínio reservado). */
    fun baseUrl(c: WebhookTunnelConfig, log: String): String? = when (c.provider) {
        WebhookTunnelConfig.PROVIDER_CLOUDFLARE -> normalizeHost(c.hostname).takeIf { it.isNotBlank() }?.let { "https://$it" }
        else -> NGROK_URL.findAll(log).lastOrNull()?.groupValues?.get(1) ?: normalizeHost(c.hostname).takeIf { it.isNotBlank() && log.contains("started tunnel") }?.let { "https://$it" }
    }

    /** Cloudflare: o túnel está de pé quando o cloudflared registrou conexão com a borda. */
    fun cloudflareConnected(log: String) = log.contains("Registered tunnel connection") || log.contains("Connection registered")

    fun publicUrl(base: String, h: HubWebhook) = base.trimEnd('/') + "/hook/${h.slug}/${h.token}"

    /** Remove o token do provedor de um texto (antes de log/UI). */
    fun redact(text: String, token: String): String = if (token.length >= 8) text.replace(token, "***") else text
}
