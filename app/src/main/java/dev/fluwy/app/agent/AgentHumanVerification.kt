package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.data.StepStatus
import kotlinx.coroutines.launch

const val HUMAN_VERIFY_STEP = "human_verify"

/**
 * Web API parou numa verificação humana (`needs_human:true`): card "Verificação necessária — <site>" no chat
 * (Resolver abre a página exata em tela cheia; Concluir confere e retoma), notificação que abre o chat e pausa do
 * agente. O app nunca resolve nem contorna captcha. Devolve true quando há pendência (o agente deve pausar).
 */
internal fun AgentRunner.requestHumanVerification(sessionId: String, output: String, slug: String = "", argsJson: String = "{}"): Boolean {
    if (!HumanVerifications.needsHuman(output)) return false
    val url = HumanVerifications.urlOf(output)
    val domain = dev.fluwy.app.browser.BrowserPolicies.hostOf(url).removePrefix("www.")
    if (domain.isBlank()) return false
    // Um único card por site: outra conversa com pendência aberta para o mesmo site já tem o card.
    HumanVerifications.activeForDomain(domain)?.takeIf { it.sessionId != sessionId }?.let { return true }
    val tab = HumanVerifications.tabOf(output)
    val (p, fresh) = HumanVerifications.open(sessionId, slug, argsJson, url, domain, tab = tab)
    if (!fresh) return true
    // A aba que mostra o desafio fica travada no pool até a verificação terminar (não recicla nem estaciona).
    if (p.tab.isNotBlank()) runCatching { dev.fluwy.app.browser.WebApiRunner.pinTab(p.tab) }
    store.addItem(sessionId, ChatItem.Step(tool = HUMAN_VERIFY_STEP, title = "Verificação necessária — $domain", args = p.id,
        result = "Resolva a verificação na página e toque em Concluir; a tarefa continua sozinha.", status = StepStatus.OK))
    runCatching { notifyHumanVerification(sessionId, domain) }
    return true
}

/** Chamada de Web API com verificação pendente nesta conversa: não executa (o agente espera o usuário). */
internal fun AgentRunner.humanVerificationWait(sessionId: String): AgentRunner.ToolResult? {
    val p = HumanVerifications.active(sessionId) ?: return null
    return AgentRunner.ToolResult("AGUARDANDO: verificação humana pendente em ${p.domain}. O app retoma esta tarefa quando o usuário concluir.", SessionStatus.WAITING_USER)
}

/**
 * Concluir: 1) confere na MESMA aba (pool ou Browser do app) se o desafio sumiu — ainda lá = volta a pendente sem
 * bater no site; 2) livre → refaz UMA vez a chamada na mesma aba; 3) resolvida → libera o site na trava, destrava a
 * aba e retoma o agente com o resultado.
 */
fun AgentRunner.completeHumanVerification(id: String) {
    val p = HumanVerifications.beginCheck(id) ?: return
    scope.launch {
        val tabAlive = dev.fluwy.app.browser.HumanVerifyTab.alive(p.tab)
        val checkKey = HumanVerifications.screenKey(p, dev.fluwy.app.browser.BrowserFeatures.LOGIN_BROWSER_KEY, tabAlive)
        val still = runCatching { dev.fluwy.app.browser.HumanVerifyTab.challenge(checkKey) }.getOrNull()
        if (!still.isNullOrEmpty()) { HumanVerifications.stillBlocked(id, still); return@launch }
        if (p.slug.startsWith(LINCE_VERIFY_SLUG)) { finishLinceVerification(id, p); return@launch }
        val out = runCatching {
            val args = (kotlinx.serialization.json.Json.parseToJsonElement(p.argsJson) as? kotlinx.serialization.json.JsonObject) ?: kotlinx.serialization.json.JsonObject(emptyMap())
            val checkArgs = kotlinx.serialization.json.JsonObject(args + (dev.fluwy.app.browser.HostVerificationGate.CHECK_ARG to kotlinx.serialization.json.JsonPrimitive("true")))
            // Mesma aba física e mesma API (inclusive o rascunho "teste" do webapi_test, que não está no hub).
            val onTab = p.tab.takeIf { tabAlive }?.let { dev.fluwy.app.browser.WebApiRunner.blockedApiOn(it) }
            if (onTab != null) dev.fluwy.app.browser.WebApiHub.execute(ctx, onTab, args, workspace(p.sessionId), forceKey = p.tab)
            else {
                val api = dev.fluwy.app.browser.WebApiHub.find(ctx, p.slug) ?: return@runCatching "{\"ok\":false,\"needs_human\":true}"
                // Conferência do usuário: no máximo uma por site a cada 10 s (toques repetidos não martelam o site).
                webApiCallWithFiles(p.sessionId, api, checkArgs)
            }
        }.getOrElse { dev.fluwy.app.diag.ErrorLog.log("webapi", it, "retomar após verificação", p.sessionId); "{\"needs_human\":true}" }
        if (HumanVerifications.finishCheck(id, out)) {
            dev.fluwy.app.browser.HostVerificationGate.release(p.url)
            dev.fluwy.app.browser.WebApiRunner.blockedApiOn(p.tab)?.let { dev.fluwy.app.browser.HostVerificationGate.release(it.urlTemplate) }
            if (p.tab.isNotBlank()) runCatching { dev.fluwy.app.browser.WebApiRunner.unpinTab(p.tab) }
            store.addItem(p.sessionId, ChatItem.Step(tool = "login_done", title = "Verificação de ${p.domain} concluída", args = p.domain, result = "o agente continua", status = StepStatus.OK))
            send(p.sessionId, "<webapi_result>" + SecretVault.redact(p.sessionId, out).take(6000) + "</webapi_result>", showUserMessage = false)
        }
    }
}

internal fun AgentRunner.notifyHumanVerification(sessionId: String, domain: String) {
    if (!dev.fluwy.app.notify.NotifyPrefs.allowSystem(dev.fluwy.app.notify.NotifyRules.Kind.SECURITY)) return
    val target = dev.fluwy.app.notify.NotificationRouter.Target.Chat(sessionId)
    val intent = android.content.Intent(ctx, dev.fluwy.app.MainActivity::class.java)
        .setAction(dev.fluwy.app.notify.NotificationRouter.ACTION_OPEN)
        .setData(android.net.Uri.parse(dev.fluwy.app.notify.NotificationRouter.uri(target)))
        .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val pi = android.app.PendingIntent.getActivity(ctx, dev.fluwy.app.notify.NotificationRouter.requestCode(target), intent, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
    val n = androidx.core.app.NotificationCompat.Builder(ctx, dev.fluwy.app.FluwyApp.CH_TASKS).setSmallIcon(android.R.drawable.ic_lock_idle_lock)
        .setContentTitle("Verificação necessária").setContentText("$domain pede verificação humana. Toque para resolver.").setContentIntent(pi).setAutoCancel(true).build()
    androidx.core.app.NotificationManagerCompat.from(ctx).notify(("hv" + domain).hashCode(), n)
}
