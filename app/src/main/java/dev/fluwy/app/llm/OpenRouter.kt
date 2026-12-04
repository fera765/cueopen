package dev.fluwy.app.llm
import dev.fluwy.app.agent.ToolCallHistoryNormalizer
import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.data.ProviderModels
import dev.fluwy.app.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.proxy.ProxyScope
import dev.fluwy.app.net.await
import dev.fluwy.app.util.runCatchingCancellable
import dev.fluwy.app.llm.auth.NeedsLoginException
import dev.fluwy.app.llm.auth.ProviderAuth
import dev.fluwy.app.llm.auth.ProviderDescriptors
import dev.fluwy.app.llm.auth.Redact
import dev.fluwy.app.llm.auth.WireProtocol
import dev.fluwy.app.llm.wire.WireCall

data class ToolCall(val id: String, val name: String, val argsJson: String)
data class Usage(val prompt: Long = 0, val completion: Long = 0, val cached: Long = 0)
data class LlmReply(val content: String?, val toolCalls: List<ToolCall>, val rawToolCallsJson: String?, val usage: Usage = Usage(), val truncated: Boolean = false)
data class LlmModelLimits(val contextTokens: Int? = null, val maxCompletionTokens: Int? = null)

class LlmRequestFailure(
    message: String,
    val retryable: Boolean,
    cause: Throwable? = null,
    val retryAfterMillis: Long? = null,
    val responseTruncated: Boolean = false,
) : IOException(message, cause) {
    init { runCatching { dev.fluwy.app.diag.ErrorLog.log("llm", message + (cause?.let { "\ncausa: ${it::class.java.simpleName}: ${it.message}" } ?: "")) } }
}

/** Transporte OpenAI-compatible (OpenRouter por padrão). */
class OpenRouter(private val settings: () -> Settings) {
    private val json = Json { ignoreUnknownKeys = true }
    private val baseHttp = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(5, TimeUnit.MINUTES).build()
    private fun http(): OkHttpClient {
        val app = runCatching { FluwyApp.instance }.getOrElse {
            throw IOException("FluwyApp ainda não inicializou; recusando conexão Agent/API direta.", it)
        }
        return app.proxyHttpClient(ProxyScope.AGENT_API, baseHttp)
    }

