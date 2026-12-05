package dev.fluwy.app.lince

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.browser.CaptchaDetect
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Degrau 2 do Lince: navegador real e invisível. É um browser do app como outro qualquer (chave [KEY]): mesmo
 * Chromium, mesmo UA, mesmo perfil de cookies das contas do usuário e o mesmo "palco" que mantém a página viva com o
 * app em segundo plano — por isso o site vê um Chrome de verdade num celular de verdade, sem nada falsificado.
 * Separado do browser do agente: ler uma página aqui nunca mexe na aba em que o agente está interagindo.
 */
object LinceRender {
    const val KEY = "__lince__"
    private val lock = Mutex()

    sealed class Result {
        data class Page(val url: String, val title: String, val html: String, val warning: String = "") : Result()
        /** Desafio que pede um humano (captcha visível). A página fica aberta na aba [KEY] para o Resolver. */
        data class Challenge(val url: String, val reason: String) : Result()
        data class Failed(val error: String) : Result()
    }

    private fun host() = FluwyApp.instance.browserFor(KEY)

    /** Rolagem com ritmo humano: passos irregulares, pausas variadas, volta ao topo (dispara lazy-load). */
    private const val HUMAN_SCROLL_JS = "new Promise(function(done){try{var h=Math.max(document.body?document.body.scrollHeight:0,document.documentElement.scrollHeight)," +
        "v=window.innerHeight||800,steps=Math.min(5,Math.max(1,Math.ceil(h/v)-1)),i=0;" +
        "function step(){if(i++>=steps){setTimeout(function(){window.scrollTo(0,0);done('ok')},250+Math.random()*300);return}" +
        "window.scrollBy(0,v*(0.55+Math.random()*0.35));setTimeout(step,280+Math.random()*520)}step()}catch(e){done('err')}})"

    private const val EXTRACT_JS = "JSON.stringify({url:location.href,title:document.title||'',html:(document.documentElement?document.documentElement.outerHTML:'').slice(0,3000000)," +
        "chars:(document.body?document.body.innerText.length:0)})"

    suspend fun load(url: String, humanScroll: Boolean = true, waitMs: Long = 14_000): Result = lock.withLock {
        val h = host()
        val nav = runCatching { h.navigate(url) }.getOrElse { return@withLock Result.Failed("navegador indisponível (${it.javaClass.simpleName})") }
        if (nav.startsWith("ERROR") || nav.contains("browser indisponível")) return@withLock Result.Failed(nav.lineSequence().first().take(200))
        // Desafios automáticos (Cloudflare "Just a moment") se resolvem sozinhos num navegador real: espera em vez de desistir.
        val deadline = System.currentTimeMillis() + waitMs
        var reason: String? = challenge()
        while (reason != null && LinceLadder.autoPassing(reason) && System.currentTimeMillis() < deadline) {
            delay(1_500); reason = challenge()
        }
        if (humanScroll) runCatching { h.runJsQuiet(HUMAN_SCROLL_JS, promiseTimeoutMs = 8_000) }
        val raw = runCatching { h.runJsQuiet(EXTRACT_JS, promiseTimeoutMs = 10_000) }.getOrDefault("")
        val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return@withLock Result.Failed("não consegui ler a página (${raw.take(120)})")
        val finalUrl = o["url"]?.jsonPrimitive?.contentOrNull ?: url
        val chars = o["chars"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        reason = challenge()
        // Sinal de captcha só vale se a página for o desafio ou se não veio conteúdo de verdade (selo do reCAPTCHA v3 não conta).
        when (CaptchaDetect.decide(reason.orEmpty(), finalUrl, extractedOk = chars > 1500, results = chars)) {
            CaptchaDetect.Verdict.BLOCKED -> Result.Challenge(finalUrl, reason.orEmpty())
            CaptchaDetect.Verdict.WARN -> Result.Page(finalUrl, o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["html"]?.jsonPrimitive?.contentOrNull.orEmpty(), "sinal de verificação na página ($reason), mas o conteúdo carregou")
            CaptchaDetect.Verdict.OK -> Result.Page(finalUrl, o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["html"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
    }

    /** HTML da aba ATIVA de outro browser (ex.: o do agente): integra a navegação interativa com a leitura do Lince. */
    suspend fun fromBrowser(browser: dev.fluwy.app.browser.BrowserHost): Result {
        val raw = runCatching { browser.runJsQuiet(EXTRACT_JS, promiseTimeoutMs = 10_000) }.getOrDefault("")
        val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return Result.Failed("o browser não tem página aberta")
        val url = o["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!url.startsWith("http")) return Result.Failed("o browser não tem página aberta")
        return Result.Page(url, o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["html"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }

    /** Motivo do desafio visível na aba do Lince, ou null. */
    private suspend fun challenge(): String? {
        val raw = runCatching { host().runJsQuiet(CaptchaDetect.SIGNALS_JS) }.getOrNull() ?: return null
        return CaptchaDetect.parse(raw)?.let { CaptchaDetect.detect(it) }
    }
}
