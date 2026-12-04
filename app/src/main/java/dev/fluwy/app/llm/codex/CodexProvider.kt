package dev.fluwy.app.llm.codex

import dev.fluwy.app.data.ProviderModels
import dev.fluwy.app.diag.ErrorLog
import dev.fluwy.app.llm.CredentialGate
import dev.fluwy.app.llm.ModelAvailability
import dev.fluwy.app.llm.codex.CodexProtocol.o
import dev.fluwy.app.llm.codex.CodexProtocol.s
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Provedor "ChatGPT (Codex)": login, uso/limites e modelos vêm do Codex App Server oficial. O Fluwy guarda só
 * o marcador [KEY] nas configurações; tokens ficam em CODEX_HOME, sob controle do Codex.
 */
object CodexProvider {
    const val BASE_URL = "codex://app-server"
    const val KEY = "codex:local"

    fun isCodex(baseUrl: String) = baseUrl.trim().startsWith("codex://")

    private val _state = MutableStateFlow<CodexLoginState>(CodexLoginState.LoggedOut)
    val state: StateFlow<CodexLoginState> = _state
    private val _limits = MutableStateFlow<CodexProtocol.Limits?>(null)
    val limits: StateFlow<CodexProtocol.Limits?> = _limits

    private fun on(e: CodexLoginState.Event) { _state.value = _state.value.on(e) }

    /** Estado atual: instalação → conta. */
    suspend fun refresh() {
        CodexBridge.wire()
        if (!CodexInstaller.installed()) { _state.value = CodexLoginState.NotInstalled; return }
        if (_state.value is CodexLoginState.NotInstalled || _state.value is CodexLoginState.Installing) on(CodexLoginState.Event.Installed)
        runCatching { CodexAppServer.request("account/read", buildJsonObject { put("refreshToken", false) }, 20_000) }
            .onSuccess { on(CodexLoginState.Event.AccountRead(CodexProtocol.account(it))) }
            .onFailure { on(CodexLoginState.Event.Error("Codex: ${it.message}")) }
        if (_state.value is CodexLoginState.LoggedIn) runCatching { readLimits() }
    }

    suspend fun install() {
        runCatching { CodexInstaller.install { on(CodexLoginState.Event.InstallProgress(it)) } }
            .onSuccess { on(CodexLoginState.Event.Installed) }
            .onFailure { ErrorLog.log("codex", "instalação falhou: ${it.message}"); on(CodexLoginState.Event.Error(it.message ?: "falha na instalação")) }
    }

    /** Login por código (device code) oficial do Codex: devolve o estado com código e link. */
    suspend fun startLogin() {
        CodexBridge.wire()
        on(CodexLoginState.Event.StartRequested)
        runCatching { CodexAppServer.request("account/login/start", CodexProtocol.deviceLoginParams, 30_000) }
            .onSuccess { r -> CodexProtocol.deviceCode(r)?.let { on(CodexLoginState.Event.CodeIssued(it)) } ?: on(CodexLoginState.Event.Error("O Codex não devolveu código de login.")) }
            .onFailure { on(CodexLoginState.Event.Error("Login: ${it.message}")) }
    }

    suspend fun cancelLogin() {
        (state.value as? CodexLoginState.AwaitingUser)?.let { a ->
            runCatching { CodexAppServer.request("account/login/cancel", buildJsonObject { put("loginId", a.loginId) }, 10_000) }
        }
        on(CodexLoginState.Event.Cancelled)
    }

    suspend fun logout() {
        runCatching { CodexAppServer.request("account/logout", timeoutMs = 15_000) }
        _state.value = CodexLoginState.LoggedOut
    }

    /** Uso real do plano (janelas primária/secundária e reset) — account/rateLimits/read. */
    suspend fun readLimits(): CodexProtocol.Limits? =
        CodexProtocol.limits(CodexAppServer.request("account/rateLimits/read", timeoutMs = 20_000)).also { applyLimits(it) }

    private fun applyLimits(l: CodexProtocol.Limits?) {
        _limits.value = l
        if (l?.reached == true) CredentialGate.gate(KEY).onAppCap(System.currentTimeMillis(), l.resetAtMs())
    }

    /** Notificações de conta vindas do servidor (chamado pelo [CodexBridge]). */
    fun onNotification(n: CodexProtocol.Incoming.Notification) {
        when (n.method) {
            "account/login/completed" -> on(CodexLoginState.Event.Completed(n.params.s("loginId").ifBlank { null }, n.params.s("success") == "true", n.params.s("error").ifBlank { null }))
            "account/rateLimits/updated" -> applyLimits(CodexProtocol.limits(n.params))
            "account/updated" -> if (n.params.o("account") == null && _state.value is CodexLoginState.LoggedIn) _state.value = CodexLoginState.LoggedOut
        }
    }

    /** model/list do Codex (lista da conta logada). */
    suspend fun models(): List<ProviderModels.Model> {
        val ms = CodexProtocol.models(CodexAppServer.request("model/list", timeoutMs = 30_000))
        ModelAvailability.record(BASE_URL, KEY, ms.map { it.id })
        return ms.map { ProviderModels.Model(it.id, it.name) }
    }
}
