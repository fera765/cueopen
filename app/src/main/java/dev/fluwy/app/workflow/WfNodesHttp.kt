package dev.fluwy.app.workflow

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.SessionStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// Requisição HTTP (com retentativa de rede embutida para métodos idempotentes).

internal suspend fun nodeHttp(c: WfCall): NodeResult {
    val app = FluwyApp.instance; val w = c.w; val run = c.run; val node = c.node; val prev = c.prev
    val r = c::r; val rt = c::rt; val rh = c::rh; val setStatus = c::setStatus
    return withContext(Dispatchers.IO) {
                val method = r("method").ifBlank { "GET" }
                if (run.trigger == "test" && WfQuality.isExternalSend("http", node.config, method)) {
                    val url = r("url").trim()
                    if (!Regex("^https?://[^\\s/]+\\.[^\\s]+").containsMatchIn(url)) return@withContext NodeResult(error = "URL inválida: ${url.take(200)}")
                    return@withContext simulated(node, "${method.uppercase()} $url", r("body"))
                }
                val url = r("url").trim(); val headers = r("headers"); val body = r("body")
                val timeout = (r("timeout").toIntOrNull() ?: 30).coerceIn(1, 300)
                val route = WfHttpMode.decide(r("mode").ifBlank { "auto" }, method, headers, url, body)
                if (route == WfHttpMode.Route.SITE) return@withContext siteRead(url, null)
                suspend fun call(): NodeResult = if (route == WfHttpMode.Route.API || route == WfHttpMode.Route.PROBE) curlCall(method, url, headers, body, timeout) ?: httpCall(method, url, headers, body, timeout)
                    else httpCall(method, url, headers, body, timeout)
                var res = call()
                var attempt = 0
                while (WfRetry.shouldRetry(method, res.error, attempt)) {
                    kotlinx.coroutines.delay(WfRetry.backoffMs(attempt)); attempt++
                    res = call()
                }
                // Automático: GET que voltou HTML é leitura de site → Lince (texto limpo, título, links).
                if (route == WfHttpMode.Route.PROBE && res.output.contains("\"__html\":true")) return@withContext siteRead(url, res)
                res = if (res.output.contains("\"__html\":true")) res.copy(output = res.output.replace(",\"__html\":true", "")) else res
                // Sem rede: status 0 junto do erro (com "continuar em caso de erro" vira dado para um nó Condição decidir).
                if (res.error != null && res.output.isBlank()) res.copy(output = buildJsonObject { put("status", 0) }.toString()) else res
            }
}

