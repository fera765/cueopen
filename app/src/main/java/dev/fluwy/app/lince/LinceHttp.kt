package dev.fluwy.app.lince

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.proxy.ProxyScope
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Degrau 1 do Lince: leitura HTTP direta. Usa o MESMO user agent do browser do app (o UA real do WebView do aparelho,
 * sem o marcador "wv") e o proxy do browser, para que HTTP e navegador apareçam para o site como o mesmo cliente.
 * Não envia cookies: sessões logadas ficam só no navegador (degrau 2).
 */
object LinceHttp {
    private const val MAX_BYTES = 4L * 1024 * 1024
    private val base = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).followRedirects(true).build()

    @Volatile private var ua: String? = null

    fun userAgent(): String = ua ?: runCatching {
        dev.fluwy.app.browser.BrowserWebConfig.userAgent(android.webkit.WebSettings.getDefaultUserAgent(FluwyApp.instance.applicationContext))
    }.getOrNull()?.also { ua = it } ?: "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private fun http(): OkHttpClient = runCatching { FluwyApp.instance.proxyHttpClient(ProxyScope.BROWSER, base) }.getOrDefault(base)

    data class Response(val code: Int, val finalUrl: String, val contentType: String, val body: String)

    /** GET simples; code 0 = falha de rede. Corpo limitado a 4 MB. */
    fun get(url: String, accept: String = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"): Response = runCatching {
        val req = Request.Builder().url(url)
            .header("User-Agent", userAgent())
            .header("Accept", accept)
            .header("Accept-Language", "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()
        http().newCall(req).execute().use { r ->
            val type = r.header("Content-Type").orEmpty().lowercase()
            val textual = type.isBlank() || listOf("html", "text", "json", "xml").any { type.contains(it) }
            val body = if (!textual) "" else r.body?.source()?.let { src -> src.request(MAX_BYTES); src.buffer.readUtf8(minOf(src.buffer.size, MAX_BYTES)) }.orEmpty()
            Response(r.code, r.request.url.toString(), type, body)
        }
    }.getOrElse { Response(0, url, "", "") }
}
