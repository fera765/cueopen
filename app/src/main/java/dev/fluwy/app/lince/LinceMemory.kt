package dev.fluwy.app.lince

import android.content.Context
import dev.fluwy.app.lince.LinceLadder.Tier

/**
 * Memória por domínio: qual degrau funcionou da última vez (o Lince já começa por ele) e quando o site foi lido pela
 * última vez (ritmo educado entre leituras). Vale 7 dias; depois o domínio volta a tentar o HTTP, que é mais barato.
 */
object LinceMemory {
    private const val PREFS = "lince_domains"
    private const val TTL_MS = 7L * 24 * 3600_000
    private val lastHit = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Formato salvo: "TIER|epochMs" (puro, testável). */
    fun encode(t: Tier, at: Long) = "${t.name}|$at"
    fun decode(raw: String?, now: Long): Tier? {
        val p = raw?.split('|') ?: return null
        val at = p.getOrNull(1)?.toLongOrNull() ?: return null
        if (now - at > TTL_MS) return null
        return runCatching { Tier.valueOf(p[0]) }.getOrNull()
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun remembered(ctx: Context, host: String): Tier? = runCatching { decode(prefs(ctx).getString(host, null), System.currentTimeMillis()) }.getOrNull()

    fun remember(ctx: Context, host: String, t: Tier) {
        if (host.isBlank()) return
        runCatching { prefs(ctx).edit().putString(host, encode(t, System.currentTimeMillis())).apply() }
    }

    /** Espera o tempo que falta para a próxima leitura do mesmo site (por host, entre chamadas). */
    suspend fun pace(host: String, minGapMs: Long) {
        if (host.isBlank()) return
        val now = System.currentTimeMillis()
        val wait = (lastHit[host] ?: 0L) + minGapMs - now
        if (wait > 0) kotlinx.coroutines.delay(wait)
        lastHit[host] = System.currentTimeMillis()
    }
}
