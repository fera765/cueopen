package dev.fluwy.app.browser

/**
 * Configuração ÚNICA e consistente de todas as WebViews do usuário (JVM-testável).
 *
 * Desafios anti-robô (Cloudflare, reCAPTCHA, hCaptcha, DataDome, Akamai…) amarram o cookie de liberação ao
 * user agent, ao perfil de cookies e à telemetria do próprio desafio. Se qualquer um muda entre a aba onde o
 * usuário resolveu e a aba que reabre o site, o site pede o captcha de novo (loop). Por isso:
 * - um só UA por processo: o UA REAL do WebView, só sem o marcador "; wv"/"Version/4.0" — versão do Android
 *   e modelo continuam os reais, coerentes com os client hints (Sec-CH-UA-*) que o Chromium envia;
 * - o UA "desktop" deriva da mesma versão real do Chrome (nada de versão fixa desatualizada);
 * - abas de navegação humana nunca têm requisições interceptadas/bloqueadas;
 * - recursos de desafio/anti-robô nunca são bloqueados, nem nas abas do pool das Web APIs.
 * Nada aqui resolve captcha nem falsifica fingerprint.
 */
object BrowserWebConfig {
    @Volatile private var cachedUa: String? = null

    /** UA único do app a partir do UA padrão real do WebView (memorizado na primeira chamada). */
    fun userAgent(defaultUa: String): String = cachedUa ?: sanitizeUa(defaultUa).also { cachedUa = it }

    fun sanitizeUa(defaultUa: String): String = defaultUa
        .replace("; wv)", ")")
        .replace("; wv", "")
        .replace(" Version/4.0", "")
        .replace(Regex(" {2,}"), " ")
        .trim()

    /** Versão real do Chrome do UA ("131.0.6778.39"), ou null. */
    fun chromeVersion(ua: String): String? = Regex("Chrome/([0-9.]+)").find(ua)?.groupValues?.get(1)

    /** UA desktop coerente com o motor real (mesma versão principal do Chrome; formato reduzido do Chrome). */
    fun desktopUa(mobileUa: String): String {
        val major = chromeVersion(mobileUa)?.substringBefore('.') ?: "130"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
    }

    private val CHALLENGE = Regex(
        "^https?://([a-z0-9-]+\\.)*(challenges\\.cloudflare\\.com|hcaptcha\\.com|recaptcha\\.net|arkoselabs\\.com|funcaptcha\\.com|" +
            "geetest\\.com|captcha-delivery\\.com|datadome\\.co|px-cdn\\.net|px-cloud\\.net|perimeterx\\.net|kasada\\.io|" +
            "friendlycaptcha\\.com|captcha\\.[a-z.]+)(/|$|:|\\?)",
        RegexOption.IGNORE_CASE,
    )
    private val CHALLENGE_PATH = Regex(
        "(?i)(/recaptcha/|/cdn-cgi/|/_Incapsula_|/akam/|/_bm/|/\\.well-known/(private-token|trust-token)|captcha|challenge|/px/)",
    )

    /** Recurso de desafio/anti-robô: nunca bloquear, cortar ou adiar. */
    fun isChallengeResource(url: String): Boolean =
        CHALLENGE.containsMatchIn(url) || CHALLENGE_PATH.containsMatchIn(url.substringAfter("://").substringAfter('/', ""))

    /**
     * Pode bloquear esta requisição? Só no pool das Web APIs (nunca em aba humana), nunca o documento
     * principal e nunca recursos de desafio. [wouldBlock] = decisão das políticas de economia (LoadBoost/lite).
     */
    fun mayBlock(humanTab: Boolean, url: String, mainFrame: Boolean, wouldBlock: Boolean): Boolean =
        wouldBlock && !humanTab && !mainFrame && !isChallengeResource(url)

    /** Configurações obrigatórias de toda WebView do usuário (conferidas em teste). */
    data class Required(
        val javaScript: Boolean = true,
        val domStorage: Boolean = true,
        val database: Boolean = true,
        val acceptCookies: Boolean = true,
        val thirdPartyCookies: Boolean = true,
        val requestedWithAllowList: Set<String> = emptySet(),
        val blockNetworkLoads: Boolean = false,
    )
    val REQUIRED = Required()
}
