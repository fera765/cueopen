package dev.fluwy.app.browser

/**
 * Diálogos JS (alert/confirm/prompt/beforeunload) num WebView sem janela de Activity ficavam abertos para sempre:
 * a página parava (evaluateJavascript sem resposta) e o beforeunload impedia sair da origem.
 * Escolha segura: alert ok, confirm/prompt CANCELA (nunca confirma ação do site sozinho), beforeunload deixa sair.
 */
object JsDialogPolicy {
    enum class Kind { ALERT, CONFIRM, PROMPT, BEFORE_UNLOAD }

    /** true = aceitar (confirm()), false = cancelar. */
    fun accept(kind: Kind): Boolean = kind == Kind.ALERT || kind == Kind.BEFORE_UNLOAD

    fun note(kind: Kind, message: String?): String =
        "diálogo ${kind.name.lowercase()} ${if (accept(kind)) "aceito" else "cancelado"} automaticamente: " + message.orEmpty().take(120)

    fun resolve(kind: Kind, result: android.webkit.JsResult, message: String?, log: (String) -> Unit): Boolean {
        runCatching { if (accept(kind)) result.confirm() else result.cancel() }
        runCatching { log(note(kind, message)) }
        return true
    }
}
