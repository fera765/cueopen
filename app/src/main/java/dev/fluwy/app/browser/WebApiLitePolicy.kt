package dev.fluwy.app.browser

import java.util.concurrent.ConcurrentHashMap

/**
 * Modo "lite" das Web APIs (WebView do API Hub, nunca o WhatsApp): imagens, mídia, fontes e rastreadores respondem
 * vazio via shouldInterceptRequest; CSS é opcional. O documento principal, scripts e XHR/fetch nunca são bloqueados.
 * APIs que desenham/leem pixels (canvas, toDataURL, screenshot) ficam fora do lite automaticamente.
 */
object WebApiLitePolicy {
    data class Settings(val images: Boolean = true, val media: Boolean = true, val fonts: Boolean = true, val css: Boolean = false, val trackers: Boolean = true)

    private val IMG = Regex("\\.(png|jpe?g|gif|webp|avif|bmp|ico|svg)(\\?|#|$)", RegexOption.IGNORE_CASE)
    private val MEDIA = Regex("\\.(mp4|webm|m4s|m3u8|mp3|ogg|wav|aac|m4a)(\\?|#|$)", RegexOption.IGNORE_CASE)
    private val FONT = Regex("\\.(woff2?|ttf|otf|eot)(\\?|#|$)", RegexOption.IGNORE_CASE)
    private val CSS = Regex("\\.css(\\?|#|$)", RegexOption.IGNORE_CASE)
    private val TRACKER = Regex("^https?://([a-z0-9-]+\\.)*(google-analytics\\.com|googletagmanager\\.com|doubleclick\\.net|googlesyndication\\.com|" +
        "facebook\\.net|connect\\.facebook\\.com|hotjar\\.com|clarity\\.ms|segment\\.(io|com)|mixpanel\\.com|amplitude\\.com|newrelic\\.com|nr-data\\.net|" +
        "scorecardresearch\\.com|criteo\\.(com|net)|taboola\\.com|outbrain\\.com|adnxs\\.com|branch\\.io|sentry\\.io|fullstory\\.com)(/|$|:)", RegexOption.IGNORE_CASE)
    private val PIXELS = Regex("(?i)\\b(canvas|toDataURL|toBlob|getImageData|naturalWidth|screenshot|drawImage)\\b")

    /** Lite vale para a API? Não para quem usa pixels. */
    fun eligible(code: String, urlTemplate: String): Boolean = !urlTemplate.contains("web.whatsapp.com") && !PIXELS.containsMatchIn(code)

    fun shouldBlock(url: String, accept: String?, mainFrame: Boolean, s: Settings): Boolean {
        if (mainFrame || url.startsWith("data:") || url.startsWith("blob:")) return false
        val a = accept.orEmpty().lowercase()
        if (a.contains("json") || a.contains("javascript")) return s.trackers && TRACKER.containsMatchIn(url)
        if (s.trackers && TRACKER.containsMatchIn(url)) return true
        if (s.images && (a.startsWith("image/") || IMG.containsMatchIn(url))) return true
        if (s.media && (a.startsWith("video/") || a.startsWith("audio/") || MEDIA.containsMatchIn(url))) return true
        if (s.fonts && (a.startsWith("font/") || FONT.containsMatchIn(url))) return true
        if (s.css && (a.startsWith("text/css") || CSS.containsMatchIn(url))) return true
        return false
    }

    /** Configuração ativa por WebView física (chave do host) durante a chamada. */
    private val active = ConcurrentHashMap<String, Settings>()
    fun activate(hostKey: String, s: Settings?) { if (s == null) active.remove(hostKey) else active[hostKey] = s }
    fun activeFor(hostKey: String): Settings? = active[hostKey]

    /**
     * Page Lifecycle: ao ficar oculta a aba recebe `freeze` (listeners do site param trabalho/salvam estado) e a mídia
     * pausa; ao voltar, `resume`. O WebView não expõe o congelamento real do Chromium; isto é o que dá para fazer por página.
     */
    const val FREEZE_JS = "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){try{m.pause()}catch(e){}});document.dispatchEvent(new Event('freeze'));window.__fluwyFrozen=1}catch(e){}return 1})()"
    const val RESUME_JS = "(function(){try{if(window.__fluwyFrozen){window.__fluwyFrozen=0;document.dispatchEvent(new Event('resume'))}}catch(e){}return 1})()"
}
