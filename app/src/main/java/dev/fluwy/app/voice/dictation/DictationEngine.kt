package dev.fluwy.app.voice.dictation

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dev.fluwy.app.assistant.SpeechRecognizers
import dev.fluwy.app.diag.ErrorLog

/**
 * Motor do ditado: SpeechRecognizer contínuo. Prefere o reconhecedor on-device (Android 13+, sem rede, menor
 * latência) e cai para o reconhecedor do sistema se ele não existir ou falhar. A cada fim de segmento (pausa
 * na fala) entrega o texto final e reinicia a escuta, sem perder nada. Callbacks vêm na main thread.
 * O microfone é do reconhecedor: [cancel] o libera na hora. Logs só com códigos, nunca áudio ou texto.
 */
class DictationEngine(private val ctx: Context, private val cb: Callbacks) {
    interface Callbacks {
        fun onPartial(text: String)
        fun onSegment(text: String)
        /** Nível 0..1 para a onda. */
        fun onLevel(level: Float)
        /** Parou sozinho (erro/silêncio); o texto já entregue continua valendo. */
        fun onStopped(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onDevice = false
    private var onDeviceFailed = false
    private var gen = 0
    private var errorsInRow = 0
    private var lastPartial = ""
    private var lastHeardAt = 0L
    private var lang = "pt-BR"

    val available: Boolean get() = onDeviceAvailable() || SpeechRecognizer.isRecognitionAvailable(ctx)

    fun start(language: String) {
        cancel()
        lang = language; errorsInRow = 0; lastPartial = ""; lastHeardAt = SystemClock.elapsedRealtime()
        if (!create()) { cb.onStopped("O reconhecimento de voz não está disponível neste aparelho."); return }
        listen()
    }

    /** Para já e libera o microfone; callbacks pendentes desta gravação são ignorados. */
    fun cancel() {
        gen++
        main.removeCallbacksAndMessages(null)
        recognizer?.let { r -> runCatching { r.cancel() }; runCatching { r.destroy() } }
        recognizer = null
    }

    private fun onDeviceAvailable() =
        !onDeviceFailed && Build.VERSION.SDK_INT >= 33 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) }.getOrDefault(false)

    private fun create(): Boolean {
        recognizer?.let { r -> runCatching { r.destroy() } }
        recognizer = null
        if (onDeviceAvailable()) {
            recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) }.getOrNull()
            onDevice = recognizer != null
        }
        if (recognizer == null && SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onDevice = false
            recognizer = runCatching { SpeechRecognizers.create(ctx) }.getOrNull()
        }
        return recognizer != null
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        // Pausas curtas não devem fechar o segmento (os provedores podem ignorar; o reinício contínuo cobre).
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_500L)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10_000L)
        // Android 13+: pontuação/capitalização do próprio reconhecedor, priorizando qualidade.
        .putExtra("android.speech.extra.ENABLE_FORMATTING", "quality")

    private fun listen() {
        val r = recognizer ?: return
        val token = ++gen
        lastPartial = ""
        r.setRecognitionListener(Listener(token))
        runCatching { r.startListening(intent()) }.onFailure {
            ErrorLog.log("ditado", it, "startListening (${engineName()})")
            handleError(token, DictationErrors.CLIENT)
        }
    }

    private fun engineName() = if (onDevice) "on-device" else "sistema"

    private fun flushPartial() {
        if (lastPartial.isNotBlank()) cb.onSegment(lastPartial)
        lastPartial = ""
    }

    private fun handleError(token: Int, code: Int) {
        if (token != gen) return
        flushPartial()
        val idle = SystemClock.elapsedRealtime() - lastHeardAt
        val action = DictationErrors.decide(code, onDevice, errorsInRow, idle)
        if (code != DictationErrors.NO_MATCH && code != DictationErrors.SPEECH_TIMEOUT) {
            ErrorLog.log("ditado", "erro $code motor=${engineName()} tentativa=${errorsInRow + 1} ação=${action::class.simpleName}")
        }
        when (action) {
            DictationErrors.Action.Restart -> main.postDelayed({ if (token == gen) listen() }, 60)
            is DictationErrors.Action.Recreate -> {
                errorsInRow++
                runCatching { recognizer?.cancel() }
                main.postDelayed({ if (token == gen) { if (create()) listen() else stopWith("Reconhecimento de voz indisponível.") } }, action.delayMs)
            }
            DictationErrors.Action.UseSystem -> {
                onDeviceFailed = true
                main.post { if (token == gen) { if (create()) listen() else stopWith("Reconhecimento de voz indisponível.") } }
            }
            is DictationErrors.Action.Stop -> stopWith(action.message)
        }
    }

    private fun stopWith(message: String) { cancel(); cb.onStopped(message) }

    private inner class Listener(private val token: Int) : RecognitionListener {
        private fun live() = token == gen
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() { if (live()) lastHeardAt = SystemClock.elapsedRealtime() }
        override fun onRmsChanged(rmsdB: Float) { if (live()) cb.onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) = handleError(token, error)
        override fun onPartialResults(partialResults: Bundle?) {
            if (!live()) return
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty() && text != lastPartial) {
                lastPartial = text; lastHeardAt = SystemClock.elapsedRealtime(); cb.onPartial(text)
            }
        }
        override fun onResults(results: Bundle?) {
            if (!live()) return
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            errorsInRow = 0
            if (text.isNotEmpty()) { lastPartial = ""; lastHeardAt = SystemClock.elapsedRealtime(); cb.onSegment(text) } else flushPartial()
            // Reconhecimento contínuo: reabre a escuta para o próximo trecho.
            main.postDelayed({ if (token == gen) listen() }, 60)
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
