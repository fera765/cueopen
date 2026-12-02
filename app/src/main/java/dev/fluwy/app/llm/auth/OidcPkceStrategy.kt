package dev.fluwy.app.llm.auth

import java.net.URLDecoder
import java.net.URLEncoder

data class OidcConfig(
    val authorizeUrl: String,
    val tokenUrl: String,
    val scopes: List<String>,
    val resource: String? = null,
    val issuer: String,
    val jwksUrl: String? = null,
    val revokeUrl: String? = null,
    /** client_id de registro dinâmico (o servidor emite o definitivo no callback). */
    val dynamicClientId: String? = null,
    val agentNameHint: String? = null,
    /** Escopo sem o qual o login não serve para inferência. */
    val requiredScope: String? = null,
    val callbackPath: String = "/auth/callback",
)

/**
 * OIDC Authorization Code + PKCE S256 para cliente público (sem secret), com registro dinâmico opcional
 * (padrão do Sign in with ChatGPT). O redirect é loopback 127.0.0.1 numa porta efêmera ([LoopbackListener]).
 */
class OidcPkceStrategy(
    val config: OidcConfig,
    private val poster: FormPoster,
    private val verifier: IdTokenVerifier?,
) : AuthStrategy {
    override val kind = AuthKind.OIDC_PKCE

    data class Pending(val attempt: Pkce.Attempt, val redirectUri: String, val clientId: String, val registering: Boolean)

    sealed class Callback {
        data class Code(val code: String, val clientId: String) : Callback()
        object Denied : Callback()
        data class Invalid(val reason: String) : Callback()
    }

    /** Nova tentativa: usa o client_id emitido antes, se houver; senão registra dinamicamente. */
    fun pending(redirectUri: String, issuedClientId: String?): Pending {
        val reg = issuedClientId.isNullOrBlank()
        val cid = if (reg) requireNotNull(config.dynamicClientId) { "Provedor sem client_id" } else issuedClientId!!
        return Pending(Pkce.attempt(), redirectUri, cid, reg)
    }

    fun authorizeUrl(p: Pending, hostId: String?, idTokenHint: String? = null): String {
        val q = linkedMapOf(
            "response_type" to "code",
            "client_id" to p.clientId,
            "redirect_uri" to p.redirectUri,
            "scope" to config.scopes.joinToString(" "),
            "state" to p.attempt.state,
            "nonce" to p.attempt.nonce,
            "code_challenge" to p.attempt.challenge,
            "code_challenge_method" to "S256",
        )
        config.resource?.let { q["resource"] = it }
        if (p.registering) config.agentNameHint?.let { q["agent_name_hint"] = it }
        hostId?.let { q["ext_agent_host_id"] = it }
        if (!p.registering && !idTokenHint.isNullOrBlank()) q["id_token_hint"] = idTokenHint
        return config.authorizeUrl + "?" + q.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
    }

    fun parseCallback(params: Map<String, String>, p: Pending): Callback {
        if (params["state"] != p.attempt.state) return Callback.Invalid("state não confere")
        params["error"]?.let { return if (it == "access_denied") Callback.Denied else Callback.Invalid(it) }
        val code = params["code"].orEmpty().ifBlank { return Callback.Invalid("sem code") }
        val returned = params["client_id"].orEmpty()
        val cid = when {
            p.registering && returned.isBlank() -> return Callback.Invalid("registro sem client_id emitido")
            p.registering -> returned
            returned.isNotBlank() && returned != p.clientId -> return Callback.Invalid("client_id diferente do registrado")
            else -> p.clientId
        }
        return Callback.Code(code, cid)
    }

    /** Troca o código. Lança [OAuthError] com o código OAuth quando o servidor recusa. */
    fun exchange(code: String, clientId: String, p: Pending, now: Long): Credential.OAuth {
        val form = linkedMapOf("grant_type" to "authorization_code", "client_id" to clientId, "code" to code,
            "code_verifier" to p.attempt.verifier, "redirect_uri" to p.redirectUri)
        config.resource?.let { form["resource"] = it }
        val (status, body) = poster.post(config.tokenUrl, form)
        val o = TokenResponses.parse(body)
        val t = TokenResponses.tokens(o)
        if (status !in 200..299 || t == null) throw OAuthError(TokenResponses.errorCode(o).ifBlank { "http_$status" })
        val scopes = t.scope?.let { TokenResponses.scopes(it) } ?: config.scopes.toSet()
        config.requiredScope?.let { if (it !in scopes) throw OAuthError("scope_missing:$it") }
        verifier?.verify(t.idToken, issuer = config.issuer, audience = clientId, nonce = p.attempt.nonce, now = now)
        return Credential.OAuth(clientId, t.access, t.refresh, if (t.expiresIn > 0) now + t.expiresIn * 1000 else 0L, scopes, t.idToken)
    }

    override suspend fun refresh(c: Credential.OAuth): RefreshOutcome {
        val form = linkedMapOf("grant_type" to "refresh_token", "client_id" to c.clientId, "refresh_token" to c.refresh)
        config.resource?.let { form["resource"] = it }
        return try {
            val (status, body) = poster.post(config.tokenUrl, form)
            TokenResponses.classify(status, body, c, System.currentTimeMillis())
        } catch (e: java.io.IOException) { RefreshOutcome.Transient("rede: ${e.message}") }
    }

    override suspend fun revoke(c: Credential) {
        if (c !is Credential.OAuth) return
        revokeBestEffort(poster, config.revokeUrl, c.clientId, c.refresh.ifBlank { c.access }, if (c.refresh.isNotBlank()) "refresh_token" else "access_token")
    }

    companion object {
        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        fun queryParams(rawQuery: String): Map<String, String> = rawQuery.split('&').filter { '=' in it }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
    }
}

class OAuthError(val code: String) : Exception("OAuth: $code")

/** Configuração do Sign in with ChatGPT (developers.openai.com/siwc). */
object Siwc {
    const val ISSUER = "https://auth.openai.com"
    val config = OidcConfig(
        authorizeUrl = "$ISSUER/api/accounts/authorize",
        tokenUrl = "$ISSUER/api/accounts/oauth/token",
        scopes = listOf("openid", "profile", "email", "offline_access", "resource.invoke", "chatgpt.tokens.use.direct"),
        resource = "https://api.openai.com/v1",
        issuer = ISSUER,
        jwksUrl = "$ISSUER/.well-known/jwks.json",
        revokeUrl = null, // a OpenAI não documenta revogação para este fluxo; desconectar apaga localmente.
        dynamicClientId = "dynamic_agent_client",
        agentNameHint = "Fluwy",
        requiredScope = "chatgpt.tokens.use.direct",
    )
    const val USAGE_URL = "https://chatgpt.com/#settings/Usage"
}
