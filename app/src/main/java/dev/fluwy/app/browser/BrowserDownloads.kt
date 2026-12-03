package dev.fluwy.app.browser

import android.webkit.JavascriptInterface
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Downloads do browser do app (agente, hub e browser de login): o arquivo vai para /root/workspace/downloads/
 * da conversa ativa ([BrowserDownloadNaming.targetSession]), com cookies do perfil compartilhado e o user agent da página.
 * blob:/data: são lidos pela própria página (ponte JS com token). Ao terminar: card do arquivo no chat, notificação
 * e evento no próximo tool_result do agente. Limites: [MAX_ACTIVE] simultâneos e o tamanho máximo configurado.
 */
object BrowserDownloads {
    const val MAX_ACTIVE = 4
    const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    const val BRIDGE = "__fluwyDl"
    private val active = AtomicInteger(0)
    private val events = ConcurrentHashMap<String, MutableList<String>>()
    private val blobWaits = ConcurrentHashMap<String, (String?) -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).followRedirects(true).build()
    }

    data class Result(val ok: Boolean, val text: String, val guestPath: String? = null)

    private fun event(sessionId: String, text: String) {
        events.getOrPut(sessionId) { java.util.Collections.synchronizedList(mutableListOf()) }.add(text)
    }

    /** Avisos pendentes para o agente desta tarefa (e limpa a fila). */
    fun drain(sessionId: String): String? {
        val list = events.remove(sessionId) ?: return null
        val lines = synchronized(list) { list.toList() }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("\n") { "[Download] $it" }
    }

    fun uniqueFile(dir: File, raw: String): File = BrowserDownloadNaming.uniqueFile(dir, raw)

    fun maxBytes(): Long = runCatching { BrowserDownloadPrefs.maxMb(FluwyApp.instance) * 1024L * 1024L }.getOrDefault(MAX_BYTES)

    fun tooBig(contentLength: Long, max: Long = MAX_BYTES): Boolean = contentLength > max

    /** Conversa que recebe os arquivos do browser [browserKey]. */
    fun targetFor(browserKey: String): String? = runCatching {
        val chats = FluwyApp.instance.store.state.value.sessions.map {
            BrowserDownloadNaming.ChatRef(it.id, it.updatedAt, internal = it.squadParentId != null || it.specialistSkill != null)
        }
        BrowserDownloadNaming.targetSession(browserKey, chats)
    }.getOrNull()

    /** DownloadListener da WebView. Para blob:, pede à página que entregue o conteúdo pela ponte [Bridge]. */
    fun onWebViewDownload(browserKey: String, view: android.webkit.WebView, url: String, ua: String?, cd: String?, mime: String?, len: Long) {
        if (url.startsWith("blob:")) {
            val name = BrowserDownloadNaming.resolve(url, cd, mime)
            blobViaPage(view, url) { dataUrl ->
                if (dataUrl == null) targetFor(browserKey)?.let { event(it, "falhou: a página não entregou o conteúdo de \"$name\" (blob:).") }
                else start(browserKey, dataUrl, ua, cd, mime ?: BrowserDownloadNaming.dataMime(dataUrl), -1, name)
            }
            return
        }
        start(browserKey, url, ua, cd, mime, len)
    }

    /** Lê um blob: na própria página (FileReader) e devolve uma data: URL pela ponte com token único. */
    fun blobViaPage(view: android.webkit.WebView, url: String, done: (String?) -> Unit) {
        val token = java.util.UUID.randomUUID().toString()
        blobWaits[token] = done
        val js = "(function(){fetch(${quote(url)}).then(function(r){return r.blob()}).then(function(b){var f=new FileReader();" +
            "f.onload=function(){$BRIDGE.done('$token',f.result)};f.onerror=function(){$BRIDGE.done('$token','')};f.readAsDataURL(b)})" +
            ".catch(function(){$BRIDGE.done('$token','')})})()"
        view.post { runCatching { view.evaluateJavascript(js, null) }.onFailure { blobWaits.remove(token)?.invoke(null) } }
        scope.launch { kotlinx.coroutines.delay(120_000); blobWaits.remove(token)?.invoke(null) }
    }

    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** Ponte JS: só aceita tokens emitidos por [blobViaPage]. */
    class Bridge {
        @JavascriptInterface fun done(token: String, dataUrl: String) {
            blobWaits.remove(token)?.invoke(dataUrl.takeIf { it.startsWith("data:") })
        }
    }

    /** Inicia o download; [onDone] recebe o resultado (usado pela ferramenta browser_download). */
    fun start(browserKey: String, url: String, userAgent: String?, contentDisposition: String?, mime: String?, contentLength: Long,
              suggested: String? = null, onDone: ((Result) -> Unit)? = null) {
        val sessionId = targetFor(browserKey)
        if (sessionId == null) { onDone?.invoke(Result(false, "nenhuma conversa para receber o arquivo.")); return }
        val name = BrowserDownloadNaming.resolve(url, contentDisposition, mime, suggested)
        val max = maxBytes()
        fun fail(t: String) { event(sessionId, t); onDone?.invoke(Result(false, t)) }
        if (tooBig(contentLength, max)) return fail("parado: \"$name\" passa do limite de ${max / (1024 * 1024)} MB (Configurações). Nada foi salvo.")
        if (url.startsWith("blob:")) return fail("\"$name\" é blob:; use browser_download com from_page=true na página que o gerou.")
        if (active.incrementAndGet() > MAX_ACTIVE) {
            active.decrementAndGet(); return fail("recusado: já há $MAX_ACTIVE downloads em andamento. Espere terminarem.")
        }
        scope.launch {
            val sb = FluwyApp.instance.sandbox
            val dir = File(sb.workspaceFor(sessionId), "downloads").apply { mkdirs() }
            val out = uniqueFile(dir, name)
            val notifier = DownloadNotifier(out.name)
            try {
                if (url.startsWith("data:")) {
                    val payload = url.substringAfter(',', "")
                    val bytes = if (url.substringBefore(',').endsWith(";base64")) android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
                        else java.net.URLDecoder.decode(payload, "UTF-8").toByteArray()
                    if (tooBig(bytes.size.toLong(), max)) throw IllegalStateException("maior que o limite")
                    out.writeBytes(bytes)
                } else fetchTo(url, userAgent, out, max, notifier)
                val guest = BrowserDownloadNaming.guestPath(sb.guestPath(sessionId), out.name)
                val text = "concluído: salvo em $guest (${out.length()} bytes)."
                event(sessionId, text)
                FluwyApp.instance.store.addItem(sessionId, ChatItem.Media(path = out.absolutePath, caption = "⬇ ${out.name}"))
                notifier.finish(true, sessionId)
                onDone?.invoke(Result(true, text, guest))
            } catch (t: Throwable) {
                out.delete()
                notifier.finish(false, sessionId)
                fail("falhou: \"$name\" não foi salvo (${t.message ?: t.javaClass.simpleName}).")
                runCatching { dev.fluwy.app.diag.ErrorLog.log("browser", "Download falhou: ${url.take(200)} — ${t.message}", sessionId) }
            } finally {
                active.decrementAndGet()
            }
        }
    }

    private fun fetchTo(url: String, userAgent: String?, out: File, max: Long, notifier: DownloadNotifier) {
        val req = Request.Builder().url(url).apply {
            userAgent?.let { header("User-Agent", it) }
            runCatching { BrowserFeatures.sharedCookies().getCookie(url) }.getOrNull()?.let { header("Cookie", it) }
        }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException("resposta vazia")
            val len = body.contentLength()
            if (tooBig(len, max)) throw IllegalStateException("maior que o limite")
            var total = 0L
            body.byteStream().use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        total += n
                        if (total > max) throw IllegalStateException("maior que o limite")
                        o.write(buf, 0, n)
                        notifier.progress(total, len)
                    }
                }
            }
        }
    }

    /** Usado pela ferramenta: espera o resultado. */
    fun startAwait(browserKey: String, url: String, userAgent: String?, suggested: String? = null): CompletableDeferred<Result> {
        val d = CompletableDeferred<Result>()
        start(browserKey, url, userAgent, null, null, -1, suggested) { d.complete(it) }
        return d
    }
}
