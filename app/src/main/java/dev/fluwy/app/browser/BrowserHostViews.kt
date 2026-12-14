package dev.fluwy.app.browser

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import dev.fluwy.app.browser.BrowserHost.BrowserTab
import dev.fluwy.app.browser.BrowserHost.ConsoleEntry
import dev.fluwy.app.browser.BrowserHost.NavDiag
import dev.fluwy.app.browser.BrowserHost.NetEntry
import dev.fluwy.app.browser.BrowserHost.PageReadiness
import dev.fluwy.app.browser.BrowserHost.ScriptTestResult
import dev.fluwy.app.browser.BrowserHost.TabInfo
import dev.fluwy.app.browser.BrowserHost.Ui
import dev.fluwy.app.browser.BrowserHost.Companion.DESKTOP_UA
import dev.fluwy.app.browser.BrowserHost.Companion.EMPTY_PAGE_MARK
import dev.fluwy.app.browser.BrowserHost.Companion.HOME
import dev.fluwy.app.browser.BrowserHost.Companion.MAX_LIVE_VIEWS
import dev.fluwy.app.browser.BrowserHost.Companion.MAX_TABS
import dev.fluwy.app.browser.BrowserHost.Companion.READINESS_JS
import dev.fluwy.app.browser.BrowserHost.Companion.clearSessionData
import dev.fluwy.app.browser.BrowserHost.Companion.cookieManagerFor
import dev.fluwy.app.browser.BrowserHost.Companion.signOutEverywhere

/**
 * O agente e a interface operam no WebView da aba ativa, evitando navegação em segundo plano.
 */
internal fun BrowserHost.agentView(): WebView = view(appCtx)

/** Página de erro própria do Fluwy, no lugar da tela padrão do Chrome/WebView. */
internal fun BrowserHost.errorPageHtml(url: String, rawDesc: String): String {
    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val code = rawDesc.substringAfter("net::", rawDesc).trim()
    val friendly = when {
        code.contains("PROFILE_ISOLATION_UNAVAILABLE") -> "Este provedor não oferece perfis isolados. Para proteger outros chats, páginas externas ficam bloqueadas neste browser."
        code.contains("CONNECTION_REFUSED") -> "O servidor recusou a conexão. Se for um site local (localhost), confirme que ele está rodando."
        code.contains("NAME_NOT_RESOLVED") -> "Não foi possível encontrar esse endereço. Verifique se o domínio está certo."
        code.contains("INTERNET_DISCONNECTED") || code.contains("NETWORK_CHANGED") -> "Sem conexão com a internet no momento."
        code.contains("TIMED_OUT") -> "O servidor demorou demais para responder."
        code.contains("FILE_NOT_FOUND") -> "O arquivo ou página não foi encontrado."
        code.contains("SSL") || code.contains("CERT") -> "Houve um problema de segurança (certificado) com este site."
        else -> "Não foi possível abrir esta página."
    }
    val safeUrl = esc(url); val safeCode = esc(code.ifBlank { rawDesc })
    return """
<!doctype html><html lang="pt-br"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
  :root{color-scheme:dark}
  *{box-sizing:border-box}
  body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
background:#0F1115;color:#E6E6E6;font-family:-apple-system,Roboto,system-ui,sans-serif;padding:28px}
  .card{max-width:480px;width:100%;text-align:center}
  .emoji{font-size:54px;line-height:1;margin-bottom:12px}
  h1{font-size:22px;font-weight:700;margin:0 0 10px}
  p{font-size:15px;line-height:1.5;color:#AFAFAF;margin:0 0 18px}
  .url{font-family:ui-monospace,Menlo,monospace;font-size:12px;color:#8A8A8A;
background:#171A20;border-radius:10px;padding:10px 12px;word-break:break-all;margin-bottom:18px}
  .code{font-family:ui-monospace,Menlo,monospace;font-size:12px;color:#FF8A63;margin-bottom:22px}
  button{appearance:none;border:0;cursor:pointer;background:#FF8A63;color:#0F1115;font-weight:700;
font-size:15px;border-radius:999px;padding:13px 26px}
  .brand{margin-top:26px;font-size:12px;color:#5A5A5A}
</style></head>
<body><div class="card">
  <div class="emoji">🛰️</div>
  <h1>Página indisponível</h1>
  <p>$friendly</p>
  <div class="url">$safeUrl</div>
  <button onclick="location.href='$safeUrl'">Tentar de novo</button>
  <div class="code">$safeCode</div>
  <div class="brand">Fluwy Bot · navegador do agente</div>
</div></body></html>
    """.trimIndent()
}

