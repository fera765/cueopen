package dev.fluwy.app.webhooks

/**
 * Rate limit por webhook (janela deslizante de 1 min) e anti-tempestade por gatilho de chat:
 * - debounce/coalescência: eventos dentro da janela viram UMA mensagem para a sessão;
 * - limite por webhook persistido em arquivo (opcional), para não zerar ao reiniciar o processo;
 * - teto por hora: acima dele os eventos ficam acumulados (não se perdem) até a janela abrir. Puro (JVM).
 */
class WebhookRateLimiter(private val windowMs: Long = 60_000, private val file: java.io.File? = null) {
    private val hits = HashMap<String, ArrayDeque<Long>>()
    private var loaded = false

    /** Persistência (sobrevive a reinício): "chave\tt1,t2,..." por linha, gravação atômica. */
    private fun load(now: Long) {
        if (loaded) return
        loaded = true
        val f = file ?: return
        runCatching {
            f.readLines().forEach { l ->
                val k = l.substringBefore('\t'); val ts = l.substringAfter('\t', "").split(',').mapNotNull { it.toLongOrNull() }.filter { now - it in 0 until windowMs }
                if (k.isNotBlank() && ts.isNotEmpty()) hits[k] = ArrayDeque(ts.sorted())
            }
        }
    }

    private fun save(now: Long) {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val body = hits.entries.mapNotNull { (k, q) -> q.filter { now - it < windowMs }.takeIf { it.isNotEmpty() }?.let { k + "\t" + it.joinToString(",") } }.joinToString("\n")
            val tmp = java.io.File(f.parentFile, f.name + ".tmp"); tmp.writeText(body)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    @Synchronized fun allow(key: String, perWindow: Int, now: Long): Boolean {
        load(now)
        val q = hits.getOrPut(key) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() >= windowMs) q.removeFirst()
        if (q.size >= perWindow.coerceAtLeast(1)) return false
        q.addLast(now); save(now); return true
    }
}

object StormGuard {
    sealed class Decision {
        /** Entregar agora (com tudo o que estava acumulado). */
        object FireNow : Decision()
        /** Acumular e tentar de novo em [atMs]. */
        data class Defer(val atMs: Long) : Decision()
    }

    /** [firedAt] = horários de entregas anteriores (mais recentes primeiro ou não; tanto faz). */
    fun decide(t: ChatWebhookTrigger, now: Long): Decision {
        val last = t.firedAt.maxOrNull()
        val debounce = t.debounceSeconds.coerceIn(0, 3_600) * 1000L
        if (last != null && now - last < debounce) return Decision.Defer(last + debounce)
        val hour = t.firedAt.filter { now - it < 3_600_000 }.sorted()
        val max = t.maxPerHour.coerceIn(1, 120)
        if (hour.size >= max) return Decision.Defer(hour[hour.size - max] + 3_600_000)
        return Decision.FireNow
    }

    fun record(t: ChatWebhookTrigger, now: Long) = t.copy(firedAt = (t.firedAt.filter { now - it < 3_600_000 } + now).takeLast(200), fired = t.fired + 1)
}
