package dev.fluwy.app.browser

/**
 * Detector de desafio humano na página ATUAL da aba (usado pelo Concluir para saber se o usuário já resolveu).
 * Só detecta: nunca resolve nem esconde o desafio. Sinais coletados por [SIGNALS_JS]; a decisão é pura (JVM).
 */
object CaptchaDetect {
    data class Signals(val url: String, val title: String = "", val text: String = "", val markers: List<String> = emptyList())

    private val URL_RULES = listOf(
        Regex("google\\.[a-z.]+/sorry/") to "google: verificação anti-robô",
        Regex("(mercadolivre|mercadolibre)\\.[a-z.]+/.*(captcha|/wall\\b|/wall/|account-verification)") to "mercado livre: captcha/wall",
        Regex("amazon\\.[a-z.]+/.*validatecaptcha") to "amazon: captcha",
        Regex("challenges\\.cloudflare\\.com|/cdn-cgi/challenge-platform") to "cloudflare: verificação",
    )
    private val MARKER_RULES = listOf(
        Regex("recaptcha|g-recaptcha") to "reCAPTCHA",
        Regex("hcaptcha|h-captcha") to "hCaptcha",
        Regex("turnstile|challenges\\.cloudflare\\.com|cf-chl") to "Cloudflare Turnstile",
        Regex("captcha") to "captcha",
    )
    private val TEXT_RULES = listOf(
        Regex("unusual traffic|tráfego incomum") to "google: verificação anti-robô",
        Regex("just a moment|verify you are human|verificando se você é humano|checking your browser|confirme que você é humano") to "cloudflare: verificação",
        Regex("are you a robot|você é um robô|não sou um robô|i'm not a robot|robot check|digite os caracteres|type the characters") to "verificação anti-robô",
    )

    /** URL de desafio (a página É a verificação), independente do conteúdo. */
    fun challengeUrl(url: String): Boolean = url.lowercase().let { u -> URL_RULES.any { it.first.containsMatchIn(u) } || Regex("/captcha(/|\\?|$)|/challenge(/|\\?|$)").containsMatchIn(u) }

    enum class Verdict { OK, WARN, BLOCKED }

    /**
     * Extração primeiro: sinal de bloqueio na página só vale se a URL for de desafio ou se a extração não trouxe
     * resultados válidos. Com dados reais → no máximo aviso (falso positivo do Mercado Livre com "captcha" em scripts).
     */
    fun decide(blockReason: String, url: String, extractedOk: Boolean, results: Int): Verdict = when {
        blockReason.isBlank() -> Verdict.OK
        challengeUrl(url) -> Verdict.BLOCKED
        extractedOk && results > 0 -> Verdict.WARN
        else -> Verdict.BLOCKED
    }

    /** Motivo do desafio ainda presente, ou null (página livre). */
    fun detect(s: Signals): String? {
        val u = s.url.lowercase()
        URL_RULES.firstOrNull { it.first.containsMatchIn(u) }?.let { return it.second }
        val m = s.markers.joinToString(" ").lowercase()
        MARKER_RULES.firstOrNull { it.first.containsMatchIn(m) }?.let { return it.second + " na página" }
        val t = (s.title + " " + s.text.take(3000)).lowercase()
        TEXT_RULES.firstOrNull { it.first.containsMatchIn(t) }?.let { return it.second }
        return null
    }

    /** Lê "url\u0001title\u0001texto\u0001marcadores" (saída de [SIGNALS_JS]). */
    fun parse(raw: String): Signals? {
        val r = raw.trim()
        val txt = if (r.startsWith("\"")) runCatching { kotlinx.serialization.json.Json.decodeFromString<String>(r) }.getOrNull() ?: return null else r
        val p = txt.split('\u0001')
        if (p.size < 4 || !p[0].startsWith("http")) return null
        return Signals(p[0], p[1], p[2], p[3].split('|').filter { it.isNotBlank() })
    }

    /** Coleta sinais visíveis: iframes/elementos de captcha (reCAPTCHA, hCaptcha, Turnstile) presentes e visíveis. */
    const val SIGNALS_JS = "(function(){try{var m=[];var q=document.querySelectorAll('iframe[src*=\"recaptcha\"],iframe[src*=\"hcaptcha\"],iframe[src*=\"challenges.cloudflare.com\"],.g-recaptcha,.h-captcha,.cf-turnstile,[data-sitekey],#captcha-form,form[action*=\"captcha\"]');" +
        "for(var i=0;i<q.length;i++){var e=q[i],r=e.getBoundingClientRect();if(/size=invisible/.test(e.src||'')||(e.getAttribute&&e.getAttribute('data-size')==='invisible'))continue;if(r.width>0&&r.height>0)m.push((e.src||e.className||e.id||e.tagName)+'')}" +
        "var t=(document.body?document.body.innerText:'').slice(0,3000);return [location.href,document.title,t,m.join('|')].join('\\u0001')}catch(e){return ''}})()"
}
