package dev.fluwy.app.agent

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.Settings
import dev.fluwy.app.proxy.ProxyScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Ferramenta de áudio do agente geral: transcrever áudio (URL ou arquivo) em texto. */
internal val AUDIO_TOOLS = setOf("transcribe_audio")

internal suspend fun AgentRunner.audioTools(inv: ToolInvocation): String? = with(inv) {
    if (call.name !in AUDIO_TOOLS) return null
    val src = SecretVault.resolve(sessionId, s("source")).trim()
    if (src.isBlank()) return@with "ERRO: informe 'source' — uma URL http(s) de áudio ou o caminho de um arquivo de áudio."
    val lang = s("language").trim()

    val (bytes, name) = try {
        loadAudio(sessionId, src)
    } catch (e: Exception) {
        return@with "ERRO: não consegui obter o áudio ($src): ${e.message}"
    }
    if (bytes.isEmpty()) return@with "ERRO: áudio vazio ou não encontrado: $src"
    if (bytes.size > 25 * 1024 * 1024) return@with "ERRO: áudio acima de 25 MB; corte em trechos menores e transcreva por partes."

    AudioTranscription.transcribe(store.settings, bytes, name, lang)
}

/** Obtém os bytes do áudio: baixa de uma URL http(s) ou lê um arquivo do sandbox da sessão. */
private fun AgentRunner.loadAudio(sessionId: String, src: String): Pair<ByteArray, String> {
    if (src.startsWith("http://") || src.startsWith("https://")) {
        val base = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(3, TimeUnit.MINUTES).build()
        val client = FluwyApp.instance.proxyHttpClient(ProxyScope.AGENT_API, base)
        client.newCall(Request.Builder().url(src).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            val b = r.body?.bytes() ?: ByteArray(0)
            return b to src.substringAfterLast('/').substringBefore('?').ifBlank { "audio" }
        }
    }
    val f = sandbox.hostFile(src, sessionId)
    if (!f.isFile) throw IllegalStateException("arquivo não existe no workspace")
    return f.readBytes() to f.name
}

/** Transcrição via endpoint OpenAI-compatível `/audio/transcriptions` do provedor ativo. */
internal object AudioTranscription {
    private val json = Json { ignoreUnknownKeys = true }

    /** Um destino de transcrição (endpoint OpenAI-compatível): base, chave e modelo Whisper. */
    private data class Stt(val base: String, val key: String, val model: String)

    /**
     * Destinos de transcrição, em ordem: o provedor ativo (se tiver chave) e, automaticamente, qualquer provedor com
     * Whisper que o usuário já tenha configurado (Groq → whisper-large-v3, OpenAI → whisper-1). Assim a transcrição
     * "só funciona" sem instalar nada nem configurar à mão, desde que exista um provedor com Whisper.
     */
    private fun candidates(s: Settings): List<Stt> {
        val out = LinkedHashMap<String, Stt>()
        if (s.apiKey.isNotBlank() && s.baseUrl.isNotBlank())
            out[s.baseUrl.trim().trimEnd('/')] = Stt(s.baseUrl.trim().trimEnd('/'), s.apiKey, s.sttModel.ifBlank { "whisper-1" })
        fun addSaved(id: String, model: String) {
            val key = s.savedProviders[id]?.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return
            val base = (dev.fluwy.app.llm.ProviderCatalog.byId(id)?.baseUrl ?: return).trimEnd('/')
            out.putIfAbsent(base, Stt(base, key, model))
        }
        addSaved("groq", "whisper-large-v3")
        addSaved("chatgpt", "whisper-1")
        return out.values.toList()
    }

    suspend fun transcribe(s: Settings, bytes: ByteArray, name: String, language: String): String {
        val targets = candidates(s)
        if (targets.isEmpty()) return "ERRO: configure um provedor com chave nas Configurações para transcrever."
        val fileName = name.ifBlank { "audio" }.let { if (it.contains('.')) it else "$it.mp3" }
        val client = FluwyApp.instance.proxyHttpClient(ProxyScope.AGENT_API,
            OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(5, TimeUnit.MINUTES).build())
        var lastErr = ""
        for (t in targets) {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", fileName, bytes.toRequestBody(mimeFor(fileName).toMediaType()))
                .addFormDataPart("model", t.model)
                .apply { if (language.isNotBlank()) addFormDataPart("language", language) }
                .build()
            val req = Request.Builder().url("${t.base}/audio/transcriptions")
                .addHeader("Authorization", "Bearer ${t.key}").post(body).build()
            val r = runCatching {
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) parse(raw).let { if (it.isBlank()) null else "Transcrição (${t.model}):\n\n$it" }
                    else { lastErr = "HTTP ${resp.code}${if (raw.isNotBlank()) " — ${raw.take(200)}" else ""}"; null }
                }
            }.getOrElse { lastErr = it.message ?: it.javaClass.simpleName; null }
            if (r != null) return r  // primeiro destino que transcrever vence
        }
        return "ERRO: transcrição falhou em todos os provedores com Whisper configurados ($lastErr). " +
            "Configure um provedor com Whisper (Groq grátis com \"whisper-large-v3\", ou OpenAI com \"whisper-1\") nas Configurações; " +
            "NÃO instale faster-whisper/ffmpeg localmente para isso."
    }

    /** Resposta pode ser JSON {"text": "..."} ou texto puro. */
    private fun parse(raw: String): String {
        val t = raw.trim()
        if (t.startsWith("{")) runCatching {
            json.parseToJsonElement(t).jsonObject["text"]?.jsonPrimitive?.content
        }.getOrNull()?.let { return it.trim() }
        return t
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"; "m4a", "mp4" -> "audio/mp4"; "wav" -> "audio/wav"
        "ogg", "oga" -> "audio/ogg"; "flac" -> "audio/flac"; "webm" -> "audio/webm"
        "aac" -> "audio/aac"; "opus" -> "audio/opus"; else -> "application/octet-stream"
    }
}