@SuppressLint("SetJavaScriptEnabled")
internal fun BrowserHost.createView(ctx: Context, tab: BrowserTab): WebView {
    // Nunca "escondido" para o Chromium: a página continua viva com o app em segundo plano.
    val v = AgentWebView(ctx)
    // WebView das Web APIs: ponte de arquivos/stream (só responde com o token da chamada em andamento).
    if (sessionId.startsWith("__webapi")) runCatching { v.addJavascriptInterface(WebApiFs, "__fluwyFs") }
    runCatching { v.resumeTimers() }
    // Perfil persistente de contas. Sem suporte a perfis, o perfil padrão do WebView já é único e
    // persistente — serve igual, então a rede nunca é bloqueada por isso.
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.setProfile(v, profileName)
    }
    val isolated = true
    _ui.value = _ui.value.copy(profileIsolated = isolated)
    // Ponte do GM_xmlhttpRequest para os User Scripts (só responde a quem tem o token do envelope).
    if (sessionId != BrowserFeatures.LOGIN_BROWSER_KEY) BrowserFeatures.installBridge(v)
    // Downloads (inclusive do browser de login/hub) vão para downloads/ do workspace da conversa ativa; blob: via ponte JS.
    if (!sessionId.startsWith("__webapi")) {
        runCatching { v.addJavascriptInterface(BrowserDownloads.Bridge(), BrowserDownloads.BRIDGE) }
        v.setDownloadListener { dUrl, ua, cd, mime, len -> runCatching { BrowserDownloads.onWebViewDownload(sessionId, v, dUrl, ua, cd, mime, len) } }
    }
    runCatching {
        val cm = cookieManagerFor(v)
        cm.setAcceptCookie(true)
        // Logins via Google/Facebook/SSO dependem de cookies de terceiros (padrão desligado no targetSdk 28).
        cm.setAcceptThirdPartyCookies(v, true)
        BrowserFeatures.sharedCookies()
    }
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(v, NET_CAPTURE_JS, setOf("*"))
    }
    // Canal JS→app seguro (WebMessageListener): só aceita mensagens de frames do MESMO SITE da aba atual.
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) WebViewCompat.addWebMessageListener(v, "__fluwyNetBridge", setOf("*")) { view, msg, origin, _, _ ->
            val page = view.url.orEmpty()
            if (HostVerificationGate.hostKey(origin.toString()) != HostVerificationGate.hostKey(page)) return@addWebMessageListener
            val tabId = tabs.values.firstOrNull { it.webView === view }?.id ?: return@addWebMessageListener
            runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(msg.data ?: "") as? kotlinx.serialization.json.JsonObject)?.let { NetCaptureStore.add(sessionId, tabId, it) } }
        }
    }
    with(v.settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        displayZoomControls = false
        allowFileAccess = true
        // Sem perfis particionados o provedor usaria cookies/storage globais entre chats.
        runCatching {
            // O WebView envia "X-Requested-With: <pacote do app>" em toda requisição; Meta e outros sites
            // usam isso para marcar tráfego de app/robô e responder 403. Lista vazia = não envia para ninguém.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
        }
        // Nesse caso, bloquear toda rede externa em vez de permitir vazamento entre conversas.
        blockNetworkLoads = BrowserWebConfig.REQUIRED.blockNetworkLoads
        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        // O WebView padrão anuncia "Version/4.0" e "wv", identificadores que alguns sites
        // modernos (incluindo portais de notícias) recusam como navegador incompatível.
        // Manter o motor real do WebView, mas anunciar Chrome Android sem o marcador de WebView.
        // UA único do app (BrowserWebConfig): o real do WebView, igual em todas as abas e no pool das Web APIs.
        // Versão do Android/modelo reais: coerentes com os client hints; cookies de desafio são amarrados ao UA.
        userAgentString = BrowserWebConfig.userAgent(userAgentString)
        cacheMode = WebSettings.LOAD_DEFAULT
        mediaPlaybackRequiresUserGesture = !sessionId.startsWith("__webapi") // páginas das Web APIs (ex.: WhatsApp) nunca tocam som
        setGeolocationEnabled(true)  // o site só recebe a localização se o usuário permitir (BrowserPermissions)
        setSupportMultipleWindows(true)
        if (android.os.Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = false
    }
    enableLegacyFileAccess(v.settings)
    // Identidade de Chrome real (sem marca de WebView nos client hints, sem X-Requested-With, webdriver=false).
    BrowserIdentity.apply(v)
    // TEMA: páginas renderizam como foram escritas (claro), igual a um navegador comum. Com o
    // aparelho em modo escuro o WebView podia escurecer a página ou anunciar prefers-color-scheme
    // dark e esconder o conteúdo (texto escuro sobre fundo escurecido / CSS escuro incompleto).
    applyColorScheme(v, darkPages)
    v.setBackgroundColor(android.graphics.Color.WHITE)
    // Ao abrir a aba (WebView ganha tamanho) a página recalcula o layout.
    v.addOnLayoutChangeListener { view, l, t, r, b, ol, ot, or, ob ->
        if ((r - l) != (or - ol) || (b - t) != (ob - ot)) notifyResize(view as WebView)
    }
    defaultUa = v.settings.userAgentString
    v.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
    if (android.os.Build.VERSION.SDK_INT >= 26) v.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
    // Web APIs (pool, sem WhatsApp) nunca aparecem na tela: sem pré-rasterização e renderer com prioridade baixa quando oculto.
    val apiPool = WebApiPool.isPoolKey(sessionId)
    if (android.os.Build.VERSION.SDK_INT >= 23) v.settings.offscreenPreRaster = !apiPool
    if (apiPool && android.os.Build.VERSION.SDK_INT >= 26) v.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
    // Rastreador de prontidão (técnica do browser-use/Playwright "networkidle"): instalado ANTES dos
    // scripts da página quando o WebView suporta; senão, injetado no início de cada carregamento.
    val docStart = runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(v, READINESS_JS + "\n" + dev.fluwy.app.web.LoadBoost.START_JS, setOf("*")); true
        } else false
    }.getOrDefault(false)
    v.webViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            tab.diag.add("onPageStarted $url")
            failedTabs.remove(tab.id)
            if (!docStart) runCatching { view.evaluateJavascript(READINESS_JS + "\n" + dev.fluwy.app.web.LoadBoost.START_JS, null) }
            tab.progress = 0
            if (tab.id == activeTabId) lastReadTabId = null
            sync(view, loading = true)
        }
        override fun onPageCommitVisible(view: WebView, url: String) {
            tab.diag.add("onPageCommitVisible (primeiro quadro)")
            // Algumas SPAs mantêm requisições abertas e nunca disparam onPageFinished. Um
            // primeiro quadro visível permite inspecionar o DOM sem esperar 45 s, mas não é
            // tratado como prontidão funcional.
            tab.pageDone?.complete(tab.navigationStatus.pageCommitted(url))
            persistWebViewState(tab, view)
            // @run-at document-start: roda no primeiro quadro (o WebView não permite antes disso de forma confiável).
            runCatching { BrowserFeatures.applyUserScripts(view, url, sessionId, early = true) }
        }
        override fun onPageFinished(view: WebView, url: String) {
            demoPrefix?.let { p -> runCatching { view.evaluateJavascript(DemoRecorder.script(p), null) } }
            tab.diag.add("onPageFinished $url")
            checkGoogleRejected(view, url)
            sync(view, loading = false)
            tab.pageDone?.complete(tab.navigationStatus.pageFinished())
            collectTimings(tab, view)
            installSnapshotInstrumentation(view)
            installNetworkInstrumentation(view)
            persistWebViewState(tab, view)
            runCatching { refreshLiveState() } // card "Computador": site + snapshot ao vivo deste chat (persistido)
            // grava o login no disco a cada página carregada: sobrevive a o app ser morto pelo Android
            runCatching { cookieManagerFor(view).flush() }
            // User Scripts do usuário (seção Browser) que valem para este domínio/agente.
            runCatching { BrowserFeatures.applyUserScripts(view, url, sessionId) }
            // Exército de agentes: cursores voltam após cada recarga do preview.
            if (tab.id !in failedTabs) squadOverlay?.let { j -> runCatching { view.evaluateJavascript(dev.fluwy.app.agent.BuildSquad.overlayScript(j), null) } }
        }
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (demoPrefix != null && !isReload && url.startsWith("http")) addDemoStep(DemoRecorder.navigation(url))
            // SPA (pushState) muda a URL sem recarregar: scripts com filtro de caminho podem passar a valer.
            // O envelope evita injeção duplicada no mesmo documento.
            if (!isReload) runCatching { BrowserFeatures.applyUserScripts(view, url, sessionId) }
            runCatching { refreshLiveState() } // SPA muda a URL sem recarregar: atualiza o card também
            checkGoogleRejected(view, url)
            // Desafio resolvido costuma só trocar a URL (sem onPageFinished): grava o cookie de liberação já.
            runCatching { cookieManagerFor(view).flush() }
        }
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
            // alimenta o painel de rede; rastreadores/anúncios respondem vazio (carrega mais rápido)
            val url = request.url.toString()
            // Aba humana: nada é bloqueado (scripts/telemetria/iframes de desafio anti-robô precisam rodar, senão o
            // captcha resolvido volta em loop). Pool das Web APIs: economia, mas nunca recursos de desafio.
            val pool = WebApiPool.isPoolKey(sessionId)
            val lite = if (pool) WebApiLitePolicy.activeFor(sessionId) else null
            val wouldBlock = pool && (dev.fluwy.app.web.LoadBoost.shouldBlock(url, request.isForMainFrame) ||
                lite != null && WebApiLitePolicy.shouldBlock(url, request.requestHeaders["Accept"], request.isForMainFrame, lite) ||
                HeavySites.isHeavy(tab.url.ifBlank { tab.diag.target }) &&
                LightPagePolicy.shouldBlock(url, request.requestHeaders["Accept"], request.isForMainFrame))
            if (BrowserWebConfig.mayBlock(!pool, url, request.isForMainFrame, wouldBlock))
                return android.webkit.WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
            if (!url.startsWith("data:")) addNet(NetEntry(netSeq.incrementAndGet(), url, request.method ?: "GET",
                guessType(url, request.requestHeaders["Accept"], request.isForMainFrame), request.isForMainFrame, System.currentTimeMillis(),
                requestHeaders = request.requestHeaders.toMap(), tabId = tab.id))
            return null
        }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: android.webkit.WebResourceResponse) {
            patchNet(request.url.toString(), tab.id) { it.copy(status = errorResponse.statusCode) }
            if (request.isForMainFrame) tab.diag.add("HTTP ${errorResponse.statusCode} na página principal ${request.url}")
            if (request.isForMainFrame && errorResponse.statusCode >= 400) failedTabs.add(tab.id)
            // Só registra: vários sites (Meta, Cloudflare) respondem 403/429 e mesmo assim renderizam a página.
            // A decisão (erro x página válida) é tomada em awaitLoad pelo conteúdo realmente visível.
            tab.navigationStatus.recordHttpError(request.isForMainFrame, errorResponse.statusCode)
        }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
            patchNet(request.url.toString(), tab.id) { it.copy(error = error.description?.toString()) }
            if (request.isForMainFrame) tab.diag.add("erro de rede ${error.errorCode} ${error.description} em ${request.url}")
            if (request.isForMainFrame) failedTabs.add(tab.id)
            if (request.isForMainFrame) {
                sync(view, loading = false)
                val desc = error.description?.toString() ?: "Falha ao carregar a página"
                val failure = tab.navigationStatus.recordNetworkError(true, request.url.toString(), desc)
                tab.pageDone?.complete(failure ?: "ERROR: $desc")
                // Página de erro própria (substitui a tela padrão do Chrome/WebView).
                val failing = request.url.toString()
                view.loadDataWithBaseURL(null, errorPageHtml(failing, desc), "text/html", "UTF-8", failing)
            }
        }
        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            // O processo do Chromium morreu (memória/crash). Sem tratar, o Android encerra o app inteiro.
            val crashed = if (android.os.Build.VERSION.SDK_INT >= 26) detail.didCrash() else true
            runCatching { handleRendererGone(tab, view, crashed) }
            return true
        }
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.isForMainFrame) tab.diag.add((if (request.isRedirect) "redirecionamento → " else "navegação pela página → ") + request.url)
            val s = request.url.scheme ?: return true
            if (!isolated && (s == "http" || s == "https")) return true
            return s !in setOf("http", "https", "file", "about", "data")
        }
    }
    v.webChromeClient = object : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
            if (!isUserGesture) return false
            val id = createTab(appCtx, "about:blank", deferNavigation = true) ?: return false
            val child = tabs[id]?.webView ?: return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            transport.webView = child
            resultMsg.sendToTarget()
            return true
        }
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tab.progress = newProgress
            if (tab.id == activeTabId) _ui.value = _ui.value.copy(progress = newProgress)
        }
        override fun onReceivedTitle(view: WebView, title: String?) { sync(view) }
        // Diálogos JS sem janela (palco off-screen) travavam a página: evaluateJavascript não respondia em 15 s
        // e o beforeunload (Gmail) prendia a aba na origem antiga. Resolve na hora pela escolha segura (JsDialogPolicy).
        override fun onJsAlert(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean =
            JsDialogPolicy.resolve(JsDialogPolicy.Kind.ALERT, result, message) { tab.diag.add(it) }
        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean =
            JsDialogPolicy.resolve(JsDialogPolicy.Kind.CONFIRM, result, message) { tab.diag.add(it) }
        override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult): Boolean =
            JsDialogPolicy.resolve(JsDialogPolicy.Kind.PROMPT, result, message) { tab.diag.add(it) }
        override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean =
            JsDialogPolicy.resolve(JsDialogPolicy.Kind.BEFORE_UNLOAD, result, message) { tab.diag.add(it) }
        // Recursos do aparelho pedidos pelo site: o usuário decide (e o Android concede, se preciso).
        override fun onPermissionRequest(request: android.webkit.PermissionRequest) = BrowserPermissions.onWebPermission(appCtx, request)
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) =
            BrowserPermissions.onGeolocation(appCtx, origin, callback)
        override fun onShowFileChooser(view: WebView, cb: android.webkit.ValueCallback<Array<android.net.Uri>>, params: FileChooserParams): Boolean =
            BrowserPermissions.onFileChooser(cb, params)
        override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
            demoPrefix?.let { p ->
                val msg = m.message().orEmpty()
                if (msg.startsWith(p)) { DemoRecorder.describe(msg.removePrefix(p))?.let { addDemoStep(it) }; return true }
            }
            _console.value = (_console.value + ConsoleEntry(System.currentTimeMillis(), m.messageLevel().name.lowercase(),
                m.message(), "${m.sourceId().substringAfterLast('/')}:${m.lineNumber()}", tab.id)).takeLast(300)
            return true
        }
    }
    return v
}


