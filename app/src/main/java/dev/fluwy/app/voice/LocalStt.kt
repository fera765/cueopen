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
    const val MODEL = "whisper-tiny"
    /** Release oficial do k2-fsa (open-source). Baixado uma única vez; depois é tudo local. */
    const val MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2"
    /** Nome da pasta dentro do .tar.bz2. */
    const val ARCHIVE_DIR = "sherpa-onnx-whisper-tiny"
    val FILES = listOf("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt")

    fun modelDir(ctx: Context) = File(ctx.filesDir, "stt/$MODEL")
    fun isInstalled(ctx: Context): Boolean = modelDir(ctx).let { d -> FILES.all { File(d, it).isFile } }

    private val lock = Any()
    @Volatile private var rec: OfflineRecognizer? = null

    private fun recognizer(ctx: Context): OfflineRecognizer = synchronized(lock) {
        rec?.let { return it }
        val d = modelDir(ctx)
        val cfg = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(d, "tiny-encoder.int8.onnx").absolutePath,
                    decoder = File(d, "tiny-decoder.int8.onnx").absolutePath,
                    language = "",      // vazio = detecta o idioma (pt/en) automaticamente
                    task = "transcribe",
                ),
                tokens = File(d, "tiny-tokens.txt").absolutePath,
                numThreads = 2, debug = false, provider = "cpu", modelType = "whisper",
            ),
            decodingMethod = "greedy_search",
        )
        OfflineRecognizer(assetManager = null, config = cfg).also { rec = it }
    }

    /** Transcreve amostras PCM float mono a 16 kHz (−1..1). Deve rodar fora da main thread. */
    fun transcribe(ctx: Context, samples: FloatArray): String = synchronized(lock) {
        val r = recognizer(ctx)
        val stream = r.createStream()
        stream.acceptWaveform(samples, sampleRate = 16000)
        r.decode(stream)
        val text = r.getResult(stream).text
        stream.release()
        text.trim()
    }

    fun release() = synchronized(lock) { runCatching { rec?.release() }; rec = null }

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
