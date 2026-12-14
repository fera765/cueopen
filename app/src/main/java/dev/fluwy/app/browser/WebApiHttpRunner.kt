package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Motor do modo "http": requisição direta com o OkHttp do app (sem WebView). Mesmo proxy do browser, DNS seguro
 * ([SafeDns]), redirecionamentos conferidos um a um (máx. 5; cabeçalhos próprios caem ao trocar de host), resposta
 * limitada a [MAX_BYTES], gzip transparente do OkHttp (não anunciamos br) e cookies do browser só para o domínio
 * da própria URL (CookieManager devolve apenas os cookies daquela URL).
 */
object WebApiHttpRunner {
    const val MAX_BYTES = 2L * 1024 * 1024
    const val MAX_REDIRECTS = 5
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    // Pool generoso + reuso de conexão: o hub faz muitas chamadas aos mesmos hosts, então keep-alive/HTTP2 (default do
    // OkHttp) rende mais se mantivermos conexões ociosas vivas por mais tempo (16 por 5 min). retryOnConnectionFailure
    // reaproveita uma conexão morta do pool tentando outra, sem repetir a lógica de negócio. gzip já é transparente.
    private val base by lazy {
        OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).dns(SafeDns()).connectTimeout(15, TimeUnit.SECONDS)
            .connectionPool(okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun fail(slug: String, msg: String, status: Int? = null, needsHuman: Boolean = false, url: String? = null, retryAfterS: Long? = null) = buildJsonObject {
        put("api", slug); put("ok", false); put("mode", "http"); status?.let { put("status", it) }; put("error", msg)
        if (needsHuman) { put("blocked", true); put("needs_human", true); url?.let { put("url", it) }
            put("hint", "O site pediu verificação humana. Peça ao usuário para resolvê-la uma vez no Browser (mesma sessão, com use_cookies) e repita a chamada; não tente contornar.") }
        retryAfterS?.let { put("retry_after_s", it) }
    }.toString()

    /** Resposta que já é JSON não é página de verificação (evita falso positivo com "captcha" num campo). */
    private fun root0(text: String) = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }

