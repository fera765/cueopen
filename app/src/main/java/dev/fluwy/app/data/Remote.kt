package dev.fluwy.app.data

import dev.fluwy.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private val http = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()

/** Catálogo de qualquer provedor com endpoint de modelos OpenAI-compatible. */
object ProviderModels {
    data class Model(
        val id: String,
        val name: String,
        val context: Int = 0,
        val maxCompletionTokens: Int = 0,
        val promptPrice: Double? = null,
        val completionPrice: Double? = null,
        val supportedParameters: Set<String> = emptySet(),
        val apiFamily: String? = null,
        /** Saídas do modelo ("text", "image"…) quando o catálogo informa (OpenRouter architecture.output_modalities). */
        val outputModalities: Set<String> = emptySet(),
    )

    /** Catálogo já em cache (sem rede); vazio se ainda não carregado. */
    fun cached(baseUrl: String, apiKey: String, cacheScope: String = ""): List<Model> = runCatching {
        cache["${modelsEndpoint(baseUrl)}|${fingerprint(apiKey)}|scope=$cacheScope"]?.models
    }.getOrNull().orEmpty()

    /** Modelo sem custo: preço zero informado pelo provedor ou marcado como gratuito no ID (":free", "-free"). */
    fun isFree(m: Model): Boolean =
        (m.promptPrice == 0.0 && m.completionPrice == 0.0) || m.id.endsWith(":free", true) || m.id.endsWith("-free", true) || m.id.contains("-free-", true)

    private data class Entry(val loadedAt: Long, val models: List<Model>)
    private val cache = ConcurrentHashMap<String, Entry>()
    private val fetchLocks = ConcurrentHashMap<String, Mutex>()
    private val json = Json { ignoreUnknownKeys = true }
    private const val CACHE_MS = 10 * 60 * 1000L
    // O catálogo Go enumera modelos de famílias diferentes, mas esta tela usa o endpoint OpenAI /chat/completions.
    // Lista de famílias incompatíveis publicada na tabela oficial OpenCode Go (atualizada com o app).
    private val openCodeNonChatCompletions = setOf(
        "grok-4.7", "gpt-5.6-luna", "gpt-6-luna", "muse-spark-1.2-contributor", "muse-spark-1.3-contributor",
        "claude-haiku-5-5", "minimax-m3", "qwen3.7-plus", "qwen3.8-flash", "qwen3.8-max", "gemini-4-argon-contributor",
    )

    fun supportsChatCompletions(baseUrl: String, modelId: String): Boolean {
        val host = runCatching { validatedBase(baseUrl).host.lowercase() }.getOrNull() ?: return true
        return host != "opencode.ai" || modelId.lowercase() !in openCodeNonChatCompletions
    }

    /**
     * OpenAI-compatible providers normally expose GET {baseUrl}/models. OpenCode Go lists
     * models on the sibling /inference/go/v1/models route (the chat base URL ends in
     * /inference/go/openai/v1), as documented at opencode.ai/v2/docs/console/go/.
     */
    fun modelsEndpoint(baseUrl: String): String {
        val url = validatedBase(baseUrl)
        var path = url.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
        if (path.endsWith("/models")) return url.newBuilder().encodedPath(path).build().toString()
        val isOpenCodeOpenAiV1 = url.host.equals("opencode.ai", ignoreCase = true) &&
            Regex("^/inference/(?:go/)?openai/v1$").matches(path)
        path = if (isOpenCodeOpenAiV1) path.removeSuffix("/openai/v1") + "/v1/models" else "$path/models"
        return url.newBuilder().encodedPath(path).build().toString()
    }

