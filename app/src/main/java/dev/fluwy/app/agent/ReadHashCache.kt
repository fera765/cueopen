package dev.fluwy.app.agent

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Cache de leituras por HASH do conteúdo: reler o mesmo trecho com o mesmo conteúdo (mesmo que o arquivo tenha sido
 * regravado igual, mudando a data) devolve "inalterado desde a leitura #N" em vez do texto de novo. Por sessão/tarefa.
 */
class ReadHashCache(private val maxEntries: Int = 2_000) {
    private data class Seen(val hash: String, val readNo: Int, val task: String)
    private val seen = ConcurrentHashMap<String, Seen>()
    private val counters = ConcurrentHashMap<String, Int>()

    /** null = conteúdo novo (registrado); texto = aviso curto de inalterado. */
    fun check(sessionId: String, task: String, path: String, offset: Int, limit: Int, content: String): String? {
        val key = "$sessionId|$path|$offset|$limit"
        val h = sha(content)
        val prev = seen[key]
        if (prev != null && prev.hash == h && prev.task == task) return unchanged(path, prev.readNo, offset, limit)
        val n = counters.merge(sessionId, 1, Int::plus) ?: 1
        seen[key] = Seen(h, n, task)
        if (seen.size > maxEntries) seen.keys.take(maxEntries / 4).forEach { seen.remove(it) }
        return null
    }

    fun forget(sessionId: String) { seen.keys.filter { it.startsWith("$sessionId|") }.forEach { seen.remove(it) }; counters.remove(sessionId) }

    companion object {
        fun sha(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        fun unchanged(path: String, readNo: Int, offset: Int, limit: Int) = dev.fluwy.app.prompts.Prompts.render("economy.read_unchanged",
            mapOf("n" to readNo, "path" to path, "from" to offset, "to" to offset + limit - 1))
    }
}
