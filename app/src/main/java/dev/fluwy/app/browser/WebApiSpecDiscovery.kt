package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiHttpSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * "Zero browser": o browser só cria/mapeia a Web API. Depois de uma execução browser com sucesso, o tráfego fetch/XHR
 * que a própria página fez vira candidato a especificação http: cada endpoint JSON do mesmo site é repetido por http
 * direto (com o mesmo cookie jar do app, sem extrair senha nem token), o array de resultados é localizado e os
 * argumentos são trocados por `{{param}}`. Só vira mode=http se [WebApiPromotion] confirmar os mesmos dados.
 * Nenhuma técnica anti-detecção: requisição comum, no ritmo do [HostPacing].
 */
object WebApiSpecDiscovery {
    private val STATIC = Regex("""\.(js|mjs|css|png|jpe?g|gif|webp|svg|ico|woff2?|ttf|mp4|m3u8)(\?|$)""", RegexOption.IGNORE_CASE)
    private val NOISE = Regex("""analytics|collect|beacon|track|metrics|telemetry|/log(s|ging)?\b|pixel|ads?/|doubleclick|googletag|hotjar|sentry""", RegexOption.IGNORE_CASE)
    private const val MAX_CANDIDATES = 4

    /** URLs fetch/XHR (linhas "fetch 12KB https://…" do inspetor) do mesmo site da página, sem estáticos/telemetria. */
    fun candidates(network: String, pageUrl: String): List<String> {
        val site = HostVerificationGate.hostKey(pageUrl)
        return network.lines().mapNotNull { l -> l.trim().split(' ').lastOrNull()?.takeIf { it.startsWith("https://") } }
            .filter { HostVerificationGate.hostKey(it) == site && !STATIC.containsMatchIn(it) && !NOISE.containsMatchIn(it) }
            .distinct().take(MAX_CANDIDATES)
    }

    /** Caminho (`$.a.b`) do maior array de objetos até profundidade 4; `$` se a raiz já for o array. */
    fun largestArrayPath(root: JsonElement): String? {
        var best: Pair<String, Int>? = null
        fun walk(e: JsonElement, path: String, depth: Int) {
            if (e is JsonArray) {
                if (e.size > 0 && e.count { it is JsonObject } * 2 >= e.size && e.size > (best?.second ?: 0)) best = path to e.size
                return
            }
            if (e is JsonObject && depth < 4) e.forEach { (k, v) -> if (Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(k)) walk(v, "$path.$k", depth + 1) }
        }
        walk(root, "$", 0)
        return best?.first
    }

    /** Troca na URL os valores de argumento (query e segmentos de caminho) por `{{nome}}`. */
    fun templatize(url: String, args: JsonObject): String {
        val values = args.entries.filter { !it.key.startsWith("__") }
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.length >= 2 && it !in setOf("true", "false") }?.let { k to it } }
            .sortedByDescending { it.second.length }
        val base = url.substringBefore('?'); val query = url.substringAfter('?', "")
        fun swap(part: String): String {
            val dec = runCatching { java.net.URLDecoder.decode(part, "UTF-8") }.getOrDefault(part)
            return values.firstOrNull { it.second.equals(dec, true) }?.let { "{{" + it.first + "}}" } ?: part
        }
        val path = base.substringAfter("://").split('/').let { segs -> segs.take(1) + segs.drop(1).map { swap(it) } }.joinToString("/")
        val q = query.split('&').filter { it.isNotBlank() }.joinToString("&") { kv -> kv.substringBefore('=') + (if ('=' in kv) "=" + swap(kv.substringAfter('=')) else "") }
        return base.substringBefore("://") + "://" + path + (if (q.isNotEmpty()) "?$q" else "")
    }

    /** Especificação http para um endpoint JSON observado. Cookies do usuário via cookie jar (use_cookies), nunca copiados. */
    fun specFor(url: String, args: JsonObject, root: JsonElement): WebApiHttpSpec? {
        val path = largestArrayPath(root) ?: return null
        return WebApiHttpSpec(url = templatize(url, args), resultsPath = path, useCookies = true)
    }

    /** Raiz JSON a partir do envelope http com results_path "$" (array vira itens; objeto vira item único). */
    fun rootOf(httpOut: String): JsonElement? = runCatching {
        val o = Json.parseToJsonElement(httpOut) as? JsonObject ?: return null
        if ((o["ok"] as? JsonPrimitive)?.contentOrNull != "true") return null
        val r = o["results"] as? JsonArray ?: return null
        val one = r.singleOrNull() as? JsonObject
        when { one != null && one.keys == setOf("text") -> null; one != null -> one; else -> r }
    }.getOrNull()

    /**
     * Descobre e valida uma especificação http a partir do tráfego da execução browser [browserOut].
     * [run] executa uma API http (o WebApiHub.execute do app). Devolve a especificação aprovada ou null.
     */
    suspend fun discover(a: WebApi, args: JsonObject, browserOut: String, network: String, run: suspend (WebApi) -> String): WebApiHttpSpec? {
        val pageUrl = runCatching { ((Json.parseToJsonElement(browserOut) as JsonObject)["url"] as JsonPrimitive).content }.getOrNull() ?: a.urlTemplate
        for (url in candidates(network, pageUrl)) {
            val raw = run(a.copy(mode = "http", http = WebApiHttpSpec(url = url, useCookies = true)))
            if (HostVerificationGate.pending(url) || raw.contains("\"needs_human\":true")) return null
            val root = rootOf(raw) ?: continue
            val spec = specFor(url, args, root) ?: continue
            val out = run(a.copy(mode = "http", http = spec))
            if (WebApiPromotion.compare(browserOut, out).ok) return spec
        }
        return null
    }
}
