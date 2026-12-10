package dev.fluwy.app.agent

import dev.fluwy.app.agent.AgentRunner.ToolResult
import dev.fluwy.app.llm.ToolCall
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Ligações do ciclo de aprendizado ([dev.fluwy.app.agent.learning.AgentLearning]) com o loop do agente. */
private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

/** Ferramentas onde a falha costuma ser parâmetro/formato/estratégia errados — valem reflexão já na 1ª falha. */
private val PARAM_SENSITIVE_TOOLS = setOf(
    "shell", "web_fetch", "webapi_call", "webapi_get", "browser_js", "browser_navigate", "file_read", "file_write", "connector_executar", "connector_test")

private fun apiSlugOf(call: ToolCall): String? = if (call.name != "webapi_call") null else runCatching {
    val o = lenient.parseToJsonElement(call.argsJson) as JsonObject
    (o["api"] ?: o["slug"])?.jsonPrimitive?.contentOrNull
}.getOrNull()

/** Antes de executar: WhatsApp/conector que acabou de falhar por falta de login não é chamado de novo. */
internal fun AgentRunner.preconditionGuard(call: ToolCall): ToolResult? = runCatching {
    val wa = runCatching { dev.fluwy.app.browser.WhatsAppHub.status.value }.getOrDefault("")
    learning.precondition(call.name, apiSlugOf(call), wa)?.let { b ->
        ToolResult(dev.fluwy.app.prompts.Prompts.render("learning.precondition", mapOf("what" to b.what, "why" to b.why)), isError = true)
    }
}.getOrNull()

/** Depois de executar: métrica por ferramenta (args só como nomes de campos; nada da saída é guardado). */
internal fun AgentRunner.learnToolResult(sessionId: String, call: ToolCall, raw: String, isError: Boolean): String? {
    runCatching { learning.recordTool(sessionId, call.name, apiSlugOf(call), call.argsJson, !isError, raw) }
    val hint = runCatching { dev.fluwy.app.evolution.Evolution.experienceFor(sessionId, call.name, !isError, call.argsJson, raw) }.getOrNull()
    runCatching { dev.fluwy.app.evolution.Evolution.onTool(sessionId, call.name, !isError, call.argsJson) }
    if (call.name == "skill_load" && !isError) runCatching {
        (lenient.parseToJsonElement(call.argsJson) as JsonObject)["name"]?.jsonPrimitive?.contentOrNull?.let { learning.skillLoaded(sessionId, it) }
    }
    // Quebra-loop: a mesma ferramenta falhando com o mesmo erro repetidas vezes recebe uma nota forçando mudança de
    // abordagem (Reflexion/CRITIC); um sucesso zera o contador da ferramenta.
    val loopNote = runCatching {
        if (isError) {
            val lb = dev.fluwy.app.agent.learning.LoopBreaker
            val n = lb.recordFailure(sessionId, lb.fingerprint(call.name, raw))
            when {
                lb.shouldBreak(n) -> dev.fluwy.app.prompts.Prompts.render("learning.loop", mapOf("tool" to call.name, "count" to n.toString()))
                // Fase 2: reflexão estruturada já na 1ª falha, só onde um parâmetro/estratégia errado é a causa provável.
                n == 1 && call.name in PARAM_SENSITIVE_TOOLS && hint == null ->
                    dev.fluwy.app.prompts.Prompts.render("learning.reflect_tool", emptyMap())
                else -> null
            }
        } else { dev.fluwy.app.agent.learning.LoopBreaker.recordSuccess(sessionId, call.name); null }
    }.getOrNull()
    return listOfNotNull(hint, loopNote).joinToString("\n\n").ifBlank { null }
}

/** Fim da tarefa: reflexão curta e assíncrona no modelo rápido; a lição passa pela guarda de segurança antes de ser gravada. */
internal fun AgentRunner.learnTaskEnd(sessionId: String, success: Boolean) {
    val s = store.session(sessionId) ?: return
    val agent = store.agent(s.agentId)
    runCatching { dev.fluwy.app.agent.learning.LoopBreaker.clear(sessionId) }
    runCatching { dev.fluwy.app.agent.learning.PreFinishVerify.clear(sessionId) }
    runCatching { dev.fluwy.app.evolution.Evolution.onTaskEnd(sessionId, success, s.tokensIn + s.tokensOut) }.onFailure { dev.fluwy.app.diag.ErrorLog.log("evolution", it, "fim da tarefa") }
    val r0 = runCatching { learning.endTask(sessionId, lastUserText(s), success, stepModel(agent, sessionId)) }
    runCatching {
        val models = (listOf(primaryModel(agent)) + fallbackChain().split(',', ';', '\n').map { it.trim() }).filter { it.isNotBlank() }.distinct()
        val sensitive = dev.fluwy.app.browser.WebApiHub.all(ctx).filter { it.sensitive }.map { it.slug }.toSet()
        learning.autoTune(dev.fluwy.app.agent.learning.AutoTune.Input(emptyMap(), sensitive, models, primaryModel(agent))).forEach { a ->
            dev.fluwy.app.diag.ActivityLog.write("autoajuste", "${a.key}: ${a.before} → ${a.after} (${a.reason})", sessionId)
        }
    }.onFailure { dev.fluwy.app.diag.ErrorLog.log("learning", it, "autoajuste") }
    val r = r0.getOrNull() ?: return
    scope.launch {
        val reply = runCatching {
            llm.quick(dev.fluwy.app.prompts.Prompts.render("learning.reflect", mapOf(
                "type" to r.type, "request" to r.request, "trace" to r.trace, "status" to if (r.success) "concluída" else "não concluída")), maxTokens = 1_200, conversationId = "$sessionId:learn:reflect:${s.tokensIn + s.tokensOut}")  // 160 não cabia o raciocínio de modelos que pensam: a reflexão vinha vazia
        }.getOrNull()
        runCatching { learning.learn(r, reply) }.onFailure { dev.fluwy.app.diag.ErrorLog.log("learning", it) }
    }
}
