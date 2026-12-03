package dev.fluwy.app.agent

import dev.fluwy.app.agent.AgentRunner.ToolResult
import dev.fluwy.app.browser.WebApiGuidedCreate
import dev.fluwy.app.browser.WebApiGuidedCreate.Stage
import dev.fluwy.app.browser.WebApiHttpGuard
import dev.fluwy.app.browser.WebApiHub
import dev.fluwy.app.browser.WebApiPromotion
import dev.fluwy.app.browser.WebApiRunner
import dev.fluwy.app.browser.WebApiSchema
import dev.fluwy.app.data.WebApi
import kotlinx.serialization.json.JsonObject

/**
 * webapi_promote sem http: criação guiada a partir do tráfego real da aba (ver [WebApiGuidedCreate]).
 * (a) roda a versão browser e captura fetch/XHR da aba → (b) candidatas http GET/POST parametrizadas, tokens por refresh
 * → (c) browser como fallback → (d) testa todas com os args de exemplo → (e) promove a melhor → (f) salva com schema
 * de entrada (params) e de saída validados. Cada etapa com erro acionável; nada de contornar captcha, UA falso ou proxy rotativo.
 */
internal suspend fun AgentRunner.webApiGuidedPromote(sessionId: String, api: WebApi, a: JsonObject): ToolResult {
    val log = ArrayList<WebApiGuidedCreate.Step>()
    fun report(head: String) = ToolResult(head + "\n" + log.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + "[" + it.stage.label + "] " + it.detail })
    val args0 = webApiArgs(a["args"]) ?: return ToolResult("ERRO: args precisa ser um objeto JSON com valores de exemplo que tragam resultados.")
    val (args, argErr) = WebApiSchema.check(api, args0)
    if (argErr != null) return ToolResult("ERRO [schema de entrada]: $argErr")
    val secrets = { k: String -> SecretVault.resolve(sessionId, k) }
    // (a) + (c): a versão browser é a candidata de fallback e gera o tráfego capturado na aba do pool.
    val browser = WebApiGuidedCreate.Trial("browser", WebApiHub.execute(ctx, api.copy(mode = "browser"), args, workspace(sessionId), secrets = secrets))
    if (browser.needsHuman) {
        requestHumanVerification(sessionId, browser.out, api.slug, args.toString())
        return ToolResult(WebApiGuidedCreate.advice(Stage.TEST, "o site pediu verificação humana; resolva no card e repita (o app não contorna captcha)"))
    }
    log += WebApiGuidedCreate.Step(Stage.TEST, browser.ok, "browser: " + if (browser.ok) "passou" else dev.fluwy.app.browser.WebApiPackage.failureReason(browser.out))
    val pageUrl = Regex("\"url\":\"([^\"]+)\"").find(browser.out)?.groupValues?.get(1) ?: api.urlTemplate
    val captured = WebApiRunner.captured()
    log += WebApiGuidedCreate.Step(Stage.CAPTURE, captured.isNotEmpty(), "${captured.size} requisição(ões) fetch/XHR na aba")
    // HAR-like (segredos redigidos) para inspeção + resumo dos endpoints agrupados (template, paginação, busca, tokens).
    runCatching { java.io.File(workspace(sessionId), ".fluwy/out/${api.slug}.har.json").apply { parentFile?.mkdirs() }.writeText(WebApiRunner.har())
        log += WebApiGuidedCreate.Step(Stage.CAPTURE, true, "HAR: .fluwy/out/${api.slug}.har.json") }
    val xs = captured.map { dev.fluwy.app.browser.NetCapture.Exchange(it.url, it.method, it.url, requestHeaders = it.requestHeaders, requestBody = it.requestBody, status = it.status, responseBody = it.responseBody) }
    dev.fluwy.app.browser.NetCapture.group(dev.fluwy.app.browser.NetCapture.useful(xs, pageUrl)).take(5).forEach { e ->
        log += WebApiGuidedCreate.Step(Stage.CAPTURE, true, "${e.method} ${e.template.take(140)} ×${e.count}" +
            (if (e.pageParams.isNotEmpty()) " paginação=" + e.pageParams.joinToString() else "") + (if (e.searchParams.isNotEmpty()) " busca=" + e.searchParams.joinToString() else "") +
            (if (e.tokens.isNotEmpty()) " tokens=" + e.tokens.entries.joinToString { it.key + "←" + it.value } else ""))
    }
    val cands = WebApiGuidedCreate.candidates(captured, pageUrl)
    if (captured.isEmpty()) log += WebApiGuidedCreate.Step(Stage.CAPTURE, false, WebApiGuidedCreate.advice(Stage.CAPTURE, "nada capturado"))
    else if (cands.isEmpty()) log += WebApiGuidedCreate.Step(Stage.CANDIDATE, false, WebApiGuidedCreate.advice(Stage.CANDIDATE, "sem endpoint JSON do mesmo site"))
    // (b) + (d): candidatas http testadas com os mesmos args.
    var bestHttp: Pair<WebApiGuidedCreate.Trial, dev.fluwy.app.data.WebApiHttpSpec>? = null
    for ((c, path) in cands) {
        val spec = WebApiGuidedCreate.specFor(c, path, args, pageUrl)
        val errs = WebApiHttpGuard.checkSpec(spec)
        if (errs.isNotEmpty()) { log += WebApiGuidedCreate.Step(Stage.CANDIDATE, false, "${spec.method} ${spec.url.take(120)}: " + errs.joinToString("; ")); continue }
        if (!WebApiGuidedCreate.readLike(spec)) { log += WebApiGuidedCreate.Step(Stage.CANDIDATE, false, "${spec.method} ${spec.url.take(120)}: parece ação com efeito fora do app; ignorada"); continue }
        val t = WebApiGuidedCreate.Trial("http", WebApiHub.execute(ctx, WebApi(slug = api.slug, name = api.name, urlTemplate = spec.url, code = "", params = api.params, mode = "http", http = spec),
            args, workspace(sessionId), secrets = secrets))
        val same = browser.ok && t.ok && WebApiPromotion.compare(browser.out, t.out).ok
        log += WebApiGuidedCreate.Step(Stage.TEST, t.ok, "http ${spec.method} ${spec.url.take(120)}: " + when {
            t.needsHuman -> "verificação humana (mantido browser)"; same -> "passou com os mesmos dados"; t.ok -> "passou, dados diferentes do browser"
            else -> dev.fluwy.app.browser.WebApiPackage.failureReason(t.out) })
        if (t.ok && (same || !browser.ok)) { bestHttp = t to spec; break }
    }
    // (e) promove a melhor.
    val best = WebApiGuidedCreate.pick(bestHttp?.first, browser) { b, h -> WebApiPromotion.compare(b, h).ok }
        ?: return report(WebApiGuidedCreate.advice(Stage.PROMOTE, "nenhuma candidata passou"))
    // (f) schema de saída validado.
    val schema = WebApiGuidedCreate.outputSchema(best.out)
    if (schema.isEmpty()) return report(WebApiGuidedCreate.advice(Stage.SCHEMA, "resultado sem campos"))
    log += WebApiGuidedCreate.Step(Stage.SCHEMA, true, "saída: " + schema.entries.take(12).joinToString { it.key + ":" + it.value })
    val base = store.state.value.webApis.firstOrNull { it.slug == api.slug } ?: api
    val http = bestHttp?.takeIf { best.kind == "http" }?.second
    store.upsertWebApi(if (http != null) base.copy(builtin = false, mode = "http", http = http, outputSchema = schema, source = "ia")
        else base.copy(builtin = false, outputSchema = schema))
    log += WebApiGuidedCreate.Step(Stage.PROMOTE, true, if (http != null) "promovida para http" else "mantida em browser (melhor candidata)")
    return report(if (http != null) "OK: ${api.slug} agora roda em mode=http." else "OK: ${api.slug} continua em browser.")
}

