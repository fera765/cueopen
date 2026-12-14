package dev.fluwy.app.browser

import android.content.Context
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.WebApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Motor do Web API Scraper. Usa um browser PRÓPRIO do app (chave [KEY]), separado dos browsers das sessões, mas com
 * a mesma infraestrutura deles: mesmo perfil (cookies/logins), mesmo proxy, mesmo palco off-screen (a página fica
 * "visível" para o Chromium, então carga, timers, setTimeout e rolagem funcionam com o app em segundo plano).
 * O WebView solto que existia antes ficava invisível: a carga e os timers travavam.
 *
 * Fluxo: monta a URL pelo template (JS) → navega → espera wait_for → roda o código (Promise aguardada) → envelope JSON.
 */
object WebApiRunner {
    const val KEY = "__webapi__"
    /** WhatsApp Web tem um WebView só dele: outras APIs (duck.ai, YouTube…) não o tiram da página (antes recarregava 20–50 s a cada minuto). */
    const val WA_KEY = "__webapi_wa__"
    internal val lock = Mutex()
    private val waLock = Mutex()
    private fun keyFor(url: String) = if (url.contains("web.whatsapp.com")) WA_KEY else KEY
    private fun lockFor(key: String) = if (key == WA_KEY) waLock else if (key == KEY) lock else poolLocks.getOrPut(key) { Mutex() }

    // ---- Pool pequeno de WebViews físicas (ver WebApiPool); WhatsApp fica fora, na dele. ----
    private val poolLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val slots = ArrayList<WebApiPool.Slot>()
    fun poolSize(): Int = synchronized(slots) { slots.size }
    private fun ensureSlots() = synchronized(slots) {
        if (slots.isNotEmpty()) return@synchronized
        val mc = runCatching { (FluwyApp.instance.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).memoryClass }.getOrDefault(256)
        repeat(WebApiPool.sizeFor(mc)) { slots += WebApiPool.Slot(WebApiPool.keyAt(it)) }
    }
    private fun pick(url: String, forced: String? = null): String = synchronized(slots) {
        ensureSlots()
        val o = WebApiPool.origin(url)
        val i = WebApiPool.choose(slots, o, forced)
        slots[i] = slots[i].copy(busy = true, lastUsed = System.currentTimeMillis()); slots[i].key
    }
    private fun release(key: String, origin: String) = synchronized(slots) {
        val i = slots.indexOfFirst { it.key == key }; if (i >= 0) slots[i] = slots[i].copy(busy = false, origin = origin.ifEmpty { slots[i].origin })
    }
    /** Trava a aba física (verificação humana aberta): o pool não a escolhe e a frota não a estaciona/recicla. */
    fun pinTab(key: String) {
        val changed = synchronized(slots) { val i = slots.indexOfFirst { it.key == key }; if (i >= 0 && !slots[i].pinned) { slots[i] = slots[i].copy(pinned = true); true } else false }
        if (changed) host(key).busyCalls.incrementAndGet()
    }
    fun unpinTab(key: String) {
        val changed = synchronized(slots) { val i = slots.indexOfFirst { it.key == key }; if (i >= 0 && slots[i].pinned) { slots[i] = slots[i].copy(pinned = false); true } else false }
        if (changed) host(key).let { it.busyCalls.decrementAndGet(); it.touchActive() }
    }
    private val cache = WebApiCallCache()
    /** Coalescência de leituras idênticas simultâneas (single-flight): a 1ª vai à rede, as outras reusam o resultado. */
    private val coalescer = WebApiCoalescer()
    /** Abas que já rodaram um script com sucesso (aquecidas): a 1ª chamada de cada uma ganha mais tempo. */
    private val warmed = java.util.concurrent.ConcurrentHashMap.newKeySet<BrowserHost>()
    /** Última API (inclusive rascunho do webapi_test) bloqueada em cada aba: o Concluir refaz exatamente ela. */
    private val blockedApi = java.util.concurrent.ConcurrentHashMap<String, WebApi>()
    fun blockedApiOn(key: String): WebApi? = blockedApi[key]
    /** Aba física da última chamada (browser_network/webapi_test leem a rede dela, não a de outra aba do pool). */
    @Volatile var lastKey: String = KEY; private set
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var helpersJs: String? = null
    internal fun helpers(ctx: Context): String = helpersJs ?: (ctx.assets.open("webapi/helpers.js").bufferedReader().readText() + "\n" + ctx.assets.open("webapi/wa-history.js").bufferedReader().readText()).also { helpersJs = it }
    internal fun host(key: String = KEY): BrowserHost = FluwyApp.instance.browserFor(key)

