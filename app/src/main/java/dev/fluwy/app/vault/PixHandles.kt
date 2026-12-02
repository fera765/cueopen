package dev.fluwy.app.vault

import java.util.concurrent.ConcurrentHashMap

/**
 * Handles opacos de cobranças Pix (ex.: `pix:k3f9a01bz2`). A IA só conhece o handle, o valor e o apelido da chave;
 * a chave e o código "copia e cola" são remontados do Cofre dentro do app no momento do envio ([PixAttach]).
 * Os handles valem por [TTL_MS] e só na sessão que os criou; ficam só em memória.
 */
object PixHandles {
    const val TTL_MS = 30 * 60_000L
    val HANDLE = Regex("pix:[a-z0-9]{10}")

    data class Entry(val handle: String, val sessionId: String, val keyId: String, val keyLabel: String, val cents: Long,
                     val description: String, val txid: String, val created: Long)

    @Volatile var clock: () -> Long = System::currentTimeMillis
    private val map = ConcurrentHashMap<String, Entry>()
    private val rnd = java.security.SecureRandom()

    fun create(sessionId: String, keyId: String, keyLabel: String, cents: Long, description: String, txid: String): Entry {
        purgeExpired()
        val abc = "abcdefghijklmnopqrstuvwxyz0123456789"
        var h: String
        do { h = "pix:" + (1..10).map { abc[rnd.nextInt(abc.length)] }.joinToString("") } while (map.containsKey(h))
        return Entry(h, sessionId, keyId, keyLabel, cents, description, txid, clock()).also { map[h] = it }
    }

    /** Busca o handle da [sessionId]; expirado é removido. Mensagens de erro nunca citam dados do Cofre. */
    fun get(sessionId: String, handle: String): Result<Entry> {
        val e = map[handle.trim()] ?: return Result.failure(IllegalArgumentException("Handle Pix '$handle' desconhecido. Gere outro com pix_qr."))
        if (clock() - e.created > TTL_MS) { map.remove(e.handle); return Result.failure(IllegalStateException("Handle Pix ${e.handle} expirou (30 min). Gere outro com pix_qr.")) }
        if (e.sessionId != sessionId) return Result.failure(IllegalArgumentException("Handle Pix '$handle' desconhecido. Gere outro com pix_qr."))
        return Result.success(e)
    }

    fun purgeExpired() { val now = clock(); map.values.removeIf { now - it.created > TTL_MS } }
    internal fun clearAll() = map.clear()
}
