package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Correlacionador/agrupador do tráfego capturado pelo script de início de documento (NET_CAPTURE_JS): eventos
 * "req"/"res" com o mesmo id viram uma troca; deduplica, filtra estáticos/telemetria, agrupa endpoints por template
 * (ids no caminho → {param}), detecta paginação, campos de busca e tokens dinâmicos (e se o valor aparece na página),
 * e exporta HAR-like. Segredos (Authorization, Cookie…) ficam só no app: [redacted] para logs/modelo. Puro (JVM).
 */
object NetCapture {
    data class Exchange(val id: String, val method: String, val url: String, val kind: String = "fetch",
                        val requestHeaders: Map<String, String> = emptyMap(), val requestBody: String? = null,
                        val status: Int? = null, val responseHeaders: Map<String, String> = emptyMap(), val responseBody: String? = null,
                        val contentType: String = "", val frameUrl: String = "")

    data class Endpoint(val method: String, val template: String, val count: Int, val pageParams: List<String>, val searchParams: List<String>,
                        val tokens: Map<String, String>, val sample: Exchange)

    private val STATIC = Regex("""\.(js|mjs|css|png|jpe?g|gif|webp|svg|ico|woff2?|ttf|mp4|m3u8|map)(\?|$)""", RegexOption.IGNORE_CASE)
    private val NOISE = Regex("""analytics|collect|beacon|track|metrics|telemetry|/log(s|ging)?\b|pixel|ads?/|doubleclick|googletag|hotjar|sentry""", RegexOption.IGNORE_CASE)
    private val ID_SEG = Regex("""^(\d+|[0-9a-f]{8,}|[0-9a-f-]{36}|[A-Z]{2,4}\d{5,})$""", RegexOption.IGNORE_CASE)
    private val PAGE = Regex("^(page|p|pagina|offset|start|cursor|after|skip|from|_from)$", RegexOption.IGNORE_CASE)
    private val SEARCH = Regex("^(q|query|search|term|keyword|keywords|busca|text|s|k)$", RegexOption.IGNORE_CASE)
    private val TOKEN_H = Regex("^(authorization|x-(csrf|xsrf)-token|x-auth-token|x-api-key|x-client-token)$", RegexOption.IGNORE_CASE)
    private val SECRET_H = Regex("authorization|cookie|api[-_]?key|auth[-_]?token|csrf|xsrf|session|bearer", RegexOption.IGNORE_CASE)

    /** Junta eventos req/res (JSON do script) por id; o último valor de cada lado vence. */
    fun correlate(events: List<JsonObject>): List<Exchange> {
        fun JsonObject.str(k: String, d: String = "") = (this[k] as? JsonPrimitive)?.contentOrNull ?: d
        fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() ?: 0
        val byId = LinkedHashMap<String, Exchange>()
        events.forEach { o ->
            val id = o.str("id").ifBlank { o.str("method", "GET") + " " + o.str("url") }
            val cur = byId[id] ?: Exchange(id, o.str("method", "GET").uppercase(), o.str("url"), o.str("kind", "fetch"))
            byId[id] = when (o.str("phase")) {
                "res" -> cur.copy(status = o.num("status").takeIf { it > 0 } ?: cur.status, responseHeaders = map(o["responseHeaders"] as? JsonObject).ifEmpty { cur.responseHeaders },
                    responseBody = o.str("responseBody").takeIf { it.isNotEmpty() } ?: cur.responseBody, contentType = o.str("contentType").ifBlank { cur.contentType })
                else -> cur.copy(url = o.str("url").ifBlank { cur.url }, requestHeaders = map(o["requestHeaders"] as? JsonObject).ifEmpty { cur.requestHeaders },
                    requestBody = o.str("requestBody").takeIf { it.isNotEmpty() } ?: cur.requestBody, frameUrl = o.str("frame").ifBlank { cur.frameUrl })
            }
        }
        return byId.values.toList()
    }

    private fun map(o: JsonObject?): Map<String, String> = o?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()