    /** Acesso exclusivo à página das APIs (ex.: webhook do WhatsApp lendo a fila de mensagens) sem disputar com uma chamada. */
    suspend fun <T> withPage(block: suspend (BrowserHost, String) -> T): T = waLock.withLock { block(host(WA_KEY), helpers(FluwyApp.instance)) }

    /** Executa a API. Devolve o JSON final (texto) ou {"ok":false,"error":…}. */
    suspend fun run(ctx: Context, a: WebApi, args: JsonObject, timeoutMs1: Long = 100_000, workspace: java.io.File? = null, onChunk: ((String) -> Unit)? = null, forceKey: String? = null): String {
        // Ajuste aprendido (AutoTune): mais tempo e novas tentativas só para leituras (nunca ações sensíveis).
        val timeoutMs0 = if (a.sensitive) timeoutMs1 else (timeoutMs1 * dev.fluwy.app.agent.learning.TuneHooks.timeoutFactor(a.slug)).toLong()
        val extra = if (a.sensitive) 0 else dev.fluwy.app.agent.learning.TuneHooks.extraRetries(a.slug)
        val key = keyFor(a.urlTemplate).let { if (it == WA_KEY) it else pick(a.urlTemplate, forceKey) }.also { lastKey = it }
        val lite = if (key != WA_KEY && WebApiLitePolicy.eligible(a.code, a.urlTemplate)) WebApiLitePolicy.Settings() else null
        var landed = ""
        val ck = cache.key(a.slug, args).takeIf { cache.cacheable(a.slug, a.name, a.sensitive, args) && onChunk == null }
        ck?.let { cache.get(it) }?.let { return cache.mark(it) }
        // Caminho real da chamada (rede + gravação no cache). Cacheável → passa pelo coalescer com a MESMA key do cache,
        // para que chamadas idênticas em voo reusem este resultado; não-cacheável/escrita roda direto, sem coalescer.
        val runReal: suspend () -> String = { lockFor(key).withLock {
            WebApiLitePolicy.activate(key, lite)
            // Arquivos (api.saveFile…) e stream (api.emit): na área de trabalho do chat que chamou, com token de uso único.
            val fsTok = WebApiFs.begin(workspace ?: defaultWorkspace(), onChunk)
            val h = host(key)
            // Ocupado durante toda a chamada: a frota de WebViews não estaciona a aba no meio de um teste/chamada longa.
            h.busyCalls.incrementAndGet()
            try {
                var first = runLocked(ctx, a, args, timeoutMs0, fsTok, h)
                repeat(extra) { i -> if (!first.contains("\"ok\":true") && dev.fluwy.app.agent.learning.ToolReliability.kindOf(first) == "rede") { kotlinx.coroutines.delay(WebApiRetryPolicy.backoffMs(i)); first = runLocked(ctx, a, args, timeoutMs0, fsTok, host(key)) } }
                // O renderer morreu no meio (queda por memória): leitura repete 1× depois da aba recriada.
                val res = if (!WebApiRetryPolicy.shouldRetry(first, 0, a.slug, a.sensitive)) first else {
                    val warm = WebApiRetryPolicy.classify(first) == WebApiRetryPolicy.Failure.WARMUP
                    runCatching { dev.fluwy.app.diag.ErrorLog.log("webapi", if (warm) "${a.slug}: página ainda aquecendo na 1ª chamada; aguardando ficar pronta e repetindo 1 vez." else "${a.slug}: o motor do browser caiu durante a chamada; repetindo 1 vez com a aba recriada.") }
                    if (warm) { var n = 0; while (n++ < 20 && host(key).runJsQuiet("document.readyState") .trim('"') != "complete") kotlinx.coroutines.delay(250) }
                    kotlinx.coroutines.delay(2_500)
                    runLocked(ctx, a, args, timeoutMs0, fsTok, host(key)).let { r -> if (r.contains("\"ok\":true")) r.replaceFirst("{", "{\"retried\":true,") else r }
                }
                if (res.contains("\"needs_human\":true")) { blockedApi[key] = a; if (lite != null) HumanVerifyTab.loadedLite(key) }
                ck?.let { cache.put(it, res) }
                withRetryAfter(res.let { if (it.contains("\"needs_human\":true") && !it.contains("\"tab\"")) it.replaceFirst("{", "{\"tab\":\"$key\",") else it })
            } finally {
                WebApiFs.end(fsTok); h.busyCalls.decrementAndGet(); h.touchActive()
                // Lite só vale durante a chamada: a aba parada num captcha precisa das imagens/fontes do desafio.
                WebApiLitePolicy.activate(key, null)
                // Aba oculta: Page Lifecycle "freeze" + mídia pausada até a próxima chamada.
                if (key != WA_KEY) { landed = runCatching { WebApiPool.origin(h.currentUrl()) }.getOrDefault(""); runCatching { h.runJsQuiet(WebApiLitePolicy.FREEZE_JS) } }
            }
        } }
        try {
            return if (ck != null) coalescer.run(ck) { runReal() } else runReal()
        } finally { if (key != WA_KEY) release(key, landed); runCatching { WebViewMemory.maybeLog(ctx) } }
    }

