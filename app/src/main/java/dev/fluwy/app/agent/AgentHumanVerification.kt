package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.StepStatus

/**
 * Web API parou numa verificação humana (`needs_human:true`): mostra no chat o cartão de "Resolver verificação"
 * (mesmo fluxo de login do Browser, mesma sessão/cookies). O usuário resolve uma vez e a chamada pode ser repetida.
 * O app nunca resolve nem contorna captcha.
 */
internal fun AgentRunner.requestHumanVerification(sessionId: String, output: String) {
    if (!output.contains("\"needs_human\":true")) return
    val url = Regex("\"url\":\"([^\"]+)\"").find(output)?.groupValues?.get(1).orEmpty()
    val domain = dev.fluwy.app.browser.BrowserPolicies.hostOf(url).removePrefix("www.")
    if (domain.isBlank()) return
    val items = store.session(sessionId)?.items.orEmpty()
    if (items.takeLast(40).any { it is ChatItem.Step && it.tool == "login_needed" && it.args.contains(domain) }) return
    val login = store.state.value.browserLogins.firstOrNull { dev.fluwy.app.browser.BrowserPolicies.domainMatches(domain, it.domain) }
        ?: dev.fluwy.app.data.BrowserLogin(name = "Verificação · $domain", url = url, domain = domain).also { store.upsertBrowserLogin(it) }
    store.addItem(sessionId, ChatItem.Step(tool = "login_needed", title = "$domain pede verificação humana",
        args = "${login.id}|$domain", result = "Toque para resolver a verificação uma vez no Browser; depois a API volta a funcionar.", status = StepStatus.OK))
    runCatching { notifyLoginNeeded(sessionId, domain) }
}
