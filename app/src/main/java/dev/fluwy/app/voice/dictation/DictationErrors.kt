package dev.fluwy.app.voice.dictation

/** Decide o que fazer com cada erro do SpeechRecognizer sem perder o texto já reconhecido (puro/testável). */
object DictationErrors {
    // Códigos de android.speech.SpeechRecognizer (copiados para a lógica rodar na JVM).
    const val NETWORK_TIMEOUT = 1; const val NETWORK = 2; const val AUDIO = 3; const val SERVER = 4; const val CLIENT = 5
    const val SPEECH_TIMEOUT = 6; const val NO_MATCH = 7; const val BUSY = 8; const val PERMISSIONS = 9
    const val LANGUAGE_NOT_SUPPORTED = 12; const val LANGUAGE_UNAVAILABLE = 13

    const val MAX_RETRIES = 3
    /** Silêncio total por este tempo pausa sozinho (o texto vai para a textarea). */
    const val IDLE_PAUSE_MS = 30_000L

    sealed class Action {
        /** Silêncio/sem fala: só reinicia a escuta. */
        data object Restart : Action()
        /** Recria o reconhecedor e reinicia após [delayMs]. */
        data class Recreate(val delayMs: Long) : Action()
        /** O motor on-device falhou: passa para o reconhecedor do sistema. */
        data object UseSystem : Action()
        /** Para (o texto já reconhecido vai para a textarea) com [message] ao usuário. */
        data class Stop(val message: String) : Action()
    }

    fun decide(code: Int, onDevice: Boolean, errorsInRow: Int, idleMs: Long): Action = when {
        code == PERMISSIONS -> Action.Stop("Permita o acesso ao microfone nas configurações.")
        code == AUDIO -> Action.Stop("O microfone está indisponível (outro app pode estar usando).")
        code == NO_MATCH || code == SPEECH_TIMEOUT ->
            if (idleMs >= IDLE_PAUSE_MS) Action.Stop("Pausado por silêncio.") else Action.Restart
        onDevice && code in setOf(LANGUAGE_NOT_SUPPORTED, LANGUAGE_UNAVAILABLE, CLIENT, SERVER, NETWORK, NETWORK_TIMEOUT) -> Action.UseSystem
        errorsInRow >= MAX_RETRIES -> Action.Stop(
            if (code == NETWORK || code == NETWORK_TIMEOUT || code == SERVER) "Sem conexão para o reconhecimento de voz."
            else if (code == BUSY) "O reconhecedor de voz está ocupado. Tente novamente." else "Falha no reconhecimento de voz (código $code)."
        )
        else -> Action.Recreate(if (code == BUSY) 800L * (errorsInRow + 1) else 500L * (errorsInRow + 1))
    }
}
