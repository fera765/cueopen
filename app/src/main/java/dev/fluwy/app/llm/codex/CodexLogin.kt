package dev.fluwy.app.llm.codex

/**
 * Máquina de estados do login por código do Codex (account/login/start {type:chatgptDeviceCode} →
 * o usuário aprova no navegador → account/login/completed). Os tokens ficam só com o Codex (CODEX_HOME no Linux
 * do app); o Fluwy nunca os lê. Pura (JVM).
 */
sealed class CodexLoginState {
    data object NotInstalled : CodexLoginState()
    data class Installing(val progress: String) : CodexLoginState()
    data object LoggedOut : CodexLoginState()
    data object Starting : CodexLoginState()
    data class AwaitingUser(val loginId: String, val url: String, val code: String) : CodexLoginState()
    data class LoggedIn(val email: String?, val plan: String?) : CodexLoginState()
    data class Failed(val message: String) : CodexLoginState()

    sealed class Event {
        data object Installed : Event()
        data class InstallProgress(val text: String) : Event()
        data object StartRequested : Event()
        data class CodeIssued(val code: CodexProtocol.DeviceCode) : Event()
        data class Completed(val loginId: String?, val success: Boolean, val error: String?) : Event()
        data class AccountRead(val account: CodexProtocol.Account?) : Event()
        data object Cancelled : Event()
        data class Error(val message: String) : Event()
    }

    fun on(e: Event): CodexLoginState = when (e) {
        is Event.InstallProgress -> Installing(e.text)
        Event.Installed -> if (this is LoggedIn) this else LoggedOut
        Event.StartRequested -> if (this is NotInstalled || this is Installing) this else Starting
        is Event.CodeIssued -> if (this is Starting) AwaitingUser(e.code.loginId, e.code.url, e.code.code) else this
        is Event.Completed -> when {
            this !is AwaitingUser && this !is Starting -> this
            this is AwaitingUser && e.loginId != null && e.loginId != loginId -> this // outro login antigo
            e.success -> LoggedIn(null, null)
            else -> Failed(e.error ?: "Login não concluído.")
        }
        is Event.AccountRead -> e.account?.let { LoggedIn(it.email, it.plan) } ?: if (this is AwaitingUser || this is Starting) this else LoggedOut
        Event.Cancelled -> if (this is AwaitingUser || this is Starting) LoggedOut else this
        is Event.Error -> Failed(e.message)
    }
}