    /**
     * @param secrets resolve `{{secret:x}}` (cofre da sessão); sem sessão os marcadores ficam e a chamada é recusada.
     * @param cookies cookies do browser para uma URL (ou null); [client] aplica o proxy do app.
     * @param dryRun valida e monta a requisição sem enviar (teste de ação que altera estado).
     */
    suspend fun run(
        a: WebApi, args: JsonObject, secrets: (String) -> String = { it },
        cookies: (String) -> String? = { null }, client: (OkHttpClient) -> OkHttpClient = { it }, dryRun: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val spec0 = a.http ?: return@withContext fail(a.slug, "API sem especificação http")
        WebApiHttpGuard.checkSpec(spec0).takeIf { it.isNotEmpty() }?.let { return@withContext fail(a.slug, "especificação inválida: " + it.joinToString("; ")) }
        // Tokens da página renovados por uma chamada leve (mesmo site, mesmo cookie store); faltou → erro acionável.
        val spec = spec0.refresh?.takeIf { !dryRun }?.let { rf ->
            val hu = rf.url.toHttpUrlOrNull() ?: return@withContext fail(a.slug, "refresh.url inválida")
            WebApiHttpGuard.checkUrl(rf.url)?.let { return@withContext fail(a.slug, "refresh: $it") }
            HostPacing.waitTurn(hu.host.removePrefix("www."))
            val rb = Request.Builder().url(hu).header("User-Agent", UA).header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
            cookies(hu.toString())?.takeIf { it.isNotBlank() }?.let { rb.header("Cookie", it) }
            val page = runCatching { client(base).newCall(rb.build()).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}"); r.body?.string().orEmpty().take(2_000_000) } }
                .getOrElse { return@withContext fail(a.slug, "refresh de tokens falhou (${it.message?.take(120)}); confira refresh.url ou use o modo browser") }
            ChallengeDetect.detect(200, page, emptyMap())?.let { why -> return@withContext fail(a.slug, "verificação humana no refresh: $why", needsHuman = true, url = rf.url) }
            val (tokens, missing) = WebApiTokenRefresh.extract(rf, page)
            if (missing.isNotEmpty()) return@withContext fail(a.slug, "refresh não achou o(s) token(s) ${missing.joinToString()} em ${rf.url}; ajuste a regex em refresh.extract")
            WebApiTokenRefresh.apply(spec0, tokens)
        } ?: spec0
        WebApiHttpGuard.checkSpec(spec).takeIf { it.isNotEmpty() }?.let { return@withContext fail(a.slug, "especificação inválida: " + it.joinToString("; ")) }
        val built = runCatching { WebApiHttpTemplate.build(spec, args, a.params) }.getOrElse { return@withContext fail(a.slug, it.message ?: "template inválido") }
        WebApiHttpGuard.checkUrl(built.url)?.let { return@withContext fail(a.slug, it) }
        if (dryRun) return@withContext buildJsonObject {
            put("api", a.slug); put("ok", true); put("mode", "http"); put("dry_run", true)
            put("results", JsonArray(listOf(buildJsonObject { put("method", built.method); put("url", built.url); put("headers", JsonObject(built.headers.mapValues { JsonPrimitive(it.value) })); built.body?.let { put("body", it.take(2000)) }; put("note", "teste seguro: requisição montada e validada; nada foi enviado") })))
        }.toString()
        val url0 = secrets(built.url); val headers0 = built.headers.mapValues { secrets(it.value) }; val body0 = built.body?.let(secrets)
        if (listOf(url0, body0.orEmpty()).plus(headers0.values).any { it.contains("{{secret:") }) return@withContext fail(a.slug, "segredo do cofre indisponível nesta chamada (peça com ask_secure)")
        val http = runCatching { client(base).newBuilder().readTimeout(spec.timeoutS.toLong(), TimeUnit.SECONDS).callTimeout(spec.timeoutS + 15L, TimeUnit.SECONDS).build() }
            .getOrElse { return@withContext fail(a.slug, "proxy: ${it.message}") }
        val started = System.currentTimeMillis()
        var url = url0; var method = built.method; var body = body0; var custom = headers0
        val firstHost = url.toHttpUrlOrNull()?.host
        repeat(MAX_REDIRECTS + 1) {
            WebApiHttpGuard.checkUrl(url)?.let { return@withContext fail(a.slug, "redirecionamento bloqueado: $it") }
            val hu = url.toHttpUrlOrNull() ?: return@withContext fail(a.slug, "URL inválida: ${url.take(120)}")
            val rb = Request.Builder().url(hu).header("User-Agent", UA).header("Accept", "application/json, text/plain, */*")
            // ao sair do host original, cabeçalhos próprios (podem levar segredos) não seguem
            if (hu.host == firstHost) custom.forEach { (k, v) -> rb.header(k, v) }
            if (spec.useCookies) cookies(hu.toString())?.takeIf { it.isNotBlank() }?.let { rb.header("Cookie", it) }
            val reqBody = body?.toRequestBody((built.contentType ?: "text/plain").toMediaTypeOrNull())
            rb.method(method, if (method in setOf("GET", "HEAD")) null else (reqBody ?: ByteArray(0).toRequestBody(null)))
            // Ritmo por domínio (compartilhado com o browser): intervalo mínimo e recuo após 429/403.
            HostPacing.waitTurn(hu.host.removePrefix("www."))
            val resp = runCatching { http.newCall(rb.build()).execute() }.getOrElse { return@withContext fail(a.slug, "rede: ${it.javaClass.simpleName}: ${it.message?.take(160)}") }
            resp.use { r ->
                if (r.code in setOf(301, 302, 303, 307, 308)) {
                    val loc = r.header("Location") ?: return@withContext fail(a.slug, "redirecionamento sem Location", r.code)
                    url = hu.resolve(loc)?.toString() ?: return@withContext fail(a.slug, "Location inválido", r.code)
                    if (r.code == 303 || (r.code in 301..302 && method == "POST")) { method = "GET"; body = null }
                    if (url.toHttpUrlOrNull()?.host != firstHost) custom = emptyMap()
                    return@repeat
                }
                val src = r.body?.source() ?: return@withContext fail(a.slug, "resposta vazia", r.code)
                src.request(MAX_BYTES + 1)
                if (src.buffer.size > MAX_BYTES) return@withContext fail(a.slug, "resposta maior que ${MAX_BYTES / 1024 / 1024} MB", r.code)
                val charset = r.body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                val text = src.buffer.readString(charset)
                val hdrs = r.headers.associate { it.first.lowercase() to it.second }
                ChallengeDetect.detect(r.code, if (r.isSuccessful && root0(text)) "" else text, hdrs)?.let { why ->
                    HostPacing.strike(hu.host.removePrefix("www."))
                    return@withContext fail(a.slug, "verificação humana: $why", r.code, needsHuman = true, url = hu.newBuilder().query(null).build().toString())
                }
                if (ChallengeDetect.isRateLimit(r.code)) {
                    val back = maxOf(HostPacing.strike(hu.host.removePrefix("www.")), ChallengeDetect.retryAfterMs(r.header("Retry-After")) ?: 0L)
                    HostPacing.cooldown(hu.host.removePrefix("www."), back)
                    return@withContext fail(a.slug, "o site limitou o ritmo (HTTP ${r.code}); não repita agora", r.code, retryAfterS = back / 1000)
                }
                if (!r.isSuccessful) return@withContext fail(a.slug, "HTTP ${r.code}: ${text.replace(Regex("\\s+"), " ").take(300)}", r.code)
                HostPacing.success(hu.host.removePrefix("www."))
                val root = runCatching { Json.parseToJsonElement(text) }.getOrNull()
                val results = when {
                    root != null -> runCatching { WebApiHttpTemplate.map(root, spec.resultsPath, spec.fields) }.getOrElse { return@withContext fail(a.slug, "mapeamento: ${it.message}", r.code) }
                    spec.resultsPath != "$" || spec.fields.isNotEmpty() -> return@withContext fail(a.slug, "resposta não é JSON (${r.header("Content-Type") ?: "?"}); mapeamento impossível", r.code)
                    else -> listOf(buildJsonObject { put("text", text.take(20_000)) })
                }
                return@withContext buildJsonObject {
                    put("api", a.slug); put("ok", true); put("mode", "http"); put("args", args); put("status", r.code)
                    put("url", hu.newBuilder().query(null).build().toString())
                    put("took_ms", System.currentTimeMillis() - started)
                    put("results", JsonArray(results)); put("count", results.size)
                }.toString()
            }
        }
        fail(a.slug, "redirecionamentos demais (> $MAX_REDIRECTS)")
    }
}
