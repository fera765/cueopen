package dev.fluwy.app.browser

import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Identidade de navegador aplicada a TODAS as WebViews do app (browser, Lince, sessões, segundo plano,
 * login de conectores, busca). O Google recusa login ("Esse navegador ou app pode não ser seguro") quando
 * detecta WebView embutido: "; wv"/"Version/4.0" no UA, cabeçalho X-Requested-With e a marca
 * "Android WebView" nos client hints (Sec-CH-UA / navigator.userAgentData). Aqui os três somem, mantendo o
 * motor e a versão real do Chrome instalada (coerência UA x client hints).
 */
object BrowserIdentity {
    /** Marcas de client hints de um Chrome Android real para a versão [chromeFull] ("131.0.6778.39"). */
    fun brands(chromeFull: String?): List<Triple<String, String, String>> {
        val full = chromeFull?.takeIf { it.isNotBlank() } ?: "130.0.0.0"
        val major = full.substringBefore('.')
        return listOf(
            Triple("Chromium", major, full),
            Triple("Google Chrome", major, full),
            Triple("Not?A_Brand", "99", "99.0.0.0"),
        )
    }

    /** Script de início de documento: navigator.webdriver/userAgentData coerentes com o UA de Chrome. */
    fun identityJs(chromeFull: String?): String {
        val b = brands(chromeFull).joinToString(",") { "{brand:'${it.first}',version:'${it.second}'}" }
        val fl = brands(chromeFull).joinToString(",") { "{brand:'${it.first}',version:'${it.third}'}" }
        return """(function(){try{
          try{Object.defineProperty(Navigator.prototype,'webdriver',{get:function(){return false;},configurable:true});}catch(e){}
          var d=navigator.userAgentData; if(!d) return;
          var B=[$b], FL=[$fl];
          var has=(d.brands||[]).some(function(x){return /WebView/i.test(x.brand);});
          if(!has) return;
          var P=Object.getPrototypeOf(d);
          Object.defineProperty(P,'brands',{get:function(){return B.slice();},configurable:true});
          var orig=P.getHighEntropyValues;
          P.getHighEntropyValues=function(h){return orig.call(this,h).then(function(r){r.brands=B.slice();if(r.fullVersionList)r.fullVersionList=FL.slice();if(h&&h.indexOf('fullVersionList')>=0)r.fullVersionList=FL.slice();return r;});};
          var tj=P.toJSON; if(tj)P.toJSON=function(){var r=tj.call(this);r.brands=B.slice();return r;};
        }catch(e){}})();"""
    }

    private val REJECT_URL = Regex("^https://accounts\\.google\\.com/.*(/signin/rejected|/v3/signin/rejected|disallowed_useragent)", RegexOption.IGNORE_CASE)
    private val REJECT_TEXT = listOf(
        "esse navegador ou app pode não ser seguro", "este navegador ou app pode não ser seguro",
        "this browser or app may not be secure", "disallowed_useragent",
    )

    /** O Google recusou o login por considerar o navegador inseguro? (URL ou texto da página). */
    fun isGoogleLoginRejected(url: String?, pageText: String? = null): Boolean {
        val u = url.orEmpty()
        if (REJECT_URL.containsMatchIn(u)) return true
        if (!u.contains("accounts.google.com") && !u.contains("google.com/signin")) return false
        val t = pageText.orEmpty().lowercase()
        return REJECT_TEXT.any { t.contains(it) }
    }

    const val FALLBACK_MESSAGE = "O Google bloqueou o login dentro do app. Abrimos o login no Chrome: lá ele funciona, " +
        "mas a sessão fica no Chrome. Para usar a conta aqui, entre com senha de app, com outro método do site " +
        "(ex.: e-mail e código) ou use o conector oficial do serviço."