internal fun httpCall(method: String, url: String, headers: String, body: String, timeoutSec: Int): NodeResult {
    if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) return NodeResult(error = "URL inválida: \"$url\" (use http:// ou https://).")
    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    return try {
        c.requestMethod = method.uppercase()
        c.connectTimeout = 15_000; c.readTimeout = timeoutSec * 1_000; c.instanceFollowRedirects = true
        headers.lines().map { it.trim() }.filter { it.contains(':') }.forEach { c.setRequestProperty(it.substringBefore(':').trim(), it.substringAfter(':').trim()) }
        if (body.isNotBlank() && method.uppercase() != "GET") {
            c.doOutput = true
            if (c.getRequestProperty("Content-Type") == null)
                c.setRequestProperty("Content-Type", if (body.trim().startsWith("{") || body.trim().startsWith("[")) "application/json" else "text/plain; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val text = runCatching { (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty().take(200_000)
        val data = runCatching { Json.parseToJsonElement(text) }.getOrNull()
        val out = buildJsonObject { put("status", code); put("body", if (WfFeed.isFeed(text)) text.take(4_000) else text.take(50_000)); if (data != null) put("data", data)
            val feed = if (data == null && WfFeed.isFeed(text)) WfFeed.parse(text, 30) else emptyList()
            if (feed.isNotEmpty()) { put("items", WfFeed.toJson(feed)); put("text", WfFeed.toText(feed)); put("count", feed.size) }
            else if (data == null && Regex("<(html|body|div|p)[\\s>]", RegexOption.IGNORE_CASE).containsMatchIn(text)) put("text", WfLogic.htmlText(text).take(20_000))
            if (data == null && WfHttpMode.isHtml(c.contentType.orEmpty(), text)) put("__html", true) }.toString()
        if (code >= 400) NodeResult(out, error = "HTTP $code: ${text.take(400)}") else NodeResult(out)
    } catch (e: Exception) {
        NodeResult(error = "Falha de rede: ${e.message ?: e.javaClass.simpleName}")
    } finally { c.disconnect() }
}

/** Resposta já lida (status, Content-Type, corpo) no mesmo formato de saída do nó. */
internal fun httpOutput(code: Int, contentType: String, raw: String): NodeResult {
    val text = raw.take(200_000)
    val data = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    val out = buildJsonObject { put("status", code); put("body", if (WfFeed.isFeed(text)) text.take(4_000) else text.take(50_000)); if (data != null) put("data", data)
        if (contentType.isNotBlank()) put("contentType", contentType)
        val feed = if (data == null && WfFeed.isFeed(text)) WfFeed.parse(text, 30) else emptyList()
        if (feed.isNotEmpty()) { put("items", WfFeed.toJson(feed)); put("text", WfFeed.toText(feed)); put("count", feed.size) }
        else if (data == null && Regex("<(html|body|div|p)[\\s>]", RegexOption.IGNORE_CASE).containsMatchIn(text)) put("text", WfLogic.htmlText(text).take(20_000))
        if (data == null && WfHttpMode.isHtml(contentType, text)) put("__html", true) }.toString()
    return if (code >= 400) NodeResult(out, error = "HTTP $code: ${text.take(400)}") else NodeResult(out)
}

/**
 * API via curl no Linux do app. URL, cabeçalhos e corpo vão em arquivos temporários (-K), nunca na linha de comando.
 * null = sandbox ausente ou curl indisponível (quem chama cai no cliente HTTP do app).
 */
internal suspend fun curlCall(method: String, url: String, headers: String, body: String, timeoutSec: Int): NodeResult? {
    if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) return NodeResult(error = "URL inválida: \"$url\" (use http:// ou https://).")
    val sb = runCatching { FluwyApp.instance.sandbox }.getOrNull() ?: return null
    if (!sb.isInstalled()) return null
    val id = "fluwy-http-" + java.util.UUID.randomUUID().toString().take(12)
    val dir = java.io.File(sb.rootfsFor("workflow"), "tmp/$id")
    val guest = "/tmp/$id"
    return try {
        dir.mkdirs()
        val hasBody = body.isNotBlank()
        if (hasBody) java.io.File(dir, "body").writeText(body)
        java.io.File(dir, "cfg").writeText(WfHttpMode.curlConfig(method, url, headers, hasBody,
            body.trim().let { it.startsWith("{") || it.startsWith("[") }, "$guest/body", "$guest/out", timeoutSec))
        val r = sb.exec("command -v curl >/dev/null 2>&1 || { echo __NOCURL__; exit 0; }; curl -K $guest/cfg; echo", cwd = "/tmp", timeoutSec = timeoutSec.toLong() + 20)
        if (r.output.contains("__NOCURL__") || r.exitCode == 127) return null
        val wo = WfHttpMode.parseWriteOut(r.output)
        if (wo == null || wo.first == 0) {
            val msg = r.output.lines().map { it.trim() }.firstOrNull { it.startsWith("curl:") }?.take(300) ?: if (r.timedOut) "tempo esgotado" else "sem resposta"
            return NodeResult(error = "Falha de rede: $msg")
        }
        val text = runCatching { java.io.File(dir, "out").readText() }.getOrDefault("")
        httpOutput(wo.first, wo.second, text)
    } catch (e: Exception) {
        null
    } finally { runCatching { dir.deleteRecursively() } }
}

/** Leitura de site pelo Lince: data.text/title/url + status e body (truncado). Falhou → usa a resposta direta, se houver. */
internal suspend fun siteRead(url: String, direct: NodeResult?): NodeResult {
    if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) return NodeResult(error = "URL inválida: \"$url\" (use http:// ou https://).")
    val o = runCatching { dev.fluwy.app.lince.Lince.scrape(FluwyApp.instance, url, wantLinks = true) }
        .getOrElse { dev.fluwy.app.lince.Lince.Outcome.Error(it.message ?: it.javaClass.simpleName) }
    fun strip(n: NodeResult) = n.copy(output = n.output.replace(",\"__html\":true", ""))
    return when (o) {
        is dev.fluwy.app.lince.Lince.Outcome.Ok -> {
            val p = o.page
            val text = p.markdown.take(50_000)
            NodeResult(buildJsonObject {
                put("status", 200); put("url", p.url.ifBlank { url }); put("title", p.title); put("text", text); put("body", text.take(20_000))
                put("data", buildJsonObject {
                    put("url", p.url.ifBlank { url }); put("title", p.title); put("description", p.description); put("text", text)
                    put("links", kotlinx.serialization.json.JsonArray(o.links.take(200).map { l -> buildJsonObject { put("url", l.url); put("text", l.text) } }))
                })
                put("via", "lince")
            }.toString())
        }
        is dev.fluwy.app.lince.Lince.Outcome.Raw -> httpOutput(200, o.contentType, o.body).let(::strip)
        is dev.fluwy.app.lince.Lince.Outcome.Challenge -> direct?.let(::strip) ?: NodeResult(buildJsonObject { put("status", 403); put("url", o.url) }.toString(),
            error = "O site pediu verificação humana (${o.reason}). Abra-o no navegador do app e tente de novo.")
        is dev.fluwy.app.lince.Lince.Outcome.Error -> direct?.let(::strip) ?: NodeResult(buildJsonObject { put("status", 0) }.toString(), error = "Lince: ${o.message}")
    }
}
