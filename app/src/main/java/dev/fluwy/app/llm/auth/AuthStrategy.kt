package dev.fluwy.app.llm.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException

/** POST form-urlencoded → (HTTP code, corpo). Erro de rede = IOException. Abstraído para testes JVM. */
fun interface FormPoster { fun post(url: String, form: Map<String, String>): Pair<Int, String> }

sealed class RefreshOutcome {
    data class Refreshed(val credential: Credential.OAuth) : RefreshOutcome()
    /** invalid_grant e afins: o refresh token não serve mais — mantém o registro (client_id), pede login. */
    object NeedsLogin : RefreshOutcome()
    /** invalid_client: o registro dinâmico não vale mais — descarta client_id e credencial. */
    object DiscardClient : RefreshOutcome()
    /** Rede/5xx/429: não apaga nada; tenta de novo depois. */
    data class Transient(val reason: String) : RefreshOutcome()
}

/** Estratégia de autenticação de um provedor: começar (UI), renovar e revogar. */
interface AuthStrategy {
    val kind: AuthKind
    suspend fun refresh(c: Credential.OAuth): RefreshOutcome = RefreshOutcome.Transient("sem renovação")
    /** Revogação best effort (RFC 7009); nunca lança. */
    suspend fun revoke(c: Credential) {}
}

object ApiKeyStrategy : AuthStrategy {
    override val kind = AuthKind.API_KEY
    fun begin(key: String): Credential.ApiKey {
        val k = key.trim()
        require(k.isNotEmpty() && k.none { it.isWhitespace() }) { "Cole a chave de API inteira, sem espaços." }
        return Credential.ApiKey(k)
    }
}

/** Respostas do token endpoint (RFC 6749 §5) → resultado classificado. */
object TokenResponses {
    private val terminalGrant = setOf("invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
        "refresh_token_invalidated", "refresh_token_reused")

    data class Tokens(val access: String, val refresh: String, val expiresIn: Long, val scope: String?, val idToken: String)

    fun parse(body: String): JsonObject = runCatching { Json.parseToJsonElement(body) as JsonObject }.getOrElse { JsonObject(emptyMap()) }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun tokens(o: JsonObject): Tokens? = o.s("access_token").takeIf { it.isNotBlank() }?.let {
        Tokens(it, o.s("refresh_token"), o.s("expires_in").toDoubleOrNull()?.toLong() ?: 0L, o.s("scope").ifBlank { null }, o.s("id_token"))
    }

    /** Código do erro OAuth (aceita `error` string ou objeto `{code}`). */
    fun errorCode(o: JsonObject): String = o.s("error").ifBlank { (o["error"] as? JsonObject)?.s("code").orEmpty() }

    fun classify(code: Int, body: String, previous: Credential.OAuth, now: Long): RefreshOutcome {
        val o = parse(body)
        if (code in 200..299) {
            val t = tokens(o) ?: return RefreshOutcome.Transient("resposta sem access_token")
            return RefreshOutcome.Refreshed(previous.copy(
                access = t.access,
                // Rotação: o novo refresh substitui o antigo; se o servidor não mandar, mantém o atual.
                refresh = t.refresh.ifBlank { previous.refresh },
                expiresAt = if (t.expiresIn > 0) now + t.expiresIn * 1000 else 0L,
                scopes = t.scope?.let { scopes(it) } ?: previous.scopes,
                idToken = t.idToken.ifBlank { previous.idToken },
                needsLogin = false,
            ))
        }
        val err = errorCode(o)
        return when {
            err == "invalid_client" -> RefreshOutcome.DiscardClient
            err in terminalGrant -> RefreshOutcome.NeedsLogin
            code == 429 || code >= 500 -> RefreshOutcome.Transient("HTTP $code")
            else -> RefreshOutcome.Transient("HTTP $code ${err.ifBlank { "sem código" }}")
        }
    }

    fun scopes(s: String): Set<String> = s.split(' ', '+').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}

/** Revogação RFC 7009 best effort: erros são ignorados (a credencial local já foi apagada). */
internal fun revokeBestEffort(poster: FormPoster, url: String?, clientId: String, token: String, hint: String) {
    if (url == null || token.isBlank()) return
    try { poster.post(url, mapOf("token" to token, "token_type_hint" to hint, "client_id" to clientId)) } catch (_: IOException) {} catch (_: RuntimeException) {}
}
