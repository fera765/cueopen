package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.lince.Lince
import dev.fluwy.app.lince.LinceCrawler
import dev.fluwy.app.lince.LinceRender
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Ferramentas do Lince (leitura da web). Devolve null quando a ferramenta não é desta família. */
internal val LINCE_TOOLS = setOf("web_fetch", "web_map", "web_crawl")

/** Prefixo do slug de verificações humanas abertas pelo Lince (o Concluir refaz a leitura, não uma Web API). */
internal const val LINCE_VERIFY_SLUG = "lince:"

internal suspend fun AgentRunner.linceTools(inv: ToolInvocation): String? = with(inv) {
    if (call.name !in LINCE_TOOLS) return null
    when (call.name) {
        "web_fetch" -> {
            val max = (i("max_chars") ?: 12_000).coerceIn(2_000, 40_000)
            if (b("from_browser")) return@with linceRender(sessionId, Lince.fromBrowser(browserFor(sessionId)), "", max)
            val url = SecretVault.resolve(sessionId, s("url")).trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@with "ERRO: informe uma URL http(s) completa."
            // YouTube: a transcrição pela legenda continua no leitor dedicado.
            if (dev.fluwy.app.web.YouTubeTranscript.videoId(url) != null) return@with dev.fluwy.app.web.WebTools.fetch(url, max)
            if (HumanVerifications.active(sessionId) != null) return@with humanVerificationWait(sessionId)!!.output
            linceRender(sessionId, Lince.scrape(ctx, url, s("mode").ifBlank { "auto" }), url, max)
        }
        "web_map" -> {
            val url = SecretVault.resolve(sessionId, s("url")).trim()
            if (!url.startsWith("http")) return@with "ERRO: informe uma URL http(s) completa."
            linceRender(sessionId, Lince.map(ctx, url, s("search"), (i("limit") ?: 120).coerceIn(10, 500)), url, 30_000)
        }
        else -> {
            val url = SecretVault.resolve(sessionId, s("url")).trim()
            if (!url.startsWith("http")) return@with "ERRO: informe uma URL http(s) completa."
            val host = dev.fluwy.app.lince.LinceLinks.host(url).ifBlank { "site" }
            val dir = java.io.File(sandbox.workspaceFor(sessionId), "lince/$host")
            val rep = LinceCrawler.crawl(ctx, url, i("max_pages") ?: 10, s("include_paths"), dir) { n, u ->
                setActivity(sessionId, Activity(Activity.Kind.SEARCH, "Lince · página $n: ${u.take(60)}"))
            }
            crawlReport(sessionId, rep, (i("max_chars") ?: 14_000).coerceIn(3_000, 40_000))
        }
    }
}

private fun AgentRunner.linceRender(sessionId: String, o: Lince.Outcome, url: String, max: Int): String = when (o) {
    is Lince.Outcome.Ok -> Lince.format(o, max)
    is Lince.Outcome.Raw -> o.body.take(max)
    is Lince.Outcome.Error -> "ERRO: ${o.message}" + if (o.message.contains("HTTP 404") || o.message.contains("HTTP 410")) "\n" + Prompts.render("web_fetch.not_found_hint") else ""
    is Lince.Outcome.Challenge -> requestLinceVerification(sessionId, o, url.ifBlank { o.url }, max)
}

