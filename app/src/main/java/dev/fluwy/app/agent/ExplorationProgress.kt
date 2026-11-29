package dev.fluwy.app.agent

/**
 * Extensão do detector de loops para exploração web (puro, testável na JVM): acusa
 *  - REVISIT: o mesmo domínio visitado [revisitLimit] vezes seguidas sem nenhum achado novo nele;
 *  - SITE_PING_PONG: alternância A,B,A,B,A,B entre dois domínios sem achado novo no trecho.
 * Escalonamento: 1º disparo = aviso, 2º = aviso forte, 3º = parar e pedir direção ao usuário.
 * Achado novo reduz o nível em 1 (progresso real alivia, mas não apaga a insistência).
 */
class ExplorationProgress(private val revisitLimit: Int = 4, private val pingPongCalls: Int = 6) {
    enum class Kind { REVISIT, SITE_PING_PONG }
    enum class Level { NONE, NUDGE, STRONG, STOP }
    data class Verdict(val level: Level, val kind: Kind? = null, val domain: String? = null, val other: String? = null)

    private data class Step(val domain: String, val newInfo: Boolean)
    private val steps = ArrayDeque<Step>()
    private val stale = HashMap<String, Int>()
    private var level = 0

    fun record(domain: String?, newInfo: Boolean): Verdict {
        if (domain == null) return Verdict(Level.NONE)
        steps.addLast(Step(domain, newInfo)); while (steps.size > 16) steps.removeFirst()
        if (newInfo) { stale.remove(domain); level = (level - 1).coerceAtLeast(0); return Verdict(Level.NONE) }
        val n = (stale[domain] ?: 0) + 1; stale[domain] = n
        val trip: Verdict? = when {
            pingPong() -> { val t = steps.takeLast(pingPongCalls); Verdict(Level.NONE, Kind.SITE_PING_PONG, t[t.size - 1].domain, t[t.size - 2].domain) }
            n >= revisitLimit -> Verdict(Level.NONE, Kind.REVISIT, domain)
            else -> null
        }
        trip ?: return Verdict(Level.NONE)
        // zera o padrão: só dispara de novo se a insistência continuar
        stale.clear(); steps.clear()
        level++
        return trip.copy(level = when (level) { 1 -> Level.NUDGE; 2 -> Level.STRONG; else -> Level.STOP })
    }

    private fun pingPong(): Boolean {
        if (steps.size < pingPongCalls) return false
        val t = steps.takeLast(pingPongCalls)
        if (t.any { it.newInfo }) return false
        val a = t[0].domain; val b = t[1].domain
        return a != b && t.withIndex().all { (i, s) -> s.domain == if (i % 2 == 0) a else b }
    }

    fun reset() { steps.clear(); stale.clear(); level = 0 }
}
