package dev.fluwy.app.lince

/**
 * Escada do Lince (decisões puras, JVM-testáveis). Cada URL sobe de degrau só quando o anterior não serve:
 *  1. HTTP     — rápido e barato, sem navegador;
 *  2. RENDER   — navegador real e invisível (mesmo Chromium, UA e cookies do browser do app), com ritmo humano;
 *  3. HUMANO   — desafio visível (captcha): card no chat; o usuário resolve uma vez e a liberação fica no perfil.
 * Nada aqui falsifica impressão digital nem resolve captcha sozinho: o Lince é um navegador legítimo.
 */
object LinceLadder {
    enum class Tier { HTTP, RENDER, HUMAN }

    /** Resultado do degrau HTTP, só com o que a decisão precisa. */
    data class HttpOutcome(val code: Int, val contentType: String, val html: String, val textChars: Int)

    private val SPA_SHELL = Regex(
        "<div[^>]+id=[\"'](root|app|__next|__nuxt|svelte)[\"'][^>]*>\\s*</div>|You need to enable JavaScript|Please enable JavaScript|habilite o JavaScript",
        RegexOption.IGNORE_CASE,
    )
    private val CHALLENGE_HTML = Regex(
        "cf-chl|challenge-platform|/cdn-cgi/challenge|_Incapsula_|captcha-delivery|px-captcha|g-recaptcha|h-captcha|cf-turnstile|" +
            "just a moment|checking your browser|verify you are human|unusual traffic|are you a robot|access denied",
        RegexOption.IGNORE_CASE,
    )

    /** Por que o HTTP não serve (e é preciso subir para o navegador), ou null se serve. */
    fun httpInsufficient(o: HttpOutcome): String? = when {
        o.code == 403 || o.code == 429 || o.code == 503 || o.code == 401 -> "HTTP ${o.code} (bloqueio ou anti-robô)"
        o.code == 0 -> "sem resposta"
        o.code >= 400 -> null // 404/410/500: erro real do site, o navegador não muda isso
        o.contentType.isNotBlank() && !o.contentType.contains("html") -> null
        CHALLENGE_HTML.containsMatchIn(o.html.take(60_000)) && o.textChars < 1500 -> "página de verificação anti-robô"
        SPA_SHELL.containsMatchIn(o.html.take(200_000)) && o.textChars < 600 -> "página montada por JavaScript"
        o.textChars < 250 -> "pouco texto (${o.textChars} caracteres)"
        else -> null
    }

    /** Degrau inicial: o que funcionou da última vez neste domínio (memória), ou HTTP. Pedido explícito vence. */
    fun start(mode: String, remembered: Tier?): Tier = when (mode.lowercase()) {
        "http" -> Tier.HTTP
        "render", "browser", "navegador" -> Tier.RENDER
        else -> remembered?.takeIf { it != Tier.HUMAN } ?: Tier.HTTP
    }

    /** Desafio que costuma se resolver sozinho num navegador real (espera, sem clique): vale aguardar. */
    fun autoPassing(reason: String): Boolean = reason.contains("cloudflare", true) || reason.contains("just a moment", true) ||
        reason.contains("checking your browser", true) || reason.contains("verificando", true)

    /** Espaço mínimo entre duas leituras do mesmo site (ms). Crawl é mais educado que uma leitura avulsa. */
    fun pacingMs(crawl: Boolean, lastTier: Tier): Long = when {
        crawl && lastTier == Tier.RENDER -> 3_000
        crawl -> 1_500
        lastTier == Tier.RENDER -> 1_200
        else -> 400
    }

    /** Variação humana para pausas (±35%), determinística a partir da semente. */
    fun jitter(baseMs: Long, seed: Int): Long {
        val f = 0.65 + ((seed.toLong() and 0x7fffffff) % 70) / 100.0
        return (baseMs * f).toLong()
    }
}
