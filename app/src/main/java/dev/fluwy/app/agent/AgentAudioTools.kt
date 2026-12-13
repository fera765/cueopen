package dev.fluwy.app.agent

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.proxy.ProxyScope
import dev.fluwy.app.voice.LocalStt
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Ferramenta de áudio do agente geral: transcrever áudio (URL ou arquivo) em texto — 100% no aparelho, sem API. */
internal val AUDIO_TOOLS = setOf("transcribe_audio")

internal suspend fun AgentRunner.audioTools(inv: ToolInvocation): String? = with(inv) {
    if (call.name !in AUDIO_TOOLS) return null
    val src = SecretVault.resolve(sessionId, s("source")).trim()
    if (src.isBlank()) return@with "ERRO: informe 'source' — uma URL http(s) de áudio ou o caminho de um arquivo de áudio."
    transcribeLocally(sessionId, src, s("language").trim())
}

/**
 * Transcrição 100% local (sherpa-onnx no aparelho). Tudo offline após o modelo baixar uma vez:
 *  1) obtém o áudio (baixa a URL no app, ou usa o arquivo do workspace);
 *  2) garante o modelo Whisper tiny (baixa no app, extrai com o tar do sandbox, instala em filesDir/stt);
 *  3) decodifica o áudio para WAV 16 kHz mono com o ffmpeg já instalado no sandbox;
 *  4) reconhece com o OfflineRecognizer do sherpa. Sem Groq/OpenAI/Whisper-API.
 */
private suspend fun AgentRunner.transcribeLocally(sessionId: String, src: String, language: String): String {
    val work = File(sandbox.workspaceFor(sessionId), ".stt").apply { mkdirs() }

    // 1) Áudio de entrada → caminho guest para o ffmpeg.
    val inputGuest: String = try {
        if (src.startsWith("http://") || src.startsWith("https://")) {
            val bytes = downloadInApp(src)
            if (bytes.isEmpty()) return "ERRO: não consegui baixar o áudio da URL."
            val ext = src.substringAfterLast('/').substringBefore('?').substringAfterLast('.', "").ifBlank { "mp3" }
            File(work, "input.$ext").writeBytes(bytes)
            "/root/workspace/.stt/input.$ext"
        } else if (src.startsWith("/root/")) src
        else "/root/workspace/${src.removePrefix("./")}"
    } catch (e: Exception) {
        return "ERRO: não consegui obter o áudio ($src): ${e.message}"
    }

    // 2) Modelo (uma vez).
    if (!LocalStt.isInstalled(ctx)) {
        val prep = ensureLocalModel(sessionId, work)
        if (prep != null) return prep
    }

    // 3) Decodifica para WAV 16 kHz mono com o ffmpeg (já instalado).
    val wavGuest = "/root/workspace/.stt/out.wav"
    val dec = sandbox.exec(
        "ffmpeg -nostdin -loglevel error -y -i \"$inputGuest\" -ar 16000 -ac 1 -f wav \"$wavGuest\" && echo OK",
        timeoutSec = 180, sessionId = sessionId,
    )
    val wavHost = File(work, "out.wav")
    if (!wavHost.isFile || wavHost.length() < 64) {
        val why = dec.output.trim().takeIf { it.isNotBlank() && it != "OK" }?.take(200)
        return "ERRO: não consegui decodificar o áudio${why?.let { " ($it)" } ?: ""}. Verifique se o arquivo/URL é um áudio válido."
    }

    // 4) Reconhecimento local.
    return try {
        val samples = LocalStt.readWavMono16k(wavHost.readBytes())
        if (samples.isEmpty()) return "ERRO: áudio vazio após decodificar."
        val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { LocalStt.transcribe(ctx, samples, language) }
        runCatching { wavHost.delete() }
        if (text.isBlank()) "Transcrição vazia (o áudio pode não ter fala reconhecível)." else "Transcrição (local):\n\n$text"
    } catch (e: Throwable) {
        "ERRO: a transcrição local falhou: ${e.message ?: e.javaClass.simpleName}. O modelo pode não ter instalado corretamente; tente de novo."
    }
}

/** Baixa o modelo (no app, sem passar pela allowlist do sandbox), extrai com o tar do sandbox e instala em filesDir/stt. */
private suspend fun AgentRunner.ensureLocalModel(sessionId: String, work: File): String? {
    val archive = File(work, "model.tar.bz2")
    val bytes = try { downloadInApp(LocalStt.MODEL_URL) } catch (e: Exception) { return "ERRO: não consegui baixar o modelo de voz: ${e.message}" }
    if (bytes.size < 1_000_000) return "ERRO: download do modelo de voz veio incompleto (${bytes.size} bytes). Tente de novo."
    archive.writeBytes(bytes)
    // Extrai com o tar do sandbox (sem rede; tar/bzip2 já estão no Alpine).
    val ex = sandbox.exec(
        "cd /root/workspace/.stt && tar xjf model.tar.bz2 && ls ${LocalStt.ARCHIVE_DIR} && echo OK",
        timeoutSec = 180, sessionId = sessionId,
    )
    if (ex.exitCode != 0) return "ERRO: não consegui extrair o modelo de voz (${ex.output.trim().take(200)})."
    val extracted = File(work, LocalStt.ARCHIVE_DIR)
    val dst = LocalStt.modelDir(ctx).apply { mkdirs() }
    LocalStt.FILES.forEach { name ->
        val f = File(extracted, name)
        if (!f.isFile) return "ERRO: o pacote do modelo não traz $name."
        f.copyTo(File(dst, name), overwrite = true)
    }
    runCatching { archive.delete(); extracted.deleteRecursively() }
    return if (LocalStt.isInstalled(ctx)) null else "ERRO: o modelo de voz não ficou completo após a instalação."
}

/** Download no processo do app (usa o proxy do app; não passa pela allowlist do sandbox). */
private fun AgentRunner.downloadInApp(url: String): ByteArray {
    val base = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(5, TimeUnit.MINUTES)
        .followRedirects(true).followSslRedirects(true).build()
    val client = FluwyApp.instance.proxyHttpClient(ProxyScope.AGENT_API, base)
    client.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
        return r.body?.bytes() ?: ByteArray(0)
    }
}