/**
 * Captura fetch/XHR (método, headers, corpo e resposta) por aba. Injetada no INÍCIO de cada documento quando o WebView
 * permite (antes as chamadas feitas durante a carga se perdiam e browser_network dizia "Nenhuma requisição registrada");
 * reinstalada também no fim da carga (idempotente).
 */
internal const val NET_CAPTURE_JS = """(function(){if(window.__fluwyNetInstalled)return 'ok';window.__fluwyNetInstalled=true;window.__fluwyNet=[];var seq=0,MAX=12000;
      function trim(x){try{return typeof x==='string'?x.slice(0,MAX):(x&&x.toString&&x.toString()!=='[object Object]'?String(x).slice(0,MAX):(x instanceof URLSearchParams?x.toString():''))}catch(e){return ''}}
      function abs(u){try{return new URL(String(u),location.href).href}catch(e){return String(u||'')}}
      function headers(h){var o={};try{if(h&&h.forEach)h.forEach(function(v,k){o[k]=v});else if(h)Object.keys(h).forEach(function(k){o[k]=h[k]})}catch(e){}return o}
      function emit(row){row.frame=location.href;window.__fluwyNet.push(row);if(window.__fluwyNet.length>300)window.__fluwyNet.shift();try{if(window.__fluwyNetBridge)window.__fluwyNetBridge.postMessage(JSON.stringify(row))}catch(e){}}
      function textual(ct){return !ct||/json|text|xml|javascript|x-www-form/.test(ct)}
      var oldFetch=window.fetch;if(oldFetch)window.fetch=function(input,init){var id='f'+(++seq)+'_'+Date.now(),u=abs(typeof input==='string'?input:(input&&input.url)||''),m=((init&&init.method)||(input&&input.method)||'GET').toUpperCase(),rh=headers((init&&init.headers)||(input&&input.headers)),rb=trim(init&&init.body),t=Date.now();
        return oldFetch.apply(this,arguments).then(function(r){var ct=r.headers.get('content-type')||'';var row={id:id,phase:'res',kind:'fetch',url:u,method:m,requestHeaders:rh,requestBody:rb,status:r.status,contentType:ct,responseHeaders:headers(r.headers),durationMs:Date.now()-t};
          if(textual(ct))r.clone().text().then(function(b){row.responseBody=trim(b);emit(row)},function(){emit(row)});else{row.responseBody='[binário '+ct+']';emit(row)}return r},function(e){emit({id:id,phase:'res',kind:'fetch',url:u,method:m,requestHeaders:rh,requestBody:rb,error:String(e),durationMs:Date.now()-t});throw e})};
      var X=window.XMLHttpRequest;if(X){var op=X.prototype.open,sp=X.prototype.send,sh=X.prototype.setRequestHeader;X.prototype.open=function(m,u){this.__fluwy={id:'x'+(++seq)+'_'+Date.now(),url:abs(u),method:String(m||'GET').toUpperCase(),requestHeaders:{},requestBody:'',start:0};return op.apply(this,arguments)};
        X.prototype.setRequestHeader=function(k,v){if(this.__fluwy)this.__fluwy.requestHeaders[k]=v;return sh.apply(this,arguments)};
        X.prototype.send=function(b){var x=this; if(this.__fluwy){this.__fluwy.requestBody=trim(b);this.__fluwy.start=Date.now();this.addEventListener('loadend',function(){var f=x.__fluwy,row={id:f.id,phase:'res',kind:'xhr',url:f.url,method:f.method,requestHeaders:f.requestHeaders,requestBody:f.requestBody,status:x.status,responseHeaders:{},responseBody:'',durationMs:Date.now()-f.start};try{x.getAllResponseHeaders().trim().split(/[\r\n]+/).forEach(function(s){var p=s.indexOf(':');if(p>0)row.responseHeaders[s.slice(0,p).trim().toLowerCase()]=s.slice(p+1).trim()});row.contentType=row.responseHeaders['content-type']||'';row.responseBody=(x.responseType===''||x.responseType==='text')?trim(x.responseText):(x.responseType==='json'?trim(JSON.stringify(x.response)):'[non-text response]')}catch(e){}emit(row)})}return sp.apply(this,arguments)}}
      if(navigator.sendBeacon){var sb=navigator.sendBeacon.bind(navigator);navigator.sendBeacon=function(u,d){emit({id:'b'+(++seq),phase:'res',kind:'beacon',url:abs(u),method:'POST',requestHeaders:{},requestBody:trim(d)});return sb(u,d)}}
      var WS=window.WebSocket;if(WS){var W=function(u,p){var ws=p===undefined?new WS(u):new WS(u,p),id='w'+(++seq);emit({id:id,phase:'res',kind:'websocket',url:abs(u),method:'GET',requestHeaders:{},requestBody:''});var os=ws.send;ws.send=function(d){emit({id:id+'_'+(++seq),phase:'res',kind:'ws-send',url:abs(u),method:'WS',requestHeaders:{},requestBody:trim(d)});return os.apply(ws,arguments)};return ws};W.prototype=WS.prototype;['CONNECTING','OPEN','CLOSING','CLOSED'].forEach(function(k){W[k]=WS[k]});window.WebSocket=W}
      return 'ok'})()"""

