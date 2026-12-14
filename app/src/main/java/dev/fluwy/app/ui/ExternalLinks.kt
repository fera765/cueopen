package dev.fluwy.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

/**
 * Abertura de links SEMPRE no navegador/app externo do Android — nunca dentro do WebView do app.
 * Trata http(s) (vai pro navegador padrão), esquemas de apps (whatsapp:, tel:, mailto:, sms:, geo:…) e `intent:`
 * (com `browser_fallback_url` quando houver). Resolve o ERR_UNKNOWN_URL_SCHEME que o WebView dava em `whatsapp://…`.
 */
object ExternalLinks {

    /** Host das páginas internas do app (loadDataWithBaseURL); navegação dentro dele fica no WebView. */
    const val INTERNAL_HOST = "pages.fluwy.local"

    fun open(ctx: Context, url: String): Boolean {
        if (url.isBlank()) return false
        return try {
            val intent = when {
                url.startsWith("intent:") -> Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                else -> Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            // intent: pode trazer uma URL de fallback (ex.: abrir no navegador quando o app não está instalado).
            val fallback = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") }.getOrNull()
            if (!fallback.isNullOrBlank()) return open(ctx, fallback)
            Toast.makeText(ctx, "Nenhum app encontrado para abrir este link.", Toast.LENGTH_SHORT).show()
            false
        } catch (e: Exception) {
            Toast.makeText(ctx, "Não foi possível abrir o link.", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /**
     * WebViewClient para páginas/artefatos do app: todo clique em link sai para o navegador/app externo.
     * Exceção: navegação interna da própria página (mesmo host [INTERNAL_HOST] ou âncoras `#`) continua no WebView.
     */
    fun webViewClient(isInternal: (Uri) -> Boolean = ::defaultInternal): WebViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            if (isInternal(uri)) return false
            return open(view.context, uri.toString())
        }
    }

    /** Páginas internas do app (loadDataWithBaseURL em [INTERNAL_HOST]) ficam no WebView. */
    private fun defaultInternal(uri: Uri): Boolean =
        uri.host == INTERNAL_HOST && (uri.scheme == "http" || uri.scheme == "https")

    /** Conteúdo local (arquivos do workspace, assets): navegação local fica no WebView; o resto sai. */
    fun localInternal(uri: Uri): Boolean = uri.scheme in setOf("file", "data", "about")
}
