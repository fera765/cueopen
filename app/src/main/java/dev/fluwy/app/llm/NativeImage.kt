package dev.fluwy.app.llm

import dev.fluwy.app.data.ProviderModels
import dev.fluwy.app.llm.auth.WireProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.util.Base64

/**
 * Geração de imagem nativa do provedor (puro/testável): decide o caminho pela capacidade do modelo/catálogo e
 * extrai as imagens (base64 ou URL) das respostas dos formatos suportados.
 */
object NativeImage {
    enum class Kind {
        /** POST /images/generations (gpt-image-*, dall-e-*). */
        IMAGES_API,
        /** Responses API com a ferramenta embutida image_generation (ChatGPT/OpenAI). */
        RESPONSES_TOOL,
        /** chat/completions com modalities ["image","text"] (OpenRouter, Gemini compatível). */
        CHAT_MODALITIES,
    }

    data class Plan(val kind: Kind, val model: String)

    sealed class Out {
        class Bytes(val data: ByteArray, val mime: String) : Out()
        data class Url(val url: String) : Out()
    }

    private val IMAGE_MODEL = Regex("(?i)^(?:[\\w.-]+/)?(?:gpt-image|dall-e|chatgpt-image)")
    private val NAMED_IMAGE_OUTPUT = Regex("(?i)(?:-image(?:-preview|-generation)?(?:$|[-:@])|imagen|flux|image-gen)")
    private val RESPONSES_HOSTS = setOf("chatgpt.com", "api.openai.com")
    private val RESPONSES_IMAGE_TOOL = Regex("(?i)^(?:gpt-4o|gpt-4\\.1|gpt-5|o3)")

    const val CHATGPT = "chatgpt.com"; const val OPENAI = "api.openai.com"
    const val DEFAULT_IMAGE_MODEL = "gpt-image-1"; const val DEFAULT_CHATGPT = "gpt-5"

    /** Plano B se o 1º caminho falhar: na OpenAI com chave, Responses → Images API (gpt-image-1). */
    fun fallback(baseUrl: String, failed: Plan): Plan? =
        if (host(baseUrl) == OPENAI && failed.kind == Kind.RESPONSES_TOOL) Plan(Kind.IMAGES_API, DEFAULT_IMAGE_MODEL) else null

    private fun host(baseUrl: String) = runCatching { URI(baseUrl.trim()).host?.lowercase() }.getOrNull().orEmpty()