    /** Dados úteis: mesmo site da página, sem estáticos/telemetria, sem duplicata exata (método+url+corpo). */
    fun useful(xs: List<Exchange>, pageUrl: String): List<Exchange> {
        val site = HostVerificationGate.hostKey(pageUrl)
        return xs.filter { it.url.startsWith("http") && HostVerificationGate.hostKey(it.url) == site && !STATIC.containsMatchIn(it.url) && !NOISE.containsMatchIn(it.url) && it.kind != "beacon" }
            .distinctBy { it.method + " " + it.url + " " + it.requestBody.orEmpty() }
    }

    /** Template do endpoint: segmentos-id viram {param}; query vira só as chaves. */
    fun template(url: String): String {
        val base = url.substringBefore('#').substringBefore('?')
        val scheme = base.substringBefore("://"); val rest = base.substringAfter("://")
        val segs = rest.split('/').mapIndexed { i, s -> if (i > 0 && ID_SEG.matches(s)) "{param}" else s }
        val keys = queryKeys(url)
        return "$scheme://" + segs.joinToString("/") + if (keys.isEmpty()) "" else "?" + keys.joinToString("&") { "$it=" }
    }

    fun queryKeys(url: String): List<String> = url.substringAfter('?', "").substringBefore('#').split('&').filter { it.isNotBlank() }.map { it.substringBefore('=') }.distinct()

    private fun bodyKeys(body: String?): List<String> = runCatching { (Json.parseToJsonElement(body ?: "") as JsonObject).keys.toList() }.getOrNull()
        ?: body?.takeIf { '=' in it }?.split('&')?.map { it.substringBefore('=') }.orEmpty()

    /** Agrupa por método+template; detecta paginação, busca e tokens dinâmicos (e se o valor está na página). */
    fun group(xs: List<Exchange>, pageHtml: String = ""): List<Endpoint> =
        xs.groupBy { it.method + " " + template(it.url) }.map { (k, g) ->
            val keys = (g.flatMap { queryKeys(it.url) } + g.flatMap { bodyKeys(it.requestBody) }).distinct()
            val tokens = g.flatMap { it.requestHeaders.entries }.filter { TOKEN_H.matches(it.key) }.associate { (h, v) ->
                h.lowercase() to when {
                    v.isNotBlank() && pageHtml.contains(v.removePrefix("Bearer ").trim()) -> "página (renovável por refresh)"
                    h.equals("authorization", true) -> "sessão/login (fica no app; use use_cookies ou cofre)"
                    else -> "origem desconhecida (refresh ou modo browser)"
                }
            }
            Endpoint(g.first().method, k.substringAfter(' '), g.size, keys.filter { PAGE.matches(it) }, keys.filter { SEARCH.matches(it) }, tokens, g.last())
        }.sortedByDescending { it.count }

    fun redactHeaders(h: Map<String, String>): Map<String, String> = h.mapValues { (k, v) -> if (SECRET_H.containsMatchIn(k)) "[redacted]" else v }

    /** HAR-like (log.entries) com segredos redigidos e corpos limitados — para inspeção e para o gerador http. */
    fun har(xs: List<Exchange>, maxBody: Int = 4000): String {
        fun hs(m: Map<String, String>) = buildJsonArray { redactHeaders(m).forEach { (k, v) -> add(buildJsonObject { put("name", k); put("value", v) }) } }
        return buildJsonObject {
            put("log", buildJsonObject {
                put("version", "1.2")
                put("entries", buildJsonArray { xs.forEach { x -> add(buildJsonObject {
                    put("request", buildJsonObject { put("method", x.method); put("url", x.url); put("headers", hs(x.requestHeaders))
                        x.requestBody?.let { b -> put("postData", buildJsonObject { put("text", b.take(maxBody)) }) } })
                    put("response", buildJsonObject { put("status", x.status ?: 0); put("headers", hs(x.responseHeaders))
                        put("content", buildJsonObject { put("mimeType", x.contentType); put("text", x.responseBody.orEmpty().take(maxBody)) }) })
                    put("_kind", x.kind)
                }) } })
            })
        }.toString()
    }
}
