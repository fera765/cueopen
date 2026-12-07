package dev.fluwy.app.browser

import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.webkit.WebView

/**
 * Ponte oficial de login do Google para dentro do WebView, sem Play Services e sem driblar nada.
 *
 * O Google recusa a página de login (accounts.google.com) dentro de WebView embutido — é política de
 * segurança, não bug. Mas a conta Google que o usuário já tem no aparelho pode gerar um *token de sessão
 * web* pelo [AccountManager] do próprio Android (tipo de token `weblogin:`). Esse token vem como uma URL
 * MergeSession que, carregada no NOSSO WebView, autentica a sessão nos sites do Google. Os cookies caem no
 * CookieManager do app (que controlamos), então o WebView fica logado de verdade.
 *
 * Cobre os sites do Google (conta, Gmail, Drive, YouTube...). Login "Entrar com Google" de sites de
 * terceiros continua fora do alcance: o cookie de sessão é do site e fica selado no Chrome/Custom Tabs.
 * Qualquer falha aqui é silenciosa e o chamador segue para o fallback do Custom Tab — nada regride.
 */
object GoogleWebLoginBridge {

    private fun activityOf(ctx: Context): Activity? {
        var c: Context? = ctx
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    /** Destino pretendido pelo login (param `continue` da URL recusada), ou a conta Google como padrão. */
    private fun continueUrl(rejectedUrl: String): String {
        val c = runCatching { Uri.parse(rejectedUrl).getQueryParameter("continue") }.getOrNull()
        return c?.takeIf { it.startsWith("http") } ?: "https://accounts.google.com/"
    }

    /**
     * Tenta gerar o token web da conta do aparelho e devolve, em [onResult], a URL MergeSession para
     * carregar no WebView — ou `null` se não deu (sem conta, sem Activity, usuário cancelou, token negado).
     */
    fun tryBridge(view: WebView, rejectedUrl: String, onResult: (loginUrl: String?) -> Unit) {
        val activity = activityOf(view.context)
        if (activity == null) { onResult(null); return }
        val cont = continueUrl(rejectedUrl)
        // service vazio = sessão web genérica da conta; continue leva o MergeSession ao destino original.
        val tokenType = "weblogin:service=&continue=" + Uri.encode(cont)
        val am = AccountManager.get(activity.applicationContext)
        val cb = android.accounts.AccountManagerCallback<android.os.Bundle> { future ->
            val url = runCatching {
                val b = future.result
                b.getString(AccountManager.KEY_AUTHTOKEN)
            }.getOrNull()
            runCatching {
                dev.fluwy.app.diag.ErrorLog.log(
                    "browser",
                    if (url.isNullOrBlank()) "Ponte de login Google não retornou sessão; usando fallback"
                    else "Ponte de login Google OK (sessão web da conta do aparelho)"
                )
            }
            view.post { onResult(url?.takeIf { it.startsWith("http") }) }
        }
        val ok = runCatching {
            // getAuthTokenByFeatures cuida da escolha/adição da conta e do consentimento, sem permissão extra.
            am.getAuthTokenByFeatures(
                "com.google", tokenType, null, activity, null, null, cb, null,
            )
            true
        }.getOrDefault(false)
        if (!ok) onResult(null)
    }
}
