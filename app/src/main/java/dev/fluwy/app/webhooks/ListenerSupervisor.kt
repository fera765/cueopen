package dev.fluwy.app.webhooks

/**
 * Supervisão de um escutador de longa duração (JVM-testável, relógio injetado):
 * - backoff exponencial com teto após falhas seguidas (sem laço quente de erro, sem desistir nunca);
 * - batimento: o watchdog sabe se o laço travou (sem batida há mais de [staleMs]) e manda reiniciar;
 * - contagem de reinícios para diagnóstico.
 */
class ListenerSupervisor(
    private val baseMs: Long = 3_000,
    private val maxMs: Long = 60_000,
    private val staleMs: Long = 90_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile var failures = 0; private set
    @Volatile var restarts = 0; private set
    @Volatile var lastBeat = clock(); private set
    @Volatile var generation = 0; private set

    /** Laço vivo (chamar a cada volta, com ou sem sucesso). */
    fun beat() { lastBeat = clock() }

    fun success() { failures = 0; beat() }

    /** Falha numa volta: devolve quanto esperar antes da próxima. */
    fun failure(): Long { failures++; beat(); return delayFor(failures) }

    fun delayFor(n: Int): Long = if (n <= 0) baseMs else (baseMs shl (n - 1).coerceIn(0, 16)).coerceAtMost(maxMs)

    /** Próxima espera do laço: base se a última volta deu certo, backoff se falhou. */
    fun nextDelay(): Long = delayFor(failures)

    fun stale(): Boolean = clock() - lastBeat > staleMs

    /** Watchdog: laço travado → nova geração (a antiga encerra ao ver que não é mais a atual). */
    fun restartIfStale(): Boolean {
        if (!stale()) return false
        restarts++; generation++; failures = 0; beat()
        return true
    }

    fun newGeneration(): Int { generation++; beat(); return generation }
}

/** Ids já entregues que sobrevivem à morte do processo (catch-up sem disparar duas vezes). */
class PersistentIdSet(private val file: java.io.File, private val capacity: Int = 2000) {
    private val ids: LinkedHashSet<String> = LinkedHashSet(runCatching { file.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList()).takeLast(capacity))
    private var dirty = 0

    @Synchronized fun firstTime(id: String?): Boolean {
        if (id.isNullOrBlank()) return true
        if (!ids.add(id)) return false
        while (ids.size > capacity) ids.iterator().let { it.next(); it.remove() }
        if (++dirty >= 1) flush()
        return true
    }

    @Synchronized fun flush() {
        dirty = 0
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = java.io.File(file.path + ".tmp"); tmp.writeText(ids.joinToString("\n")); tmp.renameTo(file) || run { file.writeText(ids.joinToString("\n")); true }
        }
    }

    @Synchronized fun size() = ids.size
}
