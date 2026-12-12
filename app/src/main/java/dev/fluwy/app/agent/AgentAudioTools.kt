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

    suspend fun transcribe(s: Settings, bytes: ByteArray, name: String, language: String): String {
        val base = s.baseUrl.trim().trimEnd('/')
        val key = s.apiKey
        if (base.isBlank()) return "ERRO: configure o provedor/Base URL nas Configurações para transcrever."
        if (key.isBlank()) return "ERRO: configure a chave do modelo nas Configurações para transcrever."
        val model = s.sttModel.ifBlank { "whisper-1" }
        val fileName = name.ifBlank { "audio" }.let { if (it.contains('.')) it else "$it.mp3" }

        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody(mimeFor(fileName).toMediaType()))
            .addFormDataPart("model", model)
            .apply { if (language.isNotBlank()) addFormDataPart("language", language) }
            .build()
        val req = Request.Builder().url("$base/audio/transcriptions")
            .addHeader("Authorization", "Bearer $key").post(body).build()
        val client = FluwyApp.instance.proxyHttpClient(ProxyScope.AGENT_API,
            OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(5, TimeUnit.MINUTES).build())

        return runCatching {
            client.newCall(req).execute().use { r ->
                val raw = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    val hint = if (r.code == 404 || r.code == 400 || r.code == 405)
                        " Este provedor pode não oferecer transcrição de áudio; use um provedor com Whisper (ex.: OpenAI com \"whisper-1\" ou Groq com \"whisper-large-v3\") e ajuste o modelo de transcrição nas Configurações." else ""
                    "ERRO: transcrição falhou (HTTP ${r.code}).$hint${if (raw.isNotBlank()) " Detalhe: ${raw.take(300)}" else ""}"
                } else {
                    val text = parse(raw)
                    if (text.isBlank()) "ERRO: transcrição vazia." else "Transcrição ($model):\n\n$text"
                }
            }
        }.getOrElse { "ERRO: transcrição falhou: ${it.message}" }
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
