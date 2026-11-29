package dev.fluwy.app.browser

/**
 * Admissão de memória para sites pesados (regras puras, testadas na JVM).
 *
 * Todos os WebViews do app dividem um renderer: dois sites pesados ao mesmo tempo (ex.: Google Maps na aba do
 * agente e outro no Web API) somados ao WhatsApp Web fazem o Android matar o renderer por falta de memória a cada
 * poucos minutos. Por isso:
 * - só UM site pesado vivo por vez no app inteiro ([HeavyLease]); quem chega depois espera a vez (com prazo);
 * - antes de abrir um site pesado, a memória do aparelho é medida ([decide]); sem folga, a abertura é negada com
 *   "memória insuficiente — tente de novo em X s" em vez de derrubar tudo.
 */
object MemoryAdmissionPolicy {
    /** Domínios/caminhos conhecidamente pesados (WebGL, mapas, vídeo, editores). */
    private val HEAVY = listOf(
        Regex("^https?://(www\\.)?google\\.[a-z.]+/maps", RegexOption.IGNORE_CASE),
        Regex("^https?://maps\\.google\\.[a-z.]+", RegexOption.IGNORE_CASE),
        Regex("^https?://(www\\.)?google\\.[a-z.]+/(travel|earth)", RegexOption.IGNORE_CASE),
        Regex("^https?://earth\\.google\\.com", RegexOption.IGNORE_CASE),
        Regex("^https?://([a-z0-9-]+\\.)?(youtube\\.com|youtu\\.be|figma\\.com|canva\\.com|miro\\.com|tiktok\\.com|netflix\\.com|twitch\\.tv)", RegexOption.IGNORE_CASE),
        Regex("^https?://docs\\.google\\.com/(spreadsheets|presentation)", RegexOption.IGNORE_CASE),
        Regex("^https?://(www\\.)?(waze\\.com/live-map|openstreetmap\\.org)", RegexOption.IGNORE_CASE),
    )

    fun isHeavy(url: String?): Boolean = !url.isNullOrBlank() && HEAVY.any { it.containsMatchIn(url.trim()) }

    /** Retrato da memória do aparelho e do histórico recente do renderer. */
    data class MemorySample(
        val availMb: Long,
        val totalMb: Long,
        /** ActivityManager.MemoryInfo.lowMemory: o sistema já se considera sem memória. */
        val lowMemory: Boolean,
        /** Último nível de onTrimMemory e há quanto tempo chegou (Long.MAX_VALUE = nunca). */
        val lastTrimLevel: Int = 0,
        val lastTrimAgoMs: Long = Long.MAX_VALUE,
        /** Quedas do renderer (eventos, não abas) nos últimos 10 min. */
        val recentDeaths: Int = 0,
    )

    sealed class Decision {
        object Admit : Decision()
        data class Deny(val retryInSec: Int, val reason: String) : Decision()
    }

    /** Folga mínima para abrir um site pesado: 400 MB ou 12% da RAM, o que for maior. */
    fun minFreeMb(totalMb: Long): Long = maxOf(400L, totalMb * 12 / 100)

    // Níveis de ComponentCallbacks2 (constantes copiadas para a regra ficar testável sem Android).
    const val TRIM_RUNNING_CRITICAL = 15
    const val TRIM_COMPLETE = 80

    fun decide(s: MemorySample, heavy: Boolean): Decision {
        if (!heavy) return Decision.Admit
        val recentCriticalTrim = s.lastTrimAgoMs < 30_000 && (s.lastTrimLevel == TRIM_RUNNING_CRITICAL || s.lastTrimLevel >= TRIM_COMPLETE)
        return when {
            s.recentDeaths >= 3 -> Decision.Deny(90, "o motor do browser caiu ${s.recentDeaths} vezes nos últimos 10 min por falta de memória")
            s.lowMemory -> Decision.Deny(45, "o Android informou memória baixa (${s.availMb} MB livres)")
            s.totalMb > 0 && s.availMb < minFreeMb(s.totalMb) -> Decision.Deny(30, "só ${s.availMb} MB livres; páginas pesadas precisam de ${minFreeMb(s.totalMb)} MB")
            recentCriticalTrim -> Decision.Deny(30, "o Android acabou de pedir memória de volta (nível ${s.lastTrimLevel})")
            else -> Decision.Admit
        }
    }

    fun denyMessage(d: Decision.Deny): String =
        "ERROR: memória insuficiente — tente de novo em ${d.retryInSec} s (${d.reason}). Para não derrubar o browser e o WhatsApp, " +
            "este site pesado não foi aberto agora. Alternativa: uma fonte mais leve (versão mobile/texto, API) ou tente depois."

    /**
     * Vez de usar um site pesado: um dono (id do browser) por vez. O dono que ficou parado por [staleMs] sem chamada em
     * andamento perde a vez para quem está esperando (a aba pesada dele é estacionada).
     */
    class HeavyLease(private val staleMs: Long = 120_000) {
        data class Holder(val owner: String, val since: Long, val lastUsed: Long)
        var holder: Holder? = null
            private set

        sealed class Result {
            object Granted : Result()
            /** Concedido tomando a vez de [evicted], que deve ter a aba pesada estacionada. */
            data class GrantedEvicting(val evicted: String) : Result()
            data class Busy(val owner: String) : Result()
        }

        @Synchronized
        fun tryAcquire(owner: String, now: Long, holderBusy: Boolean): Result {
            val h = holder
            return when {
                h == null || h.owner == owner -> { holder = Holder(owner, h?.since?.takeIf { h.owner == owner } ?: now, now); Result.Granted }
                !holderBusy && now - h.lastUsed >= staleMs -> { holder = Holder(owner, now, now); Result.GrantedEvicting(h.owner) }
                else -> Result.Busy(h.owner)
            }
        }

        @Synchronized fun touch(owner: String, now: Long) { holder?.takeIf { it.owner == owner }?.let { holder = it.copy(lastUsed = now) } }
        @Synchronized fun release(owner: String) { if (holder?.owner == owner) holder = null }
    }
}
