package dev.fluwy.app.llm.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Valida o ID token (RS256 contra o JWKS publicado, iss, aud, exp, nonce). [jwks] devolve o JSON do JWKS. */
class IdTokenVerifier(private val jwks: () -> String) {
    private fun b64(s: String) = Base64.getUrlDecoder().decode(s)
    private fun obj(bytes: ByteArray) = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun verify(idToken: String, issuer: String, audience: String, nonce: String, now: Long) {
        val parts = idToken.split('.')
        if (parts.size != 3) throw OAuthError("id_token_missing")
        val header = runCatching { obj(b64(parts[0])) }.getOrElse { throw OAuthError("id_token_malformed") }
        if (header.s("alg") != "RS256") throw OAuthError("id_token_alg")
        val keys = runCatching { (Json.parseToJsonElement(jwks()) as JsonObject)["keys"] as JsonArray }.getOrElse { throw OAuthError("jwks_unavailable") }
        val jwk = keys.mapNotNull { it as? JsonObject }.firstOrNull { it.s("kid") == header.s("kid") && it.s("kty") == "RSA" } ?: throw OAuthError("id_token_kid")
        val pub = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(1, b64(jwk.s("n"))), BigInteger(1, b64(jwk.s("e")))))
        val ok = Signature.getInstance("SHA256withRSA").run {
            initVerify(pub); update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII)); verify(b64(parts[2]))
        }
        if (!ok) throw OAuthError("id_token_signature")
        checkClaims(obj(b64(parts[1])), issuer, audience, nonce, now)
    }

    companion object {
        fun checkClaims(c: JsonObject, issuer: String, audience: String, nonce: String, now: Long) {
            fun s(k: String) = (c[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (s("iss").trimEnd('/') != issuer.trimEnd('/')) throw OAuthError("id_token_iss")
            val aud = when (val a = c["aud"]) { is JsonArray -> a.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }; is JsonPrimitive -> listOf(a.content); else -> emptyList() }
            if (audience !in aud) throw OAuthError("id_token_aud")
            val exp = s("exp").toDoubleOrNull()?.toLong() ?: 0L
            if (exp * 1000 + 60_000 < now) throw OAuthError("id_token_expired")
            if (s("nonce") != nonce) throw OAuthError("id_token_nonce")
            if (s("sub").isBlank()) throw OAuthError("id_token_sub")
        }
    }
}