    /** Aplica UA, remoção de X-Requested-With, client hints e script de coerência. Chamar antes de carregar. */
    fun apply(v: WebView) {
        val s = v.settings
        s.userAgentString = BrowserWebConfig.userAgent(s.userAgentString)
        val chrome = BrowserWebConfig.chromeVersion(s.userAgentString)
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
        }
        runCatching { applyUaMetadata(s, chrome) }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                WebViewCompat.addDocumentStartJavaScript(v, identityJs(chrome), setOf("*"))
        }
        // Browser mudo por padrão: os agentes abrem vídeos/músicas e o som atrapalha o usuário. Só injeta quando a
        // config estiver ligada (padrão). Se o usuário pedir áudio, basta desligar `browserMuted` e não injetamos.
        runCatching {
            val muted = runCatching { dev.fluwy.app.FluwyApp.instance.store.state.value.settings.browserMuted }.getOrDefault(true)
            if (muted && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                WebViewCompat.addDocumentStartJavaScript(v, MUTE_JS, setOf("*"))
        }
    }

    /**
     * Força volume 0 / muted em todo <video>/<audio> (inclusive os criados depois, via MutationObserver e hooks de
     * play/volumechange) e suspende contextos Web Audio novos. Roda no início do documento, antes dos scripts da página.
     * Reaplica se o site tentar desmutar. Leve e tolerante a erro.
     */
    private val MUTE_JS = """
        (function(){
          try {
            function mute(el){ try { el.muted = true; el.volume = 0; el.setAttribute('muted',''); } catch(e){} }
            function sweep(){ try { var l = document.querySelectorAll('video,audio'); for (var i=0;i<l.length;i++) mute(l[i]); } catch(e){} }
            try { var op = HTMLMediaElement.prototype.play; HTMLMediaElement.prototype.play = function(){ mute(this); return op.apply(this, arguments); }; } catch(e){}
            document.addEventListener('play', function(e){ if (e.target && e.target.muted === false) mute(e.target); }, true);
            document.addEventListener('volumechange', function(e){ if (e.target && (e.target.volume > 0 || e.target.muted === false)) mute(e.target); }, true);
            try { new MutationObserver(sweep).observe(document.documentElement || document, { childList:true, subtree:true }); } catch(e){}
            document.addEventListener('DOMContentLoaded', sweep, true);
            sweep();
            try {
              var AC = window.AudioContext || window.webkitAudioContext;
              if (AC) { var or = AC.prototype.resume; AC.prototype.resume = function(){ try { this.suspend(); } catch(e){} return Promise.resolve(); }; }
            } catch(e){}
          } catch(e){}
        })();
    """.trimIndent()

    /**
     * Sec-CH-UA sem "Android WebView" via WebSettingsCompat.setUserAgentMetadata (androidx.webkit,
     * feature USER_AGENT_METADATA). Por reflexão: funciona com qualquer versão da biblioteca e é no-op
     * quando o WebView instalado não suporta.
     */
    private fun applyUaMetadata(s: android.webkit.WebSettings, chrome: String?) {
        val feature = runCatching { WebViewFeature::class.java.getField("USER_AGENT_METADATA").get(null) as String }.getOrNull() ?: return
        if (!WebViewFeature.isFeatureSupported(feature)) return
        val md = Class.forName("androidx.webkit.UserAgentMetadata")
        val bvBuilderCls = Class.forName("androidx.webkit.UserAgentMetadata\$BrandVersion\$Builder")
        val list = brands(chrome).map { (brand, major, full) ->
            val bb = bvBuilderCls.getConstructor().newInstance()
            bvBuilderCls.getMethod("setBrand", String::class.java).invoke(bb, brand)
            bvBuilderCls.getMethod("setMajorVersion", String::class.java).invoke(bb, major)
            bvBuilderCls.getMethod("setFullVersion", String::class.java).invoke(bb, full)
            bvBuilderCls.getMethod("build").invoke(bb)
        }
        val current = WebSettingsCompat::class.java.getMethod("getUserAgentMetadata", android.webkit.WebSettings::class.java).invoke(null, s)
        val builderCls = Class.forName("androidx.webkit.UserAgentMetadata\$Builder")
        val builder = runCatching { builderCls.getConstructor(md).newInstance(current) }.getOrElse { builderCls.getConstructor().newInstance() }
        builderCls.getMethod("setBrandVersionList", List::class.java).invoke(builder, list)
        chrome?.let { runCatching { builderCls.getMethod("setFullVersion", String::class.java).invoke(builder, it) } }
        val built = builderCls.getMethod("build").invoke(builder)
        WebSettingsCompat::class.java.getMethod("setUserAgentMetadata", android.webkit.WebSettings::class.java, md).invoke(null, s, built)
    }

    /** Abre o login no Chrome/Custom Tabs, registra no ErrorLog e devolve a mensagem para o usuário. */
    fun openExternalLogin(ctx: android.content.Context, url: String): String {
        runCatching { dev.fluwy.app.diag.ErrorLog.log("browser", "Google recusou login no WebView (navegador considerado inseguro): ${url.substringBefore('?')}") }
        val uri = android.net.Uri.parse(url)
        val opened = runCatching {
            val i = androidx.browser.customtabs.CustomTabsIntent.Builder().setShowTitle(true).build()
            i.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            i.launchUrl(ctx, uri); true
        }.getOrElse {
            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
        }
        return if (opened) FALLBACK_MESSAGE else "O Google bloqueou o login dentro do app e não foi possível abrir o Chrome. Entre por outro método do site ou use o conector oficial."
    }
}