    /** Contexto do modelo para dimensionar tarefas delegadas; catálogo e chat usam o mesmo proxy Agent/API. */
    suspend fun modelLimits(modelId: String?): LlmModelLimits? = withContext(Dispatchers.IO) {
        val s = settings()
        val selected = modelId?.takeIf { it.isNotBlank() } ?: s.model
        if (selected.isBlank()) return@withContext null
        try {
            val model = ProviderModels.all(
                s.baseUrl,
                s.apiKey,
                httpClient = http(),
                cacheScope = s.agentApiProxyId ?: "direct",
            ).firstOrNull { it.id == selected } ?: return@withContext null
            LlmModelLimits(
                contextTokens = model.context.takeIf { it > 0 },
                maxCompletionTokens = model.maxCompletionTokens.takeIf { it > 0 },
            ).takeIf { it.contextTokens != null || it.maxCompletionTokens != null }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    // modelos que recusam reasoning desligado (lembrado em runtime para não repetir o erro)
    private val forceReasoning = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private data class HttpResult(val code: Int, val body: String, val retryAfterMillis: Long?, val headers: Map<String, String> = emptyMap())
    private data class ModelPrice(val prompt: Double, val completion: Double, val cacheRead: Double?)
    @Volatile private var priceCacheAt = 0L
    @Volatile private var priceCache: Map<String, ModelPrice> = emptyMap()

    private fun endpoint(baseUrl: String, path: String): String {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrElse { throw IOException("Base URL inválida.") }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host ?: throw IOException("Base URL inválida.")
        val localHttp = host.equals("localhost", true) || host == "127.0.0.1" || host == "::1" || host == "[::1]"
        if (scheme != "https" && !(scheme == "http" && localHttp)) throw IOException("Use HTTPS para proteger sua chave; HTTP só é aceito em localhost.")
        if (uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null) throw IOException("A Base URL não pode conter credenciais, query ou fragmento.")
        val basePath = (uri.path ?: "").trimEnd('/')
        val fullPath = if (basePath.endsWith("/$path", ignoreCase = true)) basePath else "$basePath/$path"
        return runCatching { URI(scheme, null, host, uri.port, fullPath, null, null).toASCIIString() }
            .getOrElse { throw IOException("Base URL inválida.") }
    }

    private fun isOpenRouter(baseUrl: String): Boolean =
        runCatching { URI(baseUrl.trim()).host?.lowercase() == "openrouter.ai" }.getOrDefault(false)

    /** Estima o custo em USD com preços publicados em /models; null significa que não há preço confiável. */
    suspend fun estimateCostUsd(modelId: String, usage: Usage): Double? = withContext(Dispatchers.IO) {
        val s = settings()
        if (!isOpenRouter(s.baseUrl)) return@withContext null
        if (priceCache.isEmpty() || System.currentTimeMillis() - priceCacheAt > 6 * 60 * 60 * 1000L) {
            runCatchingCancellable {
                val request = Request.Builder().url(endpoint(s.baseUrl, "models")).apply {
                    if (s.apiKey.isNotBlank()) header("Authorization", "Bearer ${KeyPool.current(s.apiKey)}")
                }.get().build()
                http().newCall(request).await().use { response ->
                    if (!response.isSuccessful) return@use
                    val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
                    val entries = root["data"]?.jsonArray ?: return@use
                    val next = entries.mapNotNull { element ->
                        runCatching {
                            val item = element.jsonObject
                            val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
                            val p = item["pricing"]?.jsonObject ?: return@runCatching null
                            val input = p["prompt"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@runCatching null
                            val output = p["completion"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@runCatching null
                            val cache = p["input_cache_read"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                            id to ModelPrice(input, output, cache)
                        }.getOrNull()
                    }.filterNotNull().toMap()
                    if (next.isNotEmpty()) {
                        priceCache = next
                        priceCacheAt = System.currentTimeMillis()
                    }
                }
            }
        }
        val p = priceCache[modelId] ?: return@withContext null
        val cached = usage.cached.coerceIn(0L, usage.prompt)
        val uncached = usage.prompt - cached
        val inputCost = uncached * p.prompt + cached * (p.cacheRead ?: p.prompt)
        val cost = inputCost + usage.completion * p.completion
        if (!cost.isFinite() || cost < 0.0) null else cost
    }

    suspend fun chat(
        messages: List<LlmMessage>,
        tools: JsonArray? = null,
        model: String? = null,
        maxTokens: Int? = 8192,
        jsonResponse: Boolean = false,
        conversationId: String? = null,
    ): LlmReply = withContext(Dispatchers.IO) {
        settings().let { base -> OAuthRefresh.ensureFresh(ProviderRoute.split(model ?: base.model).first ?: ProviderCatalog.activeId(base)) }
        val (s, requested) = settings().let { base -> ProviderRoute.route(base, model ?: base.model) }
        require(requested.isNotBlank()) { "Escolha um modelo em Configurações › Provedores." }
        // Modelo fora da lista da conta (ex.: gpt-5.6-luna sem acesso): troca pelo disponível com aviso, sem falhar em 0 ms.
        val mdl = ModelAvailability.pick(s.baseUrl, s.apiKey, requested) { w -> runCatching { dev.fluwy.app.diag.ErrorLog.log("llm", w) } }
        if (dev.fluwy.app.llm.codex.CodexProvider.isCodex(s.baseUrl)) return@withContext dev.fluwy.app.llm.codex.CodexBridge.chat(messages, tools, mdl, conversationId)
        val openRouter = isOpenRouter(s.baseUrl)
        val openCodeSession = OpenCodeProtocol.sessionHeader(s.baseUrl, conversationId)
        val openCodeUserAgent = OpenCodeProtocol.userAgent(s.baseUrl)
        // Nunca envia um assistant.tool_calls pendente: interrompidos recebem marcador explícito,
        // replies órfãos/duplicados são removidos e cada call_id fica respondido exatamente uma vez.
        val safeMessages = ToolCallHistoryNormalizer.normalize(messages)
        fun buildBody(disableReasoning: Boolean, structuredOutput: Boolean) = buildJsonObject {
            put("model", mdl)
            if (maxTokens != null) put("max_tokens", maxTokens)
            put("temperature", 0.2)
            put("messages", buildJsonArray { safeMessages.forEach { add(it.toJson()) } })
            if (tools != null && tools.isNotEmpty()) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
            if (structuredOutput) put("response_format", buildJsonObject { put("type", "json_object") })
            // `reasoning` e headers abaixo são extensões da OpenRouter, não do protocolo OpenAI geral.
            if (openRouter && disableReasoning) put("reasoning", buildJsonObject { put("enabled", false); put("exclude", true) })
        }
        val wire = ProviderDescriptors.wireFor(s.baseUrl)
        val oauthId = ProviderAuth.sentinelId(s.apiKey)
        suspend fun once(disableReasoning: Boolean, structuredOutput: Boolean): HttpResult {
            if (wire != WireProtocol.CHAT_COMPLETIONS || oauthId != null) return onceWire(wire, oauthId, s, mdl, safeMessages, tools, maxTokens, conversationId)
            val req = Request.Builder()
                .url(endpoint(s.baseUrl, "chat/completions"))
                .apply {
                    if (s.apiKey.isNotBlank()) header("Authorization", "Bearer ${KeyPool.current(s.apiKey)}")
                    if (openRouter) header("HTTP-Referer", "https://github.com/fluwy").header("X-Title", "Fluwy")
                    openCodeSession?.let { header("x-opencode-session", it) }
                    openCodeUserAgent?.let { header("User-Agent", it) }
                }
                .post(buildBody(disableReasoning, structuredOutput).toString().toRequestBody("application/json".toMediaType()))
                .build()
            return try {
                http().newCall(req).await().use { response ->
                    HttpResult(
                        code = response.code,
                        body = response.body?.string().orEmpty(),
                        retryAfterMillis = LlmRetryPolicy.retryAfterMillis(response.header("Retry-After")),
                        headers = response.headers.associate { it.first.lowercase() to it.second },
                    )
                }
            } catch (e: IOException) {
                throw LlmRequestFailure("Falha de comunicação com o provedor: ${e.message ?: "erro de rede"}", retryable = true, cause = e)
            }
        }
        var disable = openRouter && s.disableThinking && mdl !in forceReasoning
        var structuredOutput = jsonResponse
        var code = 0
        var text = ""
        var retryAfterMillis: Long? = null
        var attempts = 0
        // Fila global por credencial (agente, workers e multi_agents dividem a mesma conta) e pausa do teto do plano.
        LlmLimitErrors.pausedFailure(s.apiKey)?.let { throw it }
        val gate = CredentialGate.gate(s.apiKey)
        var headers: Map<String, String> = emptyMap()
        while (attempts < 3) {
            attempts++
            val result = gate.run { once(disable, structuredOutput) }
            headers = result.headers
            code = result.code
            text = result.body
            retryAfterMillis = result.retryAfterMillis
            if (code == 400 && structuredOutput && (text.contains("response_format", true) || text.contains("json_object", true))) {
                structuredOutput = false
                continue
            }
            if (code == 400 && ResponsesExtras.cacheKeyEnabled && text.contains("prompt_cache_key")) {
                ResponsesExtras.cacheKeyEnabled = false
                continue
            }
            if (code == 400 && disable && text.contains("reasoning", true)) {
                forceReasoning.add(mdl)
                disable = false
                continue
            }
            break
        }
        if (code in 200..299) gate.onSuccess()
        if (code !in 200..299) {
            LlmLimitErrors.failure(code, text, headers, s.apiKey, mdl)?.let { throw it }
            val msg = runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content }.getOrNull()
            // Modelo descontinuado (HTTP 410 "Use Y instead"): repetir não adianta; diz exatamente o que trocar.
            val deprecated = Regex("(?i)model\\s+(\\S+)\\s+has been deprecated.*?use\\s+(\\S+)\\s+instead").find(msg ?: text)
            val retryable = deprecated == null && LlmRetryPolicy.isTransientHttp(code, msg ?: text.take(300))
            throw LlmRequestFailure(
                if (deprecated != null) "HTTP $code — o modelo ${deprecated.groupValues[1]} foi descontinuado pelo provedor. Troque para ${deprecated.groupValues[2]} em Configurações › Modelos (principal ou reserva)."
                else "HTTP $code — ${msg ?: text.take(160)}",
                retryable = retryable,
                retryAfterMillis = retryAfterMillis,
            )
        }
        val root = json.parseToJsonElement(text).jsonObject
        root["error"]?.let {
            runCatching { dev.fluwy.app.diag.ErrorLog.log("llm", "Provedor retornou erro: $it") }
            throw IOException("LLM: $it")
        }
        val choice0 = root["choices"]!!.jsonArray[0].jsonObject
        val finish = choice0["finish_reason"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        val msg = choice0["message"]!!.jsonObject
        val content = msg["content"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        // Vários provedores mandam "tool_calls": null (sem ferramentas), um objeto único ou a lista como texto JSON.
        // Antes isso virava "formato inválido" e o turno era repetido à toa (às vezes 10x seguidas).
        val rawCallsElement = ToolCallsShape.normalize(msg["tool_calls"])
            ?: throw LlmRequestFailure("O provedor retornou tool_calls em formato inválido; nenhuma ferramenta foi executada.", retryable = true)
        val tcs = rawCallsElement.takeIf { it.isNotEmpty() }
        // Args cortados/inválidos e ids repetidos não repetem o prompt: viram tool_result de ERRO por call_id.
        val parsedCalls = ReplyToolCalls.parse(tcs.orEmpty()).map { it.normalizedJson to it.call }
        val calls = parsedCalls.map { it.second }
        val rawToolCalls = parsedCalls.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map { pair -> pair.first }).toString() }
        val u = root["usage"]?.let { runCatching { it.jsonObject }.getOrNull() }
        fun num(o: JsonObject?, key: String) = o?.get(key)?.let { runCatching { it.jsonPrimitive.content.toDouble().toLong() }.getOrNull() } ?: 0L
        val cachedTok = u?.get("prompt_tokens_details")?.let { runCatching { it.jsonObject }.getOrNull() }?.let { num(it, "cached_tokens") } ?: 0L
        LlmReply(content, calls, rawToolCalls, Usage(num(u, "prompt_tokens"), num(u, "completion_tokens"), cachedTok), truncated = finish == "length")
    }

    /** Responses API / Anthropic Messages / chat com credencial OAuth do cofre (401 → 1 retry com token renovado). */
    private suspend fun onceWire(wire: WireProtocol, oauthId: String?, s: Settings, mdl: String, messages: List<LlmMessage>, tools: JsonArray?, maxTokens: Int?, conversationId: String? = null): HttpResult {
        val key = try { ProviderAuth.bearer(KeyPool.current(s.apiKey)) } catch (e: NeedsLoginException) {
            throw LlmRequestFailure(e.message.orEmpty(), retryable = false, cause = e)
        } catch (e: IOException) { throw LlmRequestFailure("Falha ao renovar o login: ${e.message}", retryable = true, cause = e) }
        val body = if (wire == WireProtocol.CHAT_COMPLETIONS) buildJsonObject {
            put("model", mdl); if (maxTokens != null) put("max_tokens", maxTokens)
            put("messages", buildJsonArray { messages.forEach { add(it.toJson()) } })
            if (tools != null && tools.isNotEmpty()) { put("tools", tools); put("tool_choice", "auto") }
        } else WireCall.body(wire, messages, tools, mdl, maxTokens, ResponsesExtras.forCall(oauthId, conversationId))
        val req = WireCall.auth(wire, Request.Builder().url(endpoint(s.baseUrl, WireCall.path(wire))), key)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val client = http().let { c -> if (oauthId != null) c.newBuilder().authenticator(ProviderAuth.tokens.authenticator(oauthId)).build() else c }
        return try {
            client.newCall(req).await().use { r ->
                val (code, text) = WireCall.read(wire, r)
                HttpResult(code, text, LlmRetryPolicy.retryAfterMillis(r.header("Retry-After")), r.headers.associate { it.first.lowercase() to it.second })
            }
        } catch (e: IOException) {
            throw LlmRequestFailure("Falha de comunicação com o provedor: ${Redact.text(e.message ?: "erro de rede")}", retryable = true, cause = e)
        }
    }

    /** Envia um único recorte visual, sem histórico, ferramentas ou persistência no armazenamento local. */
    suspend fun inspectImage(
        prompt: String,
        jpeg: ByteArray,
        model: String? = null,
        conversationId: String? = null,
    ): String = withContext(Dispatchers.IO) {
        try {
            if (jpeg.isEmpty() || jpeg.size > MAX_TRANSIENT_IMAGE_BYTES) {
                throw IOException("O recorte visual está vazio ou excede o limite de envio.")
            }
            require(prompt.isNotBlank()) { "Informe o que deve ser observado no recorte visual." }
            val (s, mdl) = settings().let { base -> ProviderRoute.route(base, model ?: base.model) }
            require(mdl.isNotBlank()) { "Escolha um modelo em Configurações › Provedores." }
            if (ProviderDescriptors.wireFor(s.baseUrl) != WireProtocol.CHAT_COMPLETIONS || ProviderAuth.sentinelId(s.apiKey) != null)
                throw IOException("Análise de imagem ainda não suportada neste provedor; use um provedor OpenAI-compatible.")
            val openRouter = isOpenRouter(s.baseUrl)
            val sessionHeader = OpenCodeProtocol.sessionHeader(s.baseUrl, conversationId)
            val userContent = buildJsonArray {
                add(buildJsonObject { put("type", "text"); put("text", prompt) })
                add(buildJsonObject {
                    put("type", "image_url")
                    put("image_url", buildJsonObject {
                        put("url", "data:image/jpeg;base64,${java.util.Base64.getEncoder().encodeToString(jpeg)}")
                    })
                })
            }
            val body = buildJsonObject {
                put("model", mdl)
                put("max_tokens", 1200)
                put("temperature", 0.1)
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", userContent)
                    })
                })
            }
            val request = Request.Builder()
                .url(endpoint(s.baseUrl, "chat/completions"))
                .apply {
                    if (s.apiKey.isNotBlank()) header("Authorization", "Bearer ${KeyPool.current(s.apiKey)}")
                    if (openRouter) header("HTTP-Referer", "https://github.com/fluwy").header("X-Title", "Fluwy")
                    sessionHeader?.let { header("x-opencode-session", it) }
                    OpenCodeProtocol.userAgent(s.baseUrl)?.let { header("User-Agent", it) }
                }
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http().newCall(request).await().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val detail = runCatching {
                        json.parseToJsonElement(text).jsonObject["error"]?.jsonObject
                            ?.get("message")?.jsonPrimitive?.content
                    }.getOrNull() ?: text.take(180)
                    throw IOException("O modelo selecionado recusou entrada de imagem ou a solicitação visual falhou (HTTP ${response.code}): $detail")
                }
                val root = json.parseToJsonElement(text).jsonObject
                val message = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                    ?: throw IOException("O provedor não retornou uma análise visual utilizável.")
                val answer = when (val content = message["content"]) {
                    is kotlinx.serialization.json.JsonPrimitive -> content.contentOrNull.orEmpty()
                    is JsonArray -> content.mapNotNull { part ->
                        runCatching { part.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                    }.joinToString("\n")
                    else -> ""
                }.trim()
                answer.takeIf(String::isNotBlank)
                    ?: throw IOException("O modelo não retornou texto ao analisar a imagem.")
            }
        } finally {
            jpeg.fill(0)
        }
    }

    /** Pedido simples sem ferramentas (títulos, resumos), no modelo rápido. */
    suspend fun quick(prompt: String, maxTokens: Int = 200, conversationId: String? = null): String {
        val primary = settings().fastModel
        val fallback = ProviderChain.fallback(settings(), fast = true)
        val model = ModelFallback.resolve(primary, fallback)
        return try {
            chat(listOf(LlmMessage("user", prompt)), maxTokens = maxTokens, model = model, conversationId = conversationId).content.orEmpty().trim()
                .also { if (model == primary) ModelFallback.onSuccess(primary) }
        } catch (t: LlmRequestFailure) {
            // Limite no modelo rápido: uma nova tentativa no modelo alternativo, se configurado.
            val rateLimited = LlmRecovery.classify(t.message, t.retryable, t.responseTruncated) == LlmRecovery.Category.RATE_LIMIT
            if (!rateLimited) throw t
            val raw = ProviderRoute.route(settings(), model).first.apiKey
            val next = if (KeyPool.rotate(raw)) model
                else if (ModelFallback.onRateLimit(model, fallback, primary = primary)) ModelFallback.resolve(primary, fallback)
                else throw t
            chat(listOf(LlmMessage("user", prompt)), maxTokens = maxTokens, model = next, conversationId = conversationId).content.orEmpty().trim()
        }
    }

    /**
     * Como [quick], mas em streaming: [onDelta] recebe o texto aos poucos (SSE, "stream": true) para a voz começar a falar
     * antes da resposta terminar. Se o provedor não aceitar streaming, cai no [quick] e entrega tudo de uma vez.
     */
    suspend fun quickStream(prompt: String, maxTokens: Int = 220, conversationId: String? = null, onDelta: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val primary = settings().fastModel
        val model = ModelFallback.resolve(primary, ProviderChain.fallback(settings(), fast = true))
        val all = StringBuilder()
        val streamed = runCatching {
            settings().let { base -> OAuthRefresh.ensureFresh(ProviderRoute.split(model ?: base.model).first ?: ProviderCatalog.activeId(base)) }
            val (s, mdl) = settings().let { base -> ProviderRoute.route(base, model ?: base.model) }
            if (ProviderDescriptors.wireFor(s.baseUrl) != WireProtocol.CHAT_COMPLETIONS || ProviderAuth.sentinelId(s.apiKey) != null) throw IOException("sem streaming chat")
            val openRouter = isOpenRouter(s.baseUrl)
            val body = buildJsonObject {
                put("model", mdl); put("max_tokens", maxTokens); put("temperature", 0.4); put("stream", true)
                put("messages", buildJsonArray { add(LlmMessage("user", prompt).toJson()) })
                if (openRouter && s.disableThinking) put("reasoning", buildJsonObject { put("enabled", false); put("exclude", true) })
            }
            val req = Request.Builder().url(endpoint(s.baseUrl, "chat/completions"))
                .apply {
                    if (s.apiKey.isNotBlank()) header("Authorization", "Bearer ${KeyPool.current(s.apiKey)}")
                    if (openRouter) header("HTTP-Referer", "https://github.com/fluwy").header("X-Title", "Fluwy")
                    OpenCodeProtocol.sessionHeader(s.baseUrl, conversationId)?.let { header("x-opencode-session", it) }
                    OpenCodeProtocol.userAgent(s.baseUrl)?.let { header("User-Agent", it) }
                    header("Accept", "text/event-stream")
                }
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            http().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val src = resp.body?.source() ?: throw IOException("sem corpo")
                while (true) {
                    val line = src.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val delta = runCatching {
                        json.parseToJsonElement(data).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                            ?.get("delta")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    if (!delta.isNullOrEmpty()) { all.append(delta); onDelta(delta) }
                }
            }
            all.toString().trim().ifBlank { throw IOException("stream vazio") }
        }
        // Caiu no meio: fica com o que já foi falado (não repete). Nada chegou: pede do jeito normal.
        streamed.getOrElse { if (all.isNotBlank()) all.toString().trim() else quick(prompt, maxTokens, conversationId).also(onDelta) }
    }

    private fun LlmMessage.toJson(): JsonElement = buildJsonObject {
        put("role", role)
        if (content != null) put("content", content) else put("content", "")
        toolCallsJson?.let { put("tool_calls", json.parseToJsonElement(it)) }
        toolCallId?.let { put("tool_call_id", it) }
        name?.let { put("name", it) }
    }

    private companion object {
        const val MAX_TRANSIENT_IMAGE_BYTES = 1_000_000
    }
}

/** Helper para declarar ferramentas no formato function-calling. */
fun tool(name: String, description: String, props: JsonObject, required: List<String> = emptyList()): JsonObject =
    buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", props)
                put("required", buildJsonArray { required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            })
        })
    }

fun str(desc: String) = buildJsonObject { put("type", "string"); put("description", desc) }
fun int(desc: String) = buildJsonObject { put("type", "integer"); put("description", desc) }
fun bool(desc: String) = buildJsonObject { put("type", "boolean"); put("description", desc) }
fun strArray(desc: String) = buildJsonObject {
    put("type", "array"); put("description", desc); put("items", buildJsonObject { put("type", "string") })
}
