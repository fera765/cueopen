package dev.fluwy.app.llm

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ProviderModels
import dev.fluwy.app.data.Settings
import dev.fluwy.app.llm.auth.ProviderAuth
import dev.fluwy.app.llm.auth.ProviderDescriptors
import dev.fluwy.app.llm.auth.Redact
import dev.fluwy.app.llm.auth.WireProtocol
import dev.fluwy.app.llm.wire.WireCall
import dev.fluwy.app.net.await
import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.proxy.ProxyScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Executa a geração de imagem nativa do provedor ativo (via proxy Agent/API) e devolve os bytes. */
object NativeImageClient {
    private val base = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(4, TimeUnit.MINUTES).build()
    private const val MAX_BYTES = 20 * 1024 * 1024

    private fun http(): OkHttpClient = FluwyApp.instance.proxyHttpClient(ProxyScope.AGENT_API, base)

    /** Credencial (settings já roteadas) + caminho de imagem. */
    class Target(val s: Settings, val plan: NativeImage.Plan)

    /** Caminho nativo para o modelo ativo, usando só o catálogo em cache (sem rede). */
    fun plan(s: Settings, model: String): NativeImage.Plan? = targets(s, model).firstOrNull()?.plan

    /** Credenciais com imagem permitida, na ordem: provedor do modelo ativo, depois outros provedores salvos. */
    fun targets(s: Settings, model: String): List<Target> = ImageCapability.candidates(s, model).mapNotNull { (rs, mdl) ->
        if (rs.baseUrl.isBlank() || !ImageCapability.allowed(rs.baseUrl, rs.apiKey)) return@mapNotNull null
        val catalog = ProviderModels.cached(rs.baseUrl, rs.apiKey, rs.agentApiProxyId ?: "direct")
        NativeImage.route(rs.baseUrl, ProviderDescriptors.wireFor(rs.baseUrl), mdl, catalog)?.let { Target(rs, it) }
    }

    private fun url(baseUrl: String, path: String): String {
        val u = baseUrl.trim().toHttpUrlOrNull() ?: throw IOException("Base URL inválida.")
        if (u.scheme != "https" && u.host != "localhost" && u.host != "127.0.0.1") throw IOException("Use HTTPS.")
        val p = u.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
        return u.newBuilder().encodedPath("$p/$path").build().toString()
    }

    fun body(plan: NativeImage.Plan, prompt: String): Pair<String, JsonObject> = when (plan.kind) {
        NativeImage.Kind.IMAGES_API -> "images/generations" to buildJsonObject {
            put("model", plan.model); put("prompt", prompt); put("n", 1)
            if (plan.model.contains("dall-e", true)) put("response_format", "b64_json")
        }
        NativeImage.Kind.CHAT_MODALITIES -> "chat/completions" to buildJsonObject {
            put("model", plan.model)
            put("modalities", buildJsonArray { add("image"); add("text") })
            put("messages", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", prompt) }) })
        }
        NativeImage.Kind.RESPONSES_TOOL -> WireCall.path(WireProtocol.RESPONSES) to buildJsonObject {
            put("model", plan.model); put("store", false); put("stream", true)
            put("instructions", Prompts.render("image.native_instructions"))
            put("input", buildJsonArray { add(buildJsonObject {
                put("role", "user"); put("content", buildJsonArray { add(buildJsonObject { put("type", "input_text"); put("text", prompt) }) })
            }) })
            put("tools", buildJsonArray { add(buildJsonObject { put("type", "image_generation"); put("output_format", "png") }) })
        }
    }

    /**
     * Gera pelo [t]; se falhar e houver plano B ([NativeImage.fallback]), tenta por ele. Recusa de autorização
     * da credencial (limite do fornecedor) marca a capacidade como desligada e não é retentada.
     */
    suspend fun generate(t: Target, prompt: String): List<NativeImage.Out.Bytes> = try {
        generateOnce(t.s, t.plan, prompt)
    } catch (e: IOException) {
        if (ImageCapability.isBoundaryRejection(e.message)) { ImageCapability.markDenied(t.s.baseUrl, t.s.apiKey); throw e }
        val alt = NativeImage.fallback(t.s.baseUrl, t.plan) ?: throw e
        try { generateOnce(t.s, alt, prompt) } catch (e2: IOException) {
            if (ImageCapability.isBoundaryRejection(e2.message)) ImageCapability.markDenied(t.s.baseUrl, t.s.apiKey)
            throw e2
        }
    }

    /** Gera e devolve as imagens já baixadas (bytes + mime). Lança IOException com mensagem segura. */
    private suspend fun generateOnce(rs: Settings, plan: NativeImage.Plan, prompt: String): List<NativeImage.Out.Bytes> = withContext(Dispatchers.IO) {
        val key = ProviderAuth.bearer(KeyPool.current(rs.apiKey))
        val (path, json) = body(plan, prompt)
        val wire = if (plan.kind == NativeImage.Kind.RESPONSES_TOOL) WireProtocol.RESPONSES else WireProtocol.CHAT_COMPLETIONS
        val req = WireCall.auth(wire, Request.Builder().url(url(rs.baseUrl, path)), key)
            .post(json.toString().toRequestBody("application/json".toMediaType())).build()
        val oauthId = ProviderAuth.sentinelId(rs.apiKey)
        val client = http().let { c -> if (oauthId != null) c.newBuilder().authenticator(ProviderAuth.tokens.authenticator(oauthId)).build() else c }
        val text = try {
            client.newCall(req).await().use { r ->
                val b = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw IOException("Provedor respondeu HTTP ${r.code}: ${Redact.text(b.take(300))}")
                b
            }
        } catch (e: IOException) { throw IOException(Redact.text(e.message ?: "falha de rede"), e) }
        val outs = NativeImage.parse(text)
        if (outs.isEmpty()) throw IOException("O provedor não devolveu imagem.")
        outs.mapNotNull { o ->
            when (o) {
                is NativeImage.Out.Bytes -> o
                is NativeImage.Out.Url -> runCatching { download(client, o.url) }.getOrNull()
            }
        }.ifEmpty { throw IOException("Não foi possível baixar a imagem gerada.") }
    }

    private suspend fun download(client: OkHttpClient, url: String): NativeImage.Out.Bytes =
        client.newCall(Request.Builder().url(url).get().build()).await().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val bytes = r.body?.bytes() ?: throw IOException("vazio")
            if (bytes.size > MAX_BYTES) throw IOException("grande demais")
            NativeImage.Out.Bytes(bytes, r.header("Content-Type")?.substringBefore(';')?.takeIf { it.startsWith("image/") } ?: "image/png")
        }
}