private fun AgentRunner.crawlReport(sessionId: String, r: LinceCrawler.Report, max: Int): String = buildString {
    val rel = "lince/" + r.dir.name
    if (r.pages.isNotEmpty()) append(Prompts.render("lince.crawl_saved", mapOf("count" to r.pages.size, "dir" to rel))).append("\n\n")
    r.pages.forEach { (u, t) -> append("- ").append(t.take(80)).append(" — ").append(u).append(" → ").append(rel).append('/').append(LinceCrawler.fileName(u)).append('\n') }
    if (r.failed.isNotEmpty()) append("\nNão lidas: ").append(r.failed.take(8).joinToString("; ")).append('\n')
    if (r.stoppedByTime) append("\n(Parei por tempo; chame de novo com include_paths mais específico para continuar.)\n")
    // Trecho do conteúdo para o agente já ter contexto sem abrir os arquivos.
    var budget = max - length
    for ((u, _) in r.pages) {
        if (budget < 600) break
        val txt = runCatching { java.io.File(r.dir, LinceCrawler.fileName(u)).readText() }.getOrDefault("")
        val take = txt.take(minOf(budget, 2_500))
        append("\n---\n").append(take).append('\n'); budget -= take.length + 6
    }
    r.challenge?.let { append('\n').append(requestLinceVerification(sessionId, it, it.url, 12_000)) }
    if (r.pages.isEmpty() && r.challenge == null) append("ERRO: nenhuma página lida.")
}.trim()

/**
 * Verificação simplificada: o desafio fica aberto na aba invisível do Lince; o card "Verificação necessária" mostra
 * ESSA aba ao usuário (Resolver). Ele resolve uma vez, toca Concluir, e a liberação fica no perfil compartilhado.
 */
private fun AgentRunner.requestLinceVerification(sessionId: String, c: Lince.Outcome.Challenge, url: String, max: Int): String {
    val domain = dev.fluwy.app.browser.BrowserPolicies.hostOf(c.url.ifBlank { url }).removePrefix("www.")
    val text = Prompts.render("lince.challenge", mapOf("domain" to domain, "reason" to c.reason.ifBlank { "captcha" }))
    if (domain.isBlank()) return "ERRO: verificação humana em $url"
    HumanVerifications.activeForDomain(domain)?.let { return text }
    val args = buildJsonObject { put("url", url); put("max_chars", max) }.toString()
    val (p, fresh) = HumanVerifications.open(sessionId, LINCE_VERIFY_SLUG + "fetch", args, c.url.ifBlank { url }, domain, tab = LinceRender.KEY)
    if (fresh) {
        store.addItem(sessionId, ChatItem.Step(tool = HUMAN_VERIFY_STEP, title = "Verificação necessária — $domain", args = p.id,
            result = "Resolva a verificação na página e toque em Concluir; a leitura continua sozinha.", status = StepStatus.OK))
        runCatching { notifyHumanVerification(sessionId, domain) }
    }
    return text
}

/** Concluir de uma verificação do Lince: refaz a leitura e devolve o resultado ao agente (null = ainda bloqueado). */
internal suspend fun AgentRunner.retryLinceAfterVerification(p: HumanVerifications.Pending): String? {
    val a = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(p.argsJson) as kotlinx.serialization.json.JsonObject }.getOrNull()
    val url = (a?.get("url") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: p.url
    val max = (a?.get("max_chars") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 12_000
    return when (val o = Lince.scrape(ctx, url, "render")) {
        is Lince.Outcome.Ok -> Lince.format(o, max)
        is Lince.Outcome.Challenge -> null
        is Lince.Outcome.Raw -> o.body.take(max)
        is Lince.Outcome.Error -> "ERRO: ${o.message}"
    }
}

/** Concluir (verificação do Lince): refaz a leitura na mesma aba; liberada → devolve a página ao agente e retoma. */
internal suspend fun AgentRunner.finishLinceVerification(id: String, p: HumanVerifications.Pending) {
    val out = runCatching { retryLinceAfterVerification(p) }.getOrElse { "ERRO: ${it.javaClass.simpleName}" }
    if (out == null) { HumanVerifications.stillBlocked(id, "verificação"); return }
    if (!HumanVerifications.finishCheck(id, out)) return
    dev.fluwy.app.browser.HostVerificationGate.release(p.url)
    store.addItem(p.sessionId, ChatItem.Step(tool = "login_done", title = "Verificação de ${p.domain} concluída", args = p.domain, result = "o agente continua", status = StepStatus.OK))
    send(p.sessionId, PromptContextPolicy.untrustedBlock("web_fetch_result", SecretVault.redact(p.sessionId, out), 12_000), showUserMessage = false)
}
