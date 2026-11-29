package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.ConcurrentHashMap

/** Detector de progresso da exploração por sessão (sobrevive a "continuar"; zera ao parar). */
private val explorationProgress = ConcurrentHashMap<String, ExplorationProgress>()

/** Resultado do gancho: texto a anexar à saída da ferramenta e, se não nulo, motivo para parar e pedir direção. */
internal data class ExplorationHook(val suffix: String, val stop: String?)

/**
 * Depois de uma ferramenta de exploração: registra o achado na memória de exploração, anexa o aviso de revisita
 * e aplica o detector de "ping-pong entre sites"/"revisita sem informação nova" com nudge escalonado.
 */
internal fun AgentRunner.explorationAfter(sessionId: String, tool: String, argsJson: String, output: String): ExplorationHook {
    if (tool !in ExplorationLog.TOOLS) return ExplorationHook("", null)
    return runCatching {
        val args = runCatching { Json.parseToJsonElement(argsJson).jsonObject.mapValues { (_, v) -> (v as? JsonPrimitive)?.content ?: v.toString() } }.getOrDefault(emptyMap())
        val current = if (tool in setOf("browser_js", "browser_read", "browser_network")) runCatching { browserFor(sessionId).ui.value.url }.getOrNull() else null
        val obs = ExplorationLog.observe(sessionId, tool, args, SecretVault.redact(sessionId, output), current)
        val v = explorationProgress.getOrPut(sessionId) { ExplorationProgress() }.record(obs.domain, obs.newInfo)
        val vars = mapOf<String, Any?>("domain" to v.domain.orEmpty(), "other" to v.other.orEmpty(), "limit" to 4)
        val flags = mapOf("pingpong" to (v.kind == ExplorationProgress.Kind.SITE_PING_PONG))
        val nudge = when (v.level) {
            ExplorationProgress.Level.NUDGE -> dev.fluwy.app.prompts.Prompts.render("explore.nudge", vars, flags)
            ExplorationProgress.Level.STRONG -> dev.fluwy.app.prompts.Prompts.render("explore.nudge_strong", vars, flags)
            else -> null
        }
        val stop = if (v.level == ExplorationProgress.Level.STOP) {
            explorationProgress.remove(sessionId)
            dev.fluwy.app.prompts.Prompts.render("explore.stop", vars, flags)
        } else null
        ExplorationHook(listOfNotNull(obs.notice, nudge).joinToString("\n\n").let { if (it.isBlank()) "" else "\n\n$it" }, stop)
    }.getOrElse {
        runCatching { dev.fluwy.app.diag.ErrorLog.log("agent", "Memória de exploração falhou: ${it.message}", sessionId, tool) }
        ExplorationHook("", null)
    }
}