    /** Caminho nativo: o modelo ativo primeiro; senão um modelo de imagem do catálogo do mesmo provedor; null = sem suporte. */
    fun route(baseUrl: String, wire: WireProtocol, active: String, catalog: List<ProviderModels.Model>): Plan? {
        val id = active.trim()
        val h = host(baseUrl)
        val m = catalog.firstOrNull { it.id == id }
        if (IMAGE_MODEL.containsMatchIn(id) && wire == WireProtocol.CHAT_COMPLETIONS) return Plan(Kind.IMAGES_API, id)
        if (m != null && "image" in m.outputModalities) return Plan(Kind.CHAT_MODALITIES, id)
        // Sign in with ChatGPT (backend Codex): a ferramenta image_generation da Responses API, como o Codex/OpenBot,
        // sem depender do nome do modelo nem de catálogo em cache.
        if (h == CHATGPT) return Plan(Kind.RESPONSES_TOOL, id.ifBlank { DEFAULT_CHATGPT })
        if (wire == WireProtocol.RESPONSES && h in RESPONSES_HOSTS && RESPONSES_IMAGE_TOOL.containsMatchIn(id)) return Plan(Kind.RESPONSES_TOOL, id)
        if (wire == WireProtocol.ANTHROPIC_MESSAGES) return null
        // Chave de API OpenAI: /v1/images/generations com gpt-image (catálogo se houver; senão o padrão), mesmo sem cache.
        if (h == OPENAI) return Plan(Kind.IMAGES_API, if (IMAGE_MODEL.containsMatchIn(id)) id
            else catalog.map { it.id }.filter { IMAGE_MODEL.containsMatchIn(it) && !it.contains("mini", true) && !it.contains("dall-e", true) }.maxOrNull() ?: DEFAULT_IMAGE_MODEL)
        if (wire == WireProtocol.CHAT_COMPLETIONS && m == null && NAMED_IMAGE_OUTPUT.containsMatchIn(id)) return Plan(Kind.CHAT_MODALITIES, id)
        if (wire != WireProtocol.CHAT_COMPLETIONS) return null
        catalog.firstOrNull { IMAGE_MODEL.containsMatchIn(it.id) && !it.id.contains("mini", true) }
            ?.let { return Plan(Kind.IMAGES_API, it.id) }
        catalog.firstOrNull { "image" in it.outputModalities }?.let { return Plan(Kind.CHAT_MODALITIES, it.id) }
        return null
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Imagens de qualquer resposta suportada (JSON único ou stream SSE da Responses API). */
    fun parse(body: String): List<Out> {
        val trimmed = body.trim()
        val roots: List<JsonElement> = if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            listOfNotNull(runCatching { json.parseToJsonElement(trimmed) }.getOrNull())
        } else trimmed.lineSequence().map { it.trim() }.filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }.filter { it.startsWith("{") }
            .mapNotNull { runCatching { json.parseToJsonElement(it) }.getOrNull() }.toList()
        val out = mutableListOf<Out>()
        roots.forEach { collect(it, out) }
        return dedupe(out)
    }

    private fun dedupe(list: List<Out>): List<Out> {
        val seen = HashSet<String>()
        return list.filter { o -> seen.add(if (o is Out.Url) o.url else (o as Out.Bytes).data.contentHashCode().toString() + ":" + o.data.size) }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    private fun collect(e: JsonElement, out: MutableList<Out>) {
        when (e) {
            is JsonArray -> e.forEach { collect(it, out) }
            is JsonObject -> {
                // Images API: data[].b64_json / data[].url
                e.str("b64_json")?.let { b64(it, "image/png")?.let(out::add) }
                // Responses: item {type:image_generation_call, result:<base64>}
                if (e.str("type") == "image_generation_call") e.str("result")?.let { b64(it, "image/" + (e.str("output_format") ?: "png"))?.let(out::add) }
                // Gemini nativo: parts[].inline_data / inlineData {mime_type, data}
                ((e["inline_data"] ?: e["inlineData"]) as? JsonObject)?.let { d ->
                    val mime = d.str("mime_type") ?: d.str("mimeType") ?: "image/png"
                    if (mime.startsWith("image/")) d.str("data")?.let { b64(it, mime)?.let(out::add) }
                }
                // chat/completions (OpenRouter): message.images[].image_url.url ou partes image_url
                (e["image_url"])?.let { iu -> ((iu as? JsonObject)?.str("url") ?: (iu as? JsonPrimitive)?.contentOrNull)?.let { url(it)?.let(out::add) } }
                if (e.containsKey("b64_json").not() && e.str("type") == null && e.keys.contains("url") && e.keys.size <= 3) e.str("url")?.let { url(it)?.let(out::add) }
                e.forEach { (k, v) -> if (k !in setOf("b64_json", "result", "inline_data", "inlineData", "image_url", "url") && (v is JsonObject || v is JsonArray)) collect(v, out) }
            }
            else -> Unit
        }
    }

    private fun url(u: String): Out? {
        val t = u.trim()
        if (t.startsWith("data:image/", true)) {
            val mime = t.substringAfter("data:").substringBefore(';')
            return b64(t.substringAfter("base64,", ""), mime)
        }
        return if (t.startsWith("https://")) Out.Url(t) else null
    }

    fun b64(data: String, mime: String): Out.Bytes? {
        val bytes = runCatching { Base64.getMimeDecoder().decode(data.trim()) }.getOrNull() ?: return null
        return if (bytes.size < 16) null else Out.Bytes(bytes, mime.lowercase())
    }

    fun extension(mime: String) = when (mime.substringAfter('/').lowercase()) { "jpeg", "jpg" -> "jpg"; "webp" -> "webp"; "gif" -> "gif"; else -> "png" }
}
