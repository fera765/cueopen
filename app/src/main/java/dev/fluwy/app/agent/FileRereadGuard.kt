package dev.fluwy.app.agent

import java.util.concurrent.ConcurrentHashMap

/**
 * Releitura em ciclo (ex.: ler o mesmo .md inteiro 3× intercalado com buscas sem resultado): conta leituras do mesmo
 * trecho de um arquivo NÃO alterado. 3ª vez → aviso; 4ª em diante → recusa com orientação (o conteúdo já está no contexto
 * ou nas notas). Editar o arquivo zera a contagem.
 */
class FileRereadGuard(private val windowMs: Long = 15 * 60_000L) {
    private data class Entry(val stamp: String, val count: Int, val at: Long)
    private val reads = ConcurrentHashMap<String, Entry>()

    enum class Verdict { OK, WARN, BLOCK }

    fun check(sessionId: String, path: String, offset: Int, length: Long, modified: Long, now: Long = System.currentTimeMillis()): Verdict {
        val key = "$sessionId|$path|$offset"
        val stamp = "$length:$modified"
        val prev = reads[key]
        val count = if (prev == null || prev.stamp != stamp || now - prev.at > windowMs) 1 else prev.count + 1
        reads[key] = Entry(stamp, count, now)
        if (reads.size > 2_000) reads.keys.take(500).forEach { reads.remove(it) }
        return when { count >= 4 -> Verdict.BLOCK; count == 3 -> Verdict.WARN; else -> Verdict.OK }
    }

    fun forget(sessionId: String) { reads.keys.filter { it.startsWith("$sessionId|") }.forEach { reads.remove(it) } }
}