    /** Falta de memória: acrescenta retry_after_s para quem chama (fluxo, HTTP local, agente) saber quando tentar. */
    private fun withRetryAfter(res: String): String {
        val sec = WebApiRetryPolicy.retryAfterSec(res) ?: return res
        return if (res.startsWith("{") && !res.contains("\"retry_after_s\"")) res.replaceFirst("{", "{\"retry_after_s\":$sec,") else res
    }

    /** Sem chat (fluxo/endereço local): área de trabalho fixa do Hub, que também tem terminal e arquivos no app. */
    fun defaultWorkspace(): java.io.File = FluwyApp.instance.sandbox.workspaceFor("api-hub")

    private suspend fun runLocked(ctx: Context, a: WebApi, args: JsonObject, timeoutMs0: Long, fsTok: String, h: BrowserHost): String {
        // Com biblioteca injetada (WA-JS) a 1ª carga do WhatsApp Web pode levar ~30 s: mais folga.
        // args.timeout (s) da própria API (ex.: imagem/IA levam 60–120 s) amplia o teto, até 3 min.
        val asked = ((args["timeout"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0).times(1000).toLong()
        val timeoutMs = maxOf(if (a.inject.isNotEmpty()) maxOf(timeoutMs0, 120_000) else timeoutMs0, minOf(asked + 20_000, 180_000))
        val started = System.currentTimeMillis()
        val helpers = helpers(ctx)
        val full = JsonObject(a.params.filter { it.default.isNotBlank() && it.name !in args }.associate { p ->
            p.name to (p.default.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(p.default))
        } + args)
        val argsJs = full.toString()
        var stage = "montar a URL"
        var dismissed: List<String> = emptyList()
        var effectiveUrl: String? = null
        val out = withTimeoutOrNull(timeoutMs) {
            // WhatsApp Web só funciona em modo desktop (no mobile redireciona para /mobile/): força, mesmo com o chip em Mobile.
            val wantDesktop = a.desktop || a.urlTemplate.contains("web.whatsapp.com")
            if (h.ui.value.desktop != wantDesktop) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { runCatching { h.setDesktop(wantDesktop) } }
            // 1) URL pelo template (precisa de uma página qualquer para rodar JS).
            // Template fixo (ex.: WhatsApp): sem ida e volta ao WebView.
            val url = if (!a.urlTemplate.contains("\${")) a.urlTemplate.trim() else {
                val tpl = "(function(){$helpers;const args=$argsJs;return `${a.urlTemplate}`})()"
                // Página anterior pesada/travada (Gmail) não respondia em 15 s: em falha, monta numa página em branco.
                h.runJsQuiet(tpl).trim().takeIf { WebApiRetryPolicy.isHttpUrl(it) } ?: run { h.navigate("about:blank"); h.runJsQuiet(tpl).trim() }
            }
            effectiveUrl = url
            if (!WebApiRetryPolicy.isHttpUrl(url))
                return@withTimeoutOrNull err(a, full, "URL inválida a partir do template: ${url.take(200)}")
            // 2) Carrega com a espera completa do browser do app (redirecionamentos, SPA, conteúdo estável).
            // Mesma página já aberta (ex.: WhatsApp Web carregado): não recarrega — chamadas seguidas ficam instantâneas.
            val here = h.currentUrl()
            // Compara a URL inteira (com a query): antes só o caminho — "?q=outra" reaproveitava a página da consulta antiga.
            fun base(u: String) = u.substringBefore('#').trimEnd('/')
            val vt = !url.contains("web.whatsapp.com")
            // Teste de rascunho sempre navega (resultado nunca vem da página anterior).
            val reused = !(base(here) != base(url) || here.isBlank() || a.name == "teste")
            if (!reused) {
                stage = "carregar $url"
                // Aba virtual: guarda o sessionStorage da origem que sai e restaura o da que entra.
                val from = WebApiPool.origin(here); val to = WebApiPool.origin(url)
                if (vt && from.isNotEmpty() && from != to) runCatching { WebApiPool.saveState(from, h.runJsQuiet(WebApiPool.SNAPSHOT_JS)) }
                val nav = h.navigate(url)
                if (nav.startsWith("ERROR")) return@withTimeoutOrNull err(a, full, nav.lineSequence().first().take(300), url)
                if (vt && from != to) WebApiPool.stateFor(to)?.let { st -> if (h.runJsQuiet(WebApiPool.restoreJs(st)) == "1") h.navigate(url) }
                // A aba precisa estar na origem pedida: sem isso o código rodava na página anterior (ex.: duck.ai no Gmail).
                if (!WebApiPool.sameOrigin(h.currentUrl(), url)) {
                    runCatching { h.runJsQuiet("window.onbeforeunload=null;1") }; h.navigate(url)
                    // Página anterior presa (tradutor, SPA com beforeunload): passa por about:blank e tenta de novo.
                    if (!WebApiPool.sameOrigin(h.currentUrl(), url)) { stage = "sair da página anterior ($from)"; h.navigate("about:blank"); kotlinx.coroutines.delay(300); h.navigate(url) }
                    if (!WebApiPool.sameOrigin(h.currentUrl(), url)) return@withTimeoutOrNull err(a, full, "a aba não saiu de ${WebApiPool.origin(h.currentUrl())} para $to; nada foi executado. Tente de novo em ~30 s.", h.currentUrl())
                }
            } else if (vt) h.runJsQuiet(WebApiLitePolicy.RESUME_JS)
            // Bibliotecas (ex.: WA-JS): baixadas uma vez pelo app e injetadas só se ainda não estão na página.
            suspend fun injectAll(): String? {
                for (lib in a.inject) {
                    stage = "injetar biblioteca $lib"
                    val key = "__inj_" + Integer.toHexString(lib.hashCode())
                    if (h.runJsQuiet("!!window['$key']") == "true") continue
                    val code = library(ctx, lib) ?: return "não consegui baixar a biblioteca $lib"
                    h.evalRaw(code + "\n;window['$key']=true;1", 60_000)
                }
                return null
            }
            injectAll()?.let { return@withTimeoutOrNull err(a, full, it, url) }
            // Intersticial genérico ("continuar na Web", cookies, login opcional): fecha pela escolha mais restritiva.
            if (!url.contains("web.whatsapp.com")) { stage = "fechar intersticiais"; dismissed = InterstitialDismiss.run(h) }
            // WhatsApp: espera o WA-JS ficar pronto; travou (aba antiga, WhatsApp atualizado) → recarrega a página uma vez.
            if (url.contains("web.whatsapp.com") && a.inject.isNotEmpty()) {
                suspend fun waState(ms: Long): String {
                    val t0 = System.currentTimeMillis()
                    while (System.currentTimeMillis() - t0 < ms) {
                        val st = h.runJsQuiet("(function(){if(document.querySelector('canvas[aria-label*=\"QR\"],div[data-ref] canvas,[data-testid=\"qrcode\"]'))return 'qr';return (window.WPP&&WPP.isReady)?'ready':'wait'})()")
                        if (st == "ready" || st == "qr") return st
                        kotlinx.coroutines.delay(400)
                    }
                    return "wait"
                }
                stage = "esperar o WhatsApp Web ficar pronto"
                if (waState(30_000) == "wait") {
                    stage = "recarregar o WhatsApp Web (não ficou pronto)"
                    h.navigate(url)
                    injectAll()?.let { return@withTimeoutOrNull err(a, full, it, url) }
                    if (waState(40_000) == "wait") return@withTimeoutOrNull err(a, full, "WhatsApp Web não ficou pronto nem depois de recarregar (sem internet, página travada ou WA-JS incompatível). Abra o Browser em web.whatsapp.com e confira.", url)
                }
            }
            // Bloqueio anti-robô: não tenta contornar — avisa.
            stage = "checar bloqueio do site"
            suspend fun blockedNow() = if (url.contains("web.whatsapp.com")) "" else h.runJsQuiet("(function(){$helpers;try{return api.blocked()}catch(e){return ''}})()").let { if (it.contains("(sem valor")) "" else it }
            var blocked = blockedNow()
            // Página reaproveitada ainda mostra o desafio antigo (ex.: resolvido no Browser, mesmo cookie store): recarrega 1× e confere.
            if (reused && blocked.isNotBlank() && !blocked.startsWith("ERROR")) { h.navigate(url); blocked = blockedNow() }
            if (blocked.startsWith("ERROR")) blocked = ""
            fun blockedJson() = buildJsonObject {
                runCatching { java.net.URI(url).host?.let { HostPacing.strike(it.removePrefix("www.")) } }
                put("api", a.slug); put("ok", false); put("blocked", true); put("needs_human", true); put("args", full); put("url", url); put("error", blocked)
                put("hint", "O site pediu verificação humana. O usuário pode resolvê-la uma vez no Browser (mesma sessão); depois a API volta a funcionar.")
            }.toString()
            // URL de desafio = bloqueio já; outros sinais só depois da extração (dados reais na página = não é bloqueio).
            if (blocked.isNotBlank() && CaptchaDetect.challengeUrl(h.currentUrl().ifBlank { url })) return@withTimeoutOrNull blockedJson()
            // 3) wait_for
            if (a.waitFor.isNotBlank()) {
                stage = "esperar o seletor wait_for (${a.waitFor})"
                val sel = Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(a.waitFor))
                var n = 0
                while (n++ < 40 && h.runJsQuiet("!!document.querySelector($sel)") != "true") kotlinx.coroutines.delay(250)
            }
            // 4) Código da API — runJs aguarda a Promise e devolve o erro real.
            stage = WebApiRetryPolicy.RUN_STAGE
            val r = h.runJsQuiet("(async()=>{$helpers;const args=$argsJs;api.__tok='$fsTok';try{const r=await (async function(args,api){\n${a.code}\n})(args,api);" +
                "return JSON.stringify({ok:true,url:location.href,data:r===undefined?null:r})}catch(e){return JSON.stringify({ok:false,url:location.href,error:String(e&&e.message||e)})}})()", promiseTimeoutMs = (timeoutMs - 10_000).coerceAtLeast(30_000),
                startTimeoutMs = WebApiRetryPolicy.startTimeoutMs(h !in warmed, timeoutMs - (System.currentTimeMillis() - started))).also { warmed.add(h) }
            WebApiRetryPolicy.startTimeoutError(r)?.let { return@withTimeoutOrNull err(a, full, it, url) }
            val o = runCatching { json.parseToJsonElement(r).jsonObject }.getOrNull()
                ?: return@withTimeoutOrNull err(a, full, "o código não devolveu JSON: ${r.take(300)}", url)
            val codeOk = o["ok"]?.jsonPrimitive?.contentOrNull == "true"
            var nRes = WebApiEmptyResult.countItems(o["data"])
            // SPA ainda montando a lista (sinal de bloqueio ambíguo, URL não é de desafio): espera estabilizar e confere de novo.
            if (blocked.isNotBlank() && nRes == 0 && !CaptchaDetect.challengeUrl(o["url"]?.jsonPrimitive?.contentOrNull ?: url)) {
                stage = "esperar a página terminar de montar"
                kotlinx.coroutines.delay(2_500)
                blocked = blockedNow().let { if (it.startsWith("ERROR")) "" else it }
            }
            when (CaptchaDetect.decide(blocked, o["url"]?.jsonPrimitive?.contentOrNull ?: url, codeOk, nRes)) {
                CaptchaDetect.Verdict.BLOCKED -> return@withTimeoutOrNull blockedJson()
                CaptchaDetect.Verdict.WARN -> runCatching { dev.fluwy.app.diag.ActivityLog.write("webapi", "${a.slug}: sinal \"$blocked\" ignorado — a página trouxe $nRes resultado(s)") }
                CaptchaDetect.Verdict.OK -> {}
            }
            if (!codeOk) return@withTimeoutOrNull err(a, full, o["error"]?.jsonPrimitive?.contentOrNull ?: "erro no código", o["url"]?.jsonPrimitive?.contentOrNull)
            envelope(a, full, o["url"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["data"], System.currentTimeMillis() - started, dismissed)
        }
        val res = (out ?: err(a, full, "tempo esgotado (${timeoutMs / 1000}s) na etapa: " + WebApiRetryPolicy.stageLabel(stage, timedOut = true)))
            .let { r -> effectiveUrl?.takeIf { r.startsWith("{") && !r.contains("\"requested_url\"") }?.let { u -> r.replaceFirst("{", "{\"requested_url\":" + JsonPrimitive(u) + ",") } ?: r }
        val ok = res.contains("\"ok\":true")
        val count = runCatching { (Json.parseToJsonElement(res).jsonObject["results"] as? kotlinx.serialization.json.JsonArray)?.size?.toString() }.getOrNull()
            ?: Regex("\"count\":(\\d+)").find(res)?.groupValues?.get(1) ?: "sem campo results"
        val empty = ok && runCatching { WebApiEmptyResult.isEmpty(Json.parseToJsonElement(res).jsonObject) }.getOrDefault(false)
        dev.fluwy.app.diag.ActivityLog.webApi(a.slug, ok, System.currentTimeMillis() - started,
            Regex("\"url\":\"([^\"]*)").find(res)?.groupValues?.get(1) ?: "-",
            (if (ok) "args=$argsJs resultados=${count ?: "?"}" else "args=$argsJs etapa=$stage erro=" + (Regex("\"error\":\"([^\"]*)").find(res)?.groupValues?.get(1) ?: "")) +
                (if (dismissed.isNotEmpty()) " intersticiais=" + dismissed.joinToString(" · ") else ""), empty)
        if (!ok) runCatching { dev.fluwy.app.diag.ErrorLog.log("webapi", "${a.slug} falhou na etapa \"${WebApiRetryPolicy.stageLabel(stage, out == null || res.contains("timeout"))}\": " + res.take(600), null, a.slug) }
        return res
    }

    /** Descoberta de API para o criador: carrega a página, rola e devolve requisições de dados + estados JSON embutidos. */
    suspend fun probe(url: String, pattern: String, desktop: Boolean): String = lock.withLock {
        val h = host()
        kotlinx.coroutines.withTimeoutOrNull(70_000) {
            if (h.ui.value.desktop != desktop) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { runCatching { h.setDesktop(desktop) } }
            val nav = h.navigate(url)
            if (nav.startsWith("ERROR")) return@withTimeoutOrNull "ERRO ao abrir: " + nav.take(300)
            kotlinx.coroutines.delay(2500)
            h.runJsQuiet("(function(){window.scrollTo(0,document.body.scrollHeight/2);return 1})()")
            kotlinx.coroutines.delay(1500)
            val pat = JsonPrimitive(pattern).toString()
            h.runJsQuiet("(async()=>{${helpers(FluwyApp.instance)};return JSON.stringify(await api.probe($pat||'',8),null,1)})()", promiseTimeoutMs = 45_000)
        } ?: "ERRO: a descoberta passou de 70 s"
    }

    /** Requisições fetch/XHR que a página da API fez (para o criador enxergar de onde vêm os dados). */
    suspend fun network(): String { val k = lastKey; return lockFor(k).withLock {
        host(k).runJs("(function(){var seen={};return performance.getEntriesByType('resource').filter(function(e){return /fetch|xmlhttprequest/.test(e.initiatorType)})" +
            ".map(function(e){return e.initiatorType+' '+Math.round(e.transferSize/1024)+'KB '+e.name}).filter(function(x){var k=x.split('?')[0];if(seen[k])return false;seen[k]=1;return true}).slice(-30).join('\\n')})()")
    } }

    /** Tráfego fetch/XHR capturado na aba da última chamada (método, headers, corpo e resposta) — criação guiada. */
    suspend fun captured(): List<WebApiGuidedCreate.Captured> { val k = lastKey; if (!FluwyApp.instance.openBrowsers().containsKey(k)) return emptyList(); return lockFor(k).withLock {
        val h = host(k)
        // 1º: canal WebMessageListener (requisição↔resposta correlacionadas por id); 2º: fila da página + índice do shouldInterceptRequest.
        val viaBridge = NetCaptureStore.exchanges(k, h.activeTabId).filter { it.kind == "fetch" || it.kind == "xhr" }
        if (viaBridge.isNotEmpty()) return@withLock viaBridge.map { e -> WebApiGuidedCreate.Captured(e.method, e.url, e.requestHeaders, e.requestBody, e.status, e.responseBody) }
        runCatching { h.mergeCapturedNetwork() }
        h.net.value.filter { it.tabId == h.activeTabId && !it.mainFrame }.map { e ->
            WebApiGuidedCreate.Captured(e.method, e.url, e.requestHeaders, e.requestBody, e.status, e.responseBody) }
    } }

    /** HAR-like (segredos redigidos) do tráfego da aba da última chamada, para inspeção e para o gerador http. */
    fun har(): String = lastKey.let { k -> FluwyApp.instance.openBrowsers()[k]?.let { h -> NetCapture.har(NetCaptureStore.exchanges(k, h.activeTabId)) } ?: NetCapture.har(emptyList()) }

    /** browser_network sem nada no browser da conversa: mostra a aba do pool de Web API onde os testes rodaram. */
    suspend fun networkSummary(filter: String): String { val k = lastKey
        if (!FluwyApp.instance.openBrowsers().containsKey(k)) return "Nenhuma requisição registrada."
        return "(aba da Web API $k, onde webapi_test/webapi_call rodaram)\n" + lockFor(k).withLock { host(k).networkSummary(filter) } }

    /** Baixa (e guarda por 24 h) uma biblioteca JS de URL https. */
    private suspend fun library(ctx: Context, url: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (!url.startsWith("https://")) return@withContext null
        val f = java.io.File(java.io.File(ctx.filesDir, "webapi-libs").apply { mkdirs() }, Integer.toHexString(url.hashCode()) + ".js")
        if (f.isFile && f.length() > 1000 && System.currentTimeMillis() - f.lastModified() < 24 * 3_600_000L) return@withContext f.readText()
        runCatching {
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
            FluwyApp.instance.proxyHttpClient(dev.fluwy.app.proxy.ProxyScope.BROWSER, okhttp3.OkHttpClient()).newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                r.body!!.string().also { if (it.length > 1000) f.writeText(it) }
            }
        }.getOrElse { if (f.isFile) f.readText() else null }
    }

    private fun envelope(a: WebApi, args: JsonObject, url: String, data: JsonElement?, ms: Long, dismissed: List<String> = emptyList()): String = buildJsonObject {
        put("api", a.slug); put("ok", true); put("args", args); put("url", url)
        if (dismissed.isNotEmpty()) put("interstitials_closed", kotlinx.serialization.json.JsonArray(dismissed.map { JsonPrimitive(it) }))
        put("updated_at", java.time.Instant.now().toString()); put("took_ms", ms)
        // Objeto devolvido pelo código entra no nível de cima (results, count, has_more, next_page…); outros tipos em "data".
        if (data is JsonObject) data.forEach { (k, v) -> if (k !in setOf("api", "ok", "args", "url")) put(k, v) }
        else put("data", data ?: kotlinx.serialization.json.JsonNull)
    }.toString()

    private fun err(a: WebApi, args: JsonObject, msg: String, url: String? = null): String = buildJsonObject {
        put("api", a.slug); put("ok", false); put("args", args); url?.let { put("url", it) }; put("error", msg.take(500))
    }.toString()
}