    private fun validatedBase(raw: String): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull() ?: throw IOException("Base URL inválida. Use uma URL http(s) válida.")
        val localHttp = url.host.equals("localhost", true) || url.host == "127.0.0.1" || url.host == "::1"
        if (url.scheme != "https" && !(url.scheme == "http" && localHttp)) throw IOException("Use HTTPS para proteger sua chave; HTTP só é aceito em localhost.")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw IOException("Não coloque credenciais dentro da URL.")
        if (url.encodedQuery != null || url.encodedFragment != null) throw IOException("A Base URL não pode conter query ou fragmento.")
        return url
    }

    private fun fingerprint(key: String): String = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }

    suspend fun all(
        baseUrl: String,
        apiKey: String,
        forceRefresh: Boolean = false,
        httpClient: OkHttpClient = http,
        cacheScope: String = "",
    ): List<Model> {
        if (dev.fluwy.app.llm.codex.CodexProvider.isCodex(baseUrl)) return dev.fluwy.app.llm.codex.CodexProvider.models()
        val endpoint = modelsEndpoint(baseUrl)
        val cacheKey = "$endpoint|${fingerprint(apiKey)}|scope=$cacheScope"
        val now = System.currentTimeMillis()
        if (!forceRefresh) cache[cacheKey]?.takeIf { now - it.loadedAt < CACHE_MS }?.let { return it.models }
        val requestedAt = now
        // Marcador "oauth:<id>": o token sai do cofre (renovado se preciso) só para este pedido.
        val bearer = dev.fluwy.app.llm.auth.ProviderAuth.sentinelId(apiKey)?.let { dev.fluwy.app.llm.auth.ProviderAuth.bearer(apiKey) } ?: apiKey
        val anthropic = runCatching { validatedBase(baseUrl).host.equals("api.anthropic.com", true) }.getOrDefault(false)
        return withContext(Dispatchers.IO) {
            val catalogClient = httpClient.newBuilder().callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
            val lock = fetchLocks.computeIfAbsent(cacheKey) { Mutex() }
            lock.withLock {
                val beforeFetch = System.currentTimeMillis()
                cache[cacheKey]?.let { entry ->
                    val fresh = beforeFetch - entry.loadedAt < CACHE_MS
                    val refreshedByConcurrentRequest = forceRefresh && entry.loadedAt >= requestedAt
                    if (refreshedByConcurrentRequest || (!forceRefresh && fresh)) return@withLock entry.models
                }
            fun fetch(url: String): List<Model> {
                val parsedUrl = url.toHttpUrl()
                val request = Request.Builder().url(parsedUrl).header("Accept", "application/json").apply {
                    if (parsedUrl.host.equals("opencode.ai", ignoreCase = true)) header("User-Agent", "Fluwy/${BuildConfig.VERSION_NAME}")
                    if (bearer.isNotBlank()) {
                        if (anthropic) header("x-api-key", bearer.trim()).header("anthropic-version", dev.fluwy.app.llm.wire.AnthropicWire.VERSION)
                        else header("Authorization", "Bearer ${bearer.trim()}")
                    }
                }.get().build()
                val body = catalogClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Catálogo do provedor respondeu HTTP ${response.code}.")
                    response.body?.string().orEmpty()
                }
                return parseCatalog(body)
            }
            val primary = fetch(endpoint)
            val distinctModels = primary.filter { supportsChatCompletions(baseUrl, it.id) }.distinctBy { it.id }
            if (distinctModels.isEmpty()) throw IOException("O endpoint respondeu, mas não retornou modelos compatíveis.")
            cache[cacheKey] = Entry(System.currentTimeMillis(), distinctModels)
            if (dev.fluwy.app.llm.auth.ProviderAuth.sentinelId(apiKey) == "chatgpt") dev.fluwy.app.llm.ModelAvailability.record(baseUrl, apiKey, distinctModels.map { it.id })
            distinctModels
            }
        }
    }

    /** Parser puro para os formatos OpenAI `data`, `models` e array JSON. */
    fun parseCatalog(body: String): List<Model> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val rows: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: return emptyList()
            else -> return emptyList()
        }
        fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
        return rows.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            // ChatGPT (Sign in with ChatGPT) lista {slug, display_name, visibility}; só "list" aparece para escolha.
            if (o.text("visibility")?.let { it != "list" } == true) return@mapNotNull null
            val id = o.text("id") ?: o.text("slug") ?: return@mapNotNull null
            val pricing = o["pricing"] as? JsonObject
            val topProvider = o["top_provider"] as? JsonObject
            val context = o["context_length"]?.let { (it as? JsonPrimitive)?.intOrNull }
                ?: topProvider?.get("context_length")?.let { (it as? JsonPrimitive)?.intOrNull }
                ?: 0
            val maxCompletion = o["max_completion_tokens"]?.let { (it as? JsonPrimitive)?.intOrNull }
                ?: topProvider?.get("max_completion_tokens")?.let { (it as? JsonPrimitive)?.intOrNull }
                ?: 0
            val parameters = (o["supported_parameters"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }?.toSet().orEmpty()
            Model(
                id = id,
                name = o.text("name") ?: o.text("display_name") ?: id,
                context = context,
                maxCompletionTokens = maxCompletion,
                promptPrice = pricing?.number("prompt")?.times(1_000_000.0),
                completionPrice = pricing?.number("completion")?.times(1_000_000.0),
                supportedParameters = parameters,
                apiFamily = o.text("api_family") ?: o.text("api") ?: o.text("endpoint"),
                outputModalities = outputModalities(o),
            )
        }.distinctBy { it.id }
    }

    private fun outputModalities(o: JsonObject): Set<String> {
        val arch = o["architecture"] as? JsonObject
        val list = (arch?.get("output_modalities") ?: o["output_modalities"]) as? JsonArray
        list?.let { a -> return a.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }.toSet() }
        val modality = (arch?.get("modality") as? JsonPrimitive)?.contentOrNull ?: return emptySet()
        return modality.substringAfter("->", "").split('+').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    }

    fun search(list: List<Model>, q: String): List<Model> {
        val terms = q.lowercase().split(' ').filter { it.isNotBlank() }
        return list.filter { model -> terms.all { term -> model.id.lowercase().contains(term) || model.name.lowercase().contains(term) } }.take(40)
    }
}
