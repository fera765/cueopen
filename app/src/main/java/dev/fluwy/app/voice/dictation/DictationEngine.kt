package dev.fluwy.app.voice.dictation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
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
 * Motor do ditado: um único SpeechRecognizer por gravação, sempre na main thread, dirigido pela
 * [DictationMachine]. Prefere o on-device (Android 13+) e cai para o reconhecedor do Google/sistema.
 * Reinícios só depois de onResults/onError, com atraso, e com os sons de sistema silenciados (beep).
 * [cancel] libera o microfone na hora. Logs só com códigos, nunca áudio ou texto.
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
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var recognizer: SpeechRecognizer? = null
    private var onDevice = false
    private var onDeviceFailed = false
    private var machine: DictationMachine? = null
    private var destroyedAt = 0L
    private var lang = "pt-BR"
    private val muted = mutableListOf<Int>()

    val available: Boolean get() = onDeviceAvailable() || SpeechRecognizer.isRecognitionAvailable(ctx)

    fun start(language: String) {
        cancel()
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            cb.onStopped("Permita o acesso ao microfone nas configurações."); return
        }
        lang = language
        val m = DictationMachine({ SystemClock.elapsedRealtime() }, { onDevice })
        machine = m
        // Recém-destruído (pausa→continuar, troca de idioma): o serviço ainda segura o mic; espera para evitar BUSY.
        val wait = (START_GAP_MS - (SystemClock.elapsedRealtime() - destroyedAt)).coerceAtLeast(0)
        run(m, m.start().map { if (it is DictationMachine.Cmd.Listen) it.copy(delayMs = wait) else it }, first = true)
    }

    /** Para já e libera o microfone; callbacks pendentes desta gravação são ignorados. */
    fun cancel() {
        machine?.cancel(); machine = null
        main.removeCallbacksAndMessages(null)
        recognizer?.let { r -> runCatching { r.cancel() }; runCatching { r.destroy() }; destroyedAt = SystemClock.elapsedRealtime() }
        recognizer = null
        unmute()
    }

    private fun onDeviceAvailable() =
        !onDeviceFailed && Build.VERSION.SDK_INT >= 33 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) }.getOrDefault(false)

    private fun create(): Boolean {
        recognizer?.let { r -> runCatching { r.destroy() }; destroyedAt = SystemClock.elapsedRealtime() }
        recognizer = null
        if (onDeviceAvailable()) {
            recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) }.getOrNull()
            onDevice = recognizer != null
        }
        if (recognizer == null && SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onDevice = false
            recognizer = runCatching { SpeechRecognizers.createForDictation(ctx) }.getOrNull()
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
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5_000L)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4_000L)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 15_000L)
        .putExtra("android.speech.extra.ENABLE_FORMATTING", "quality")

    private fun run(m: DictationMachine, cmds: List<DictationMachine.Cmd>, first: Boolean = false) {
        for (c in cmds) when (c) {
            is DictationMachine.Cmd.Partial -> cb.onPartial(c.text)
            is DictationMachine.Cmd.Segment -> cb.onSegment(c.text)
            is DictationMachine.Cmd.Log -> ErrorLog.log("ditado", "erro ${c.code} motor=${if (onDevice) "on-device" else "sistema"} ação=${c.action}")
            DictationMachine.Cmd.CancelCurrent -> runCatching { recognizer?.cancel() }
            is DictationMachine.Cmd.Stop -> { cancel(); cb.onStopped(c.message) }
            is DictationMachine.Cmd.Listen -> {
                if (!first) mute()
                main.postDelayed({ if (machine === m) listen(m, c) }, c.delayMs)
            }
        }
    }

    private fun listen(m: DictationMachine, c: DictationMachine.Cmd.Listen) {
        if (c.useSystem) onDeviceFailed = true
        if ((c.recreate || recognizer == null) && !create()) { cancel(); cb.onStopped("Reconhecimento de voz indisponível."); return }
        val r = recognizer ?: return
        val a = m.listening()
        r.setRecognitionListener(Listener(m, a))
        runCatching { r.startListening(intent()) }.onFailure {
            ErrorLog.log("ditado", it, "startListening")
            run(m, m.onError(a, DictationErrors.CLIENT))
        }
    }

    // Beep de reinício: silencia sons de notificação/sistema enquanto a escuta reabre; volta após ficar pronta.
    private fun mute() {
        val am = audio ?: return
        for (s in listOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_MUSIC)) {
            if (s in muted || runCatching { am.isStreamMute(s) }.getOrDefault(true)) continue
            if (runCatching { am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0) }.isSuccess) muted += s
        }
    }

    private fun unmute() {
        val am = audio ?: return
        muted.forEach { s -> runCatching { am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0) } }
        muted.clear()
    }

    private inner class Listener(private val m: DictationMachine, private val a: Int) : RecognitionListener {
        private fun live() = machine === m
        override fun onReadyForSpeech(params: Bundle?) { if (live()) main.postDelayed({ if (machine === m && m.attempt == a) unmute() }, 500) }
        override fun onBeginningOfSpeech() { if (live()) m.onSpeech(a) }
        override fun onRmsChanged(rmsdB: Float) { if (live() && m.attempt == a) cb.onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) { if (live()) run(m, m.onError(a, error)) }
        override fun onPartialResults(partialResults: Bundle?) { if (live()) run(m, m.onPartial(a, first(partialResults))) }
        override fun onResults(results: Bundle?) { if (live()) run(m, m.onResults(a, first(results))) }
        override fun onEvent(eventType: Int, params: Bundle?) {}
        private fun first(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
    }

    private companion object { const val START_GAP_MS = 400L }
}
