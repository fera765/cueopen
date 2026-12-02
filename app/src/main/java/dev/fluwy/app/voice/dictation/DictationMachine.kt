package dev.fluwy.app.voice.dictation

/**
 * Máquina de estados pura de UMA gravação do ditado (testável na JVM). O motor ([DictationEngine]) só executa os
 * [Cmd] que ela devolve. Regras: uma tentativa de escuta por vez; cada tentativa termina em exatamente um
 * onResults/onError (callbacks repetidos ou atrasados são ignorados); o reinício só acontece depois desse fim,
 * com atraso (reiniciar cedo demais gera ERROR_RECOGNIZER_BUSY/ERROR_CLIENT no reconhecedor do Google);
 * o parcial em curso é salvo como segmento se a tentativa terminar em erro, sem duplicar no onResults.
 */
class DictationMachine(private val now: () -> Long, private val onDevice: () -> Boolean = { false }) {
    enum class Phase { IDLE, LISTENING, WAITING, STOPPED }

    sealed class Cmd {
        data class Partial(val text: String) : Cmd()
        data class Segment(val text: String) : Cmd()
        /** Abre a próxima escuta após [delayMs]; [recreate] = destruir e criar o reconhecedor antes. */
        data class Listen(val delayMs: Long, val recreate: Boolean = false, val useSystem: Boolean = false) : Cmd()
        /** Cancela a escuta atual (sem destruir) — usado antes de esperar o BUSY passar. */
        data object CancelCurrent : Cmd()
        data class Stop(val message: String) : Cmd()
        data class Log(val code: Int, val action: String) : Cmd()
    }

    var phase = Phase.IDLE; private set
    /** Tentativa atual; callbacks de tentativas anteriores são descartados pelo motor via [attempt]. */
    var attempt = 0; private set
    private var partial = ""
    private var errorsInRow = 0
    private var lastHeardAt = 0L

    fun start(): List<Cmd> {
        phase = Phase.WAITING; errorsInRow = 0; partial = ""; lastHeardAt = now()
        return listOf(Cmd.Listen(0, recreate = true))
    }

    /** O motor chamou startListening: nova tentativa. */
    fun listening(): Int {
        attempt++; partial = ""; phase = Phase.LISTENING
        return attempt
    }

    fun cancel() { phase = Phase.STOPPED; attempt++ }

    private fun live(a: Int) = phase == Phase.LISTENING && a == attempt

    fun onSpeech(a: Int) { if (live(a)) lastHeardAt = now() }

    fun onPartial(a: Int, text: String): List<Cmd> {
        val t = text.trim()
        if (!live(a) || t.isEmpty() || t == partial) return emptyList()
        partial = t; lastHeardAt = now()
        return listOf(Cmd.Partial(t))
    }

    fun onResults(a: Int, text: String): List<Cmd> {
        if (!live(a)) return emptyList()
        phase = Phase.WAITING; errorsInRow = 0
        val t = text.trim().ifEmpty { partial }
        partial = ""
        val out = mutableListOf<Cmd>()
        if (t.isNotEmpty()) { lastHeardAt = now(); out += Cmd.Segment(t) }
        out += Cmd.Listen(RESTART_AFTER_RESULTS_MS)
        return out
    }

    fun onError(a: Int, code: Int): List<Cmd> {
        if (!live(a)) return emptyList()
        phase = Phase.WAITING
        val out = mutableListOf<Cmd>()
        if (partial.isNotEmpty()) { out += Cmd.Segment(partial); partial = "" }
        val action = DictationErrors.decide(code, onDevice(), errorsInRow, now() - lastHeardAt)
        if (code != DictationErrors.NO_MATCH && code != DictationErrors.SPEECH_TIMEOUT) out += Cmd.Log(code, action::class.simpleName.orEmpty())
        when (action) {
            DictationErrors.Action.Restart -> out += Cmd.Listen(RESTART_AFTER_SILENCE_MS)
            is DictationErrors.Action.Recreate -> {
                errorsInRow++
                if (code == DictationErrors.BUSY) out += Cmd.CancelCurrent
                // BUSY/CLIENT na 1ª vez: o mesmo reconhecedor costuma voltar após esperar; só recria se repetir.
                out += Cmd.Listen(action.delayMs, recreate = errorsInRow > 1)
            }
            DictationErrors.Action.UseSystem -> out += Cmd.Listen(RESTART_AFTER_SILENCE_MS, recreate = true, useSystem = true)
            is DictationErrors.Action.Stop -> { phase = Phase.STOPPED; out += Cmd.Stop(action.message) }
        }
        return out
    }

    companion object {
        const val RESTART_AFTER_RESULTS_MS = 250L
        const val RESTART_AFTER_SILENCE_MS = 400L
    }
}