/** Captura sem depender de proxy/VPN: instrumenta fetch/XHR da página após cada navegação. */
internal fun BrowserHost.installNetworkInstrumentation(v: WebView) {
    v.evaluateJavascript(NET_CAPTURE_JS, null)
}

/** Snapshot com estrutura acessível, landmarks, headings, links e controles nomeados. */
internal fun BrowserHost.installSnapshotInstrumentation(v: WebView) {
    v.evaluateJavascript("""(function(){try{document.documentElement.setAttribute('data-fluwy-snapshot-ready','1');return 'ok'}catch(e){return 'err'}})()""", null)
}

internal suspend fun BrowserHost.mergeCapturedNetwork() {
    flushNet()
    val tab = onMain { activeTab() } ?: return
    val raw = runCatching { eval("JSON.stringify((window.__fluwyNet||[]).slice(-200))", tab = tab) }.getOrNull() ?: return
    runCatching {
        val arr = JSONArray(raw)
        val captured = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        val entries = _net.value.toMutableList()
        captured.forEach { o ->
            val url=o.optString("url"); val method=o.optString("method","GET")
            val idx=entries.indexOfLast { it.tabId == tab.id && it.url == url && it.method.equals(method,true) }
            if(idx>=0) {
                val old=entries[idx]
                fun objMap(key:String):Map<String,String> { val jo=o.optJSONObject(key)?:return emptyMap(); val m=linkedMapOf<String,String>(); jo.keys().forEach { k->m[k]=jo.optString(k).take(2000) }; return m }
                entries[idx]=old.copy(status=o.optInt("status",old.status?:0).takeIf{it>0}?:old.status,
                    durationMs=o.optLong("durationMs",old.durationMs?:0).takeIf{it>0}?:old.durationMs,
                    requestHeaders=objMap("requestHeaders"), requestBody=o.optString("requestBody").takeIf{it.isNotBlank()},
                    responseHeaders=objMap("responseHeaders"), responseBody=o.optString("responseBody").takeIf{it.isNotBlank()},
                    error=o.optString("error").takeIf{it.isNotBlank()}?:old.error)
            } else if (url.startsWith("http")) {
                // fetch/XHR que não passou pelo shouldInterceptRequest (cache, service worker): entra mesmo assim.
                fun objMap(key:String):Map<String,String> { val jo=o.optJSONObject(key)?:return emptyMap(); val m=linkedMapOf<String,String>(); jo.keys().forEach { k->m[k]=jo.optString(k).take(2000) }; return m }
                entries += NetEntry(netSeq.incrementAndGet(), url, method, "fetch", false, System.currentTimeMillis(), status = o.optInt("status").takeIf { it > 0 },
                    durationMs = o.optLong("durationMs").takeIf { it > 0 }, error = o.optString("error").takeIf { it.isNotBlank() },
                    requestHeaders = objMap("requestHeaders"), requestBody = o.optString("requestBody").takeIf { it.isNotBlank() },
                    responseHeaders = objMap("responseHeaders"), responseBody = o.optString("responseBody").takeIf { it.isNotBlank() }, tabId = tab.id)
            }
        }
        _net.value=entries.takeLast(500)
    }
}

