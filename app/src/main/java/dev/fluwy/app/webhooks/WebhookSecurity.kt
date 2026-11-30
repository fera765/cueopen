package dev.fluwy.app.webhooks

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Token secreto, comparação em tempo constante e assinatura HMAC-SHA256 opcional do corpo. Puro (JVM). */
object WebhookSecurity {
    private val rnd = SecureRandom()

    fun newToken(): String {
        val b = ByteArray(24); rnd.nextBytes(b)
        return "wh_" + b.joinToString("") { "%02x".format(it) }
    }

    /** Comparação em tempo constante (não vaza o tamanho do prefixo correto por tempo de resposta). */
    fun tokenEquals(expected: String, given: String): Boolean {
        if (expected.isEmpty()) return false
        return MessageDigest.isEqual(sha256(expected), sha256(given))
    }

    fun hmacHex(secret: String, body: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256"); mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        return mac.doFinal(body).joinToString("") { "%02x".format(it) }
    }

    /** Aceita "sha256=<hex>" ou só "<hex>" (padrão GitHub/Stripe-like). Secret vazio = assinatura não exigida. */
    fun signatureOk(secret: String, body: ByteArray, header: String?): Boolean {
        if (secret.isEmpty()) return true
        val given = header.orEmpty().trim().removePrefix("sha256=").lowercase()
        if (given.isEmpty()) return false
        return MessageDigest.isEqual(hmacHex(secret, body).toByteArray(), given.toByteArray())
    }

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    /** Remove tokens de webhook de um texto antes de log/modelo. */
    fun redact(text: String): String = text.replace(Regex("wh_[0-9a-f]{8,}"), "wh_***").replace(Regex("wa_[0-9a-f]{8,}"), "wa_***")
}
