package dev.fluwy.app.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File

/**
 * Reconhecimento de fala 100% no aparelho (sem nenhuma API externa), usando o sherpa-onnx que o app já embarca para
 * a voz. Modelo Whisper tiny multilíngue (pt+en), baixado UMA vez e guardado em filesDir/stt; depois roda offline.
 *
 * O download/extração do modelo e a decodificação do áudio para PCM 16 kHz mono são feitos pelo sandbox (wget/tar/
 * ffmpeg já instalados) em [dev.fluwy.app.agent.AudioTranscription]; aqui ficam só o modelo e a inferência.
 */
object LocalStt {
    // Whisper BASE (multilíngue): testado contra tiny/small em pt e en — tiny falha em português ("português do
    // Brasil" sai "ponto de ex-du"), base corrige; small é melhor ainda mas pesa 359MB e é mais lento no celular.
    // base int8 ≈ 153MB é o melhor custo/benefício para mobile.
    const val MODEL = "whisper-base"
    private const val PREFIX = "base"
    /** Release oficial do k2-fsa (open-source). Baixado uma única vez; depois é tudo local. */
    const val MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2"
    /** Nome da pasta dentro do .tar.bz2. */
    const val ARCHIVE_DIR = "sherpa-onnx-whisper-base"
    val FILES = listOf("$PREFIX-encoder.int8.onnx", "$PREFIX-decoder.int8.onnx", "$PREFIX-tokens.txt")

    /** Whisper só processa ~30s por vez; dividimos em janelas de 28s e juntamos (senão áudio longo é truncado). */
    private const val CHUNK_SEC = 28
    private const val SAMPLE_RATE = 16000

    fun modelDir(ctx: Context) = File(ctx.filesDir, "stt/$MODEL")
    fun isInstalled(ctx: Context): Boolean = modelDir(ctx).let { d -> FILES.all { File(d, it).isFile } }

    private val lock = Any()
    // Um reconhecedor por idioma (vazio = detecção automática). Trocar idioma é raro, então cachear é barato.
    private val recs = HashMap<String, OfflineRecognizer>()

    private fun recognizer(ctx: Context, language: String): OfflineRecognizer = synchronized(lock) {
        recs[language]?.let { return it }
        val d = modelDir(ctx)
        val cfg = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(d, "$PREFIX-encoder.int8.onnx").absolutePath,
                    decoder = File(d, "$PREFIX-decoder.int8.onnx").absolutePath,
                    language = language,   // "pt"/"en" melhora a precisão; vazio = detecta sozinho
                    task = "transcribe",
                ),
                tokens = File(d, "$PREFIX-tokens.txt").absolutePath,
                numThreads = 2, debug = false, provider = "cpu", modelType = "whisper",
            ),
            decodingMethod = "greedy_search",
        )
        OfflineRecognizer(assetManager = null, config = cfg).also { recs[language] = it }
    }

    private fun recognizeOne(r: OfflineRecognizer, samples: FloatArray): String {
        val stream = r.createStream()
        stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
        r.decode(stream)
        val text = r.getResult(stream).text
        stream.release()
        return text.trim()
    }

    /**
     * Transcreve amostras PCM float mono a 16 kHz (−1..1), em janelas de 28s para não truncar áudio longo.
     * [language] em ISO-639-1 ("pt", "en") melhora a precisão; vazio detecta automaticamente. Fora da main thread.
     */
    fun transcribe(ctx: Context, samples: FloatArray, language: String = ""): String = synchronized(lock) {
        val r = recognizer(ctx, language.trim().lowercase())
        if (samples.size <= CHUNK_SEC * SAMPLE_RATE) return recognizeOne(r, samples)
        val win = CHUNK_SEC * SAMPLE_RATE
        val out = StringBuilder()
        var i = 0
        while (i < samples.size) {
            val end = minOf(i + win, samples.size)
            if (end - i < (0.3 * SAMPLE_RATE)) break
            val part = recognizeOne(r, samples.copyOfRange(i, end))
            if (part.isNotBlank()) { if (out.isNotEmpty()) out.append(' '); out.append(part) }
            i += win
        }
        out.toString().trim()
    }

    fun release() = synchronized(lock) { recs.values.forEach { runCatching { it.release() } }; recs.clear() }

    /** Lê um WAV PCM 16-bit mono (como o ffmpeg gera com -ar 16000 -ac 1) em amostras float. */
    fun readWavMono16k(bytes: ByteArray): FloatArray {
        if (bytes.size < 44) return FloatArray(0)
        // Acha o chunk "data" (pula o cabeçalho RIFF/fmt, que pode variar de tamanho).
        var pos = 12
        var dataOff = 44; var dataLen = bytes.size - 44
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val sz = le32(bytes, pos + 4)
            if (id == "data") { dataOff = pos + 8; dataLen = minOf(sz, bytes.size - dataOff); break }
            pos += 8 + sz + (sz and 1)
        }
        val n = dataLen / 2
        val out = FloatArray(n)
        var j = dataOff
        for (i in 0 until n) {
            val s = (bytes[j].toInt() and 0xFF) or (bytes[j + 1].toInt() shl 8)
            out[i] = s.toShort() / 32768f
            j += 2
        }
        return out
    }

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
}
