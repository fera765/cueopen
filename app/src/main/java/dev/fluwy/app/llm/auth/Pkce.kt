package dev.fluwy.app.llm.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** PKCE (RFC 7636, S256) e valores aleatórios de uso único (state, nonce). */
object Pkce {
    private val rnd = SecureRandom()
    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun random(bytes: Int = 32): String = b64(ByteArray(bytes).also { rnd.nextBytes(it) })

    /** 64 caracteres base64url (dentro de 43..128). */
    fun verifier(): String = random(48)

    fun challenge(verifier: String): String = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    data class Attempt(val verifier: String, val challenge: String, val state: String, val nonce: String)

    fun attempt(): Attempt = verifier().let { Attempt(it, challenge(it), random(24), random(24)) }
}
