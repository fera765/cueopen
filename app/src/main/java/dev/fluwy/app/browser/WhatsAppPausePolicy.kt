package dev.fluwy.app.browser

/**
 * Pausa e reidratação do WhatsApp Web do webhook (regras puras, testadas na JVM).
 *
 * Manter o WhatsApp vivo à força enquanto o renderer cai a cada 2–4 min só faz tudo cair junto (e chegar a
 * GIVE_UP). Com quedas repetidas, o WhatsApp é ESTACIONADO por um recuo crescente (2 → 4 → 8 → 10 min) e volta
 * quando o prazo passou E a memória normalizou. Ao voltar, as mensagens não lidas do período são recuperadas
 * (catch-up) e passam pelo [WaEventDedupe], então nada se perde nem é entregue duas vezes.
 */
class WhatsAppPausePolicy(
    private val deathWindowMs: Long = 15 * 60_000L,
    private val deathsToPause: Int = 3,
    private val baseBackoffMs: Long = 2 * 60_000L,
    private val maxBackoffMs: Long = 10 * 60_000L,
    /** Sem quedas por este tempo depois de voltar: o recuo volta ao início. */
    private val calmResetMs: Long = 30 * 60_000L,
) {
    private val deaths = ArrayDeque<Long>()
    private var pauses = 0
    private var lastResume = 0L
    var pausedUntil: Long = 0L
        private set
    var paused: Boolean = false
        private set

    /** Registra uma queda do renderer (evento). Devolve true se o WhatsApp deve ser estacionado agora. */
    @Synchronized
    fun onRendererDeath(now: Long): Boolean {
        deaths.addLast(now)
        while (deaths.isNotEmpty() && now - deaths.first() > deathWindowMs) deaths.removeFirst()
        if (paused || deaths.size < deathsToPause) return false
        if (lastResume > 0 && now - lastResume > calmResetMs) pauses = 0
        val backoff = minOf(maxBackoffMs, baseBackoffMs shl pauses.coerceAtMost(4))
        pauses++
        paused = true
        pausedUntil = now + backoff
        deaths.clear()
        return true
    }

    /** Pode reidratar? Só depois do prazo e com memória boa; senão adia mais 1 min (sem passar do teto). */
    @Synchronized
    fun shouldResume(now: Long, memoryOk: Boolean): Boolean {
        if (!paused) return false
        if (now < pausedUntil) return false
        if (!memoryOk) { pausedUntil = now + 60_000L; return false }
        paused = false
        lastResume = now
        return true
    }

    @Synchronized fun secondsLeft(now: Long): Int = if (!paused) 0 else ((pausedUntil - now).coerceAtLeast(0) / 1000).toInt()
}

/** Ids de mensagens já entregues (ao vivo ou pelo catch-up), para não disparar fluxos duas vezes. */
class WaEventDedupe(private val capacity: Int = 2000) {
    private val seen = LinkedHashSet<String>()

    /** true se o id é novo (e passa a ser lembrado). Sem id: sempre novo. */
    @Synchronized
    fun firstTime(id: String?): Boolean {
        if (id.isNullOrBlank()) return true
        if (!seen.add(id)) return false
        if (seen.size > capacity) seen.iterator().let { it.next(); it.remove() }
        return true
    }
}