internal fun BrowserHost.sync(v: WebView, loading: Boolean = _ui.value.loading) {
    val tab = tabs.values.firstOrNull { it.webView === v } ?: return
    tab.url = v.url ?: tab.url
    tab.title = v.title ?: tab.title
    tab.progress = v.progress
    if (tab.id == activeTabId) {
        _ui.value = _ui.value.copy(url = tab.url, title = tab.title, loading = loading,
            progress = v.progress, canBack = v.canGoBack(), canForward = v.canGoForward(),
            tabs = tabInfo(), selectedTabId = tab.id)
    } else {
        _ui.value = _ui.value.copy(tabs = tabInfo())
    }
    saveMetadata()
}

internal fun BrowserHost.persistWebViewState(tab: BrowserTab, view: WebView) {
    tab.url = view.url ?: tab.url
    tab.title = view.title ?: tab.title
    saveMetadata()
    val bundle = Bundle()
    runCatching {
        if (view.saveState(bundle) != null) persistence.saveWebViewState(tab.id, bundle)
    }
}

/** Fallback: se o Google ainda recusar o login no WebView, abre no Chrome/Custom Tabs e avisa o usuário. */
private val googleRejectHandled = java.util.Collections.synchronizedSet(HashSet<String>())

internal fun checkGoogleRejected(view: WebView, url: String) {
    if (!url.contains("accounts.google.com")) return
    fun fallback() {
        val ctx = view.context.applicationContext
        val msg = BrowserIdentity.openExternalLogin(ctx, url.replace(Regex("/(v3/)?signin/rejected.*"), "/"))
        runCatching { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
    }
    fun handle() {
        val key = url.substringBefore('?')
        if (!googleRejectHandled.add(key + "@" + System.identityHashCode(view))) return
        // 1ª tentativa: ponte oficial (conta do aparelho -> sessão web no nosso WebView). Falhou -> Custom Tab.
        GoogleWebLoginBridge.tryBridge(view, url) { loginUrl ->
            if (loginUrl != null) view.loadUrl(loginUrl) else fallback()
        }
    }
    if (BrowserIdentity.isGoogleLoginRejected(url)) { handle(); return }
    runCatching {
        view.evaluateJavascript("(document.body&&document.body.innerText||'').slice(0,3000)") { t ->
            if (BrowserIdentity.isGoogleLoginRejected(url, t)) handle()
        }
    }
}
