package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApiHttpRefresh
import dev.fluwy.app.data.WebApiHttpSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Criação guiada de Web API a partir do tráfego real da página (fetch/XHR capturados na aba): candidatas http
 * (GET e POST, headers/corpo parametrizados, tokens da página renovados por refresh), candidata browser como fallback,
 * teste das duas, promoção da melhor e schema de saída validado. Cada etapa devolve erro acionável.
 * Proibido aqui: contornar captcha, falsificar fingerprint/UA, rotação de IP/proxy. Puro (JVM).
 */
object WebApiGuidedCreate {
    /** Requisição capturada (fetch/XHR) com o que a página enviou e recebeu. */
    data class Captured(val method: String, val url: String, val requestHeaders: Map<String, String> = emptyMap(),
                        val requestBody: String? = null, val status: Int? = null, val responseBody: String? = null)

    enum class Stage(val label: String) { CAPTURE("captura"), CANDIDATE("candidata http"), TEST("teste"), PROMOTE("promoção"), SCHEMA("schema") }
    data class Step(val stage: Stage, val ok: Boolean, val detail: String)

    private val STATIC = Regex("""\.(js|mjs|css|png|jpe?g|gif|webp|svg|ico|woff2?|ttf|mp4|m3u8)(\?|$)""", RegexOption.IGNORE_CASE)
    private val NOISE = Regex("""analytics|collect|beacon|track|metrics|telemetry|/log(s|ging)?\b|pixel|ads?/|doubleclick|googletag|hotjar|sentry""", RegexOption.IGNORE_CASE)
    /** Headers que a página manda e o endpoint costuma exigir; credenciais/cookies NUNCA são copiados (vêm do cookie store). */
    private val KEEP = Regex("^(accept|content-type|x-requested-with|x-.*(version|client|app|platform|lang|locale|site|country).*)$", RegexOption.IGNORE_CASE)
    private val TOKEN = Regex("^x-(csrf|xsrf)-token$", RegexOption.IGNORE_CASE)
    private val SECRET = Regex("authorization|cookie|api[-_]?key|auth[-_]?token|session|bearer|password", RegexOption.IGNORE_CASE)

