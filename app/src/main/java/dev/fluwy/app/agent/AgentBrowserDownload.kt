package dev.fluwy.app.agent

import dev.fluwy.app.browser.BrowserDownloads
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * browser_download {url | from_page}: baixa com os cookies e o user agent do browser desta conversa para
 * /root/workspace/downloads/. from_page=true usa a URL da aba ativa; blob: é lido pela própria página.
 */
internal suspend fun AgentRunner.browserDownloadTool(sessionId: String, url0: String, fromPage: Boolean): String {
    val host = browserFor(sessionId)
    val url = url0.trim().ifBlank { if (fromPage) host.currentUrl() else "" }
    if (url.isBlank()) return "ERRO: informe url ou from_page=true com uma página aberta."
    val scheme = url.substringBefore(':').lowercase()
    if (scheme !in setOf("http", "https", "data", "blob")) return "ERRO: só http(s), data: ou blob:."
    val ua = runCatching { host.evalRaw("navigator.userAgent", 3_000).trim('"') }.getOrNull()?.takeIf { !it.startsWith("ERROR") }
    val target = if (scheme == "blob") {
        val view = withContext(Dispatchers.Main) { host.activeTab()?.webView } ?: return "ERRO: não há aba ativa para ler o blob:."
        val data = CompletableDeferred<String?>()
        BrowserDownloads.blobViaPage(view, url) { data.complete(it) }
        withTimeoutOrNull(130_000) { data.await() } ?: return "ERRO: a página não entregou o conteúdo do blob:."
    } else url
    val res = withTimeoutOrNull(10 * 60_000L) { BrowserDownloads.startAwait(sessionId, target, ua).await() }
        ?: return "ERRO: download não terminou em 10 min."
    BrowserDownloads.drain(sessionId)  // o resultado já vai nesta resposta
    return if (res.ok) "ok: ${res.text} Card exibido no chat." else "ERRO: ${res.text}"
}