    fun json(text: String?): JsonElement? = text?.trim()?.takeIf { it.startsWith("{") || it.startsWith("[") }?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }

    /** (a) Candidatas: mesmo site, sem estáticos/telemetria, resposta JSON com lista de objetos; maiores listas primeiro. */
    fun candidates(captured: List<Captured>, pageUrl: String, max: Int = 4): List<Pair<Captured, String>> {
        val site = HostVerificationGate.hostKey(pageUrl)
        return captured.asSequence()
            .filter { it.url.startsWith("https://") && HostVerificationGate.hostKey(it.url) == site && !STATIC.containsMatchIn(it.url) && !NOISE.containsMatchIn(it.url) }
            .filter { (it.status ?: 200) in 200..299 && it.method.uppercase() in setOf("GET", "POST") }
            .mapNotNull { c -> json(c.responseBody)?.let { root -> WebApiSpecDiscovery.largestArrayPath(root)?.let { p -> Triple(c, p, size(root, p)) } } }
            .distinctBy { it.first.method + " " + it.first.url.substringBefore('?') }
            .sortedByDescending { it.third }.take(max).map { it.first to it.second }.toList()
    }

    private fun size(root: JsonElement, path: String): Int = runCatching { (WebApiHttpTemplate.select(root, path).singleOrNull() as? JsonArray)?.size ?: WebApiHttpTemplate.select(root, path).size }.getOrDefault(0)

    /** Troca no corpo JSON/form os valores dos args por `{{nome}}` (o corpo vira template parametrizado). */
    fun templatizeBody(body: String, args: JsonObject): String {
        var out = body
        args.entries.filter { !it.key.startsWith("__") }
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.length >= 2 && it !in setOf("true", "false") }?.let { k to it } }
            .sortedByDescending { it.second.length }
            .forEach { (k, v) ->
                out = out.replace("\"" + v + "\"", "\"{{$k}}\"")
                listOf(v, java.net.URLEncoder.encode(v, "UTF-8")).distinct().forEach { x ->
                    out = Regex("=" + Regex.escape(x) + "(?=&|$)").replace(out) { "={{$k}}" }
                }
            }
        return out
    }

    /** (b) Especificação http da candidata: método, URL/corpo parametrizados, headers relevantes e tokens via refresh. */
    fun specFor(c: Captured, resultsPath: String, args: JsonObject, pageUrl: String): WebApiHttpSpec {
        val headers = LinkedHashMap<String, String>(); var refresh: WebApiHttpRefresh? = null
        c.requestHeaders.forEach { (k, v) ->
            when {
                TOKEN.matches(k) -> { headers[k] = "{{token:csrf}}"; refresh = WebApiHttpRefresh(pageUrl.substringBefore('#'), mapOf("csrf" to WebApiTokenRefresh.regexFor("csrf"))) }
                SECRET.containsMatchIn(k) -> Unit
                KEEP.matches(k) && !k.equals("content-type", true) -> headers[k] = v
            }
        }
        val post = c.method.equals("POST", true)
        val ct = c.requestHeaders.entries.firstOrNull { it.key.equals("content-type", true) }?.value.orEmpty()
        val bodyType = when { ct.contains("json") -> "json"; ct.contains("form") -> "form"; json(c.requestBody) != null -> "json"; else -> "text" }
        return WebApiHttpSpec(method = if (post) "POST" else "GET", url = WebApiSpecDiscovery.templatize(c.url, args), headers = headers,
            body = if (post) templatizeBody(c.requestBody.orEmpty(), args) else "", bodyType = bodyType,
            resultsPath = resultsPath, useCookies = true, refresh = refresh)
    }

    private val READ = Regex("search|query|graphql|list|busca|items|results|catalog|filter|suggest|products|feed", RegexOption.IGNORE_CASE)
    private val WRITE = Regex("delete|remove|send|create|update|edit|pay|checkout|order|cart|purchase|post_?message|logout|login|signup|subscribe|vote|like|comment|transfer", RegexOption.IGNORE_CASE)

    /** POST de leitura (busca/GraphQL de consulta) pode virar http; POST que age (enviar, comprar, apagar…) não. */
    fun readLike(spec: WebApiHttpSpec): Boolean = spec.method.equals("GET", true) ||
        (spec.method.equals("POST", true) && !WRITE.containsMatchIn(spec.url + " " + spec.body.take(4000)) && READ.containsMatchIn(spec.url + " " + spec.body.take(4000)) &&
            !spec.body.contains("mutation", ignoreCase = true))

    /** Resultado do teste de uma candidata. */
    data class Trial(val kind: String, val out: String) {
        val ok get() = out.contains("\"ok\":true") && Regex("\"results\":\\[\\s*\\{").containsMatchIn(out)
        val needsHuman get() = out.contains("\"needs_human\":true")
    }

    /** (e) Promove a melhor: http se passou e trouxe os mesmos dados que o browser; senão browser; senão nenhuma. */
    fun pick(http: Trial?, browser: Trial, same: (String, String) -> Boolean): Trial? = when {
        http != null && http.ok && (!browser.ok || same(browser.out, http.out)) -> http
        browser.ok -> browser
        else -> null
    }

    /** (f) Schema de saída (campo → tipo) dos itens de resultados; vazio = inválido. */
    fun outputSchema(out: String): Map<String, String> {
        val items = runCatching { (Json.parseToJsonElement(out) as JsonObject)["results"] as JsonArray }.getOrNull() ?: return emptyMap()
        val m = LinkedHashMap<String, String>()
        items.take(20).filterIsInstance<JsonObject>().forEach { o -> o.forEach { (k, v) -> if (k !in m || m[k] == "null") m[k] = typeOf(v) } }
        return m
    }

    private fun typeOf(v: JsonElement): String = when (v) {
        is JsonNull -> "null"; is JsonArray -> "array"; is JsonObject -> "object"
        is JsonPrimitive -> when { v.isString -> "string"; v.booleanOrNull != null -> "boolean"; v.doubleOrNull != null -> "number"; else -> "string" }
    }

    /** Valida a saída de uma chamada contra o schema salvo: campos obrigatórios (sempre presentes) faltando. */
    fun missingFields(schema: Map<String, String>, out: String): List<String> {
        val got = outputSchema(out)
        return schema.keys.filter { it !in got }
    }

    /** Erros acionáveis por etapa (texto curto para o modelo/usuário). */
    fun advice(stage: Stage, detail: String): String = "[" + stage.label + "] " + detail + when (stage) {
        Stage.CAPTURE -> " — rode a API (ou navegue até a busca) na aba e tente de novo; a captura é por aba."
        Stage.CANDIDATE -> " — nenhuma requisição JSON com lista; mantenha o modo browser ou inspecione com browser_network."
        Stage.TEST -> " — ajuste args de exemplo (devem trazer resultados) e repita."
        Stage.PROMOTE -> " — a API continua como estava."
        Stage.SCHEMA -> " — o resultado precisa ter itens-objeto com campos."
    }
}
