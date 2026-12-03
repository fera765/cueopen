package dev.fluwy.app.evolution

import dev.fluwy.app.agent.AgentRunner
import dev.fluwy.app.data.GeneralAgent
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Schema de evolve (só agente geral, com a evolução local ligada). */
internal object EvolveSchema {
    fun tool(): JsonObject = dev.fluwy.app.llm.tool("evolve", Prompts.render("evo.tool"), buildJsonObject {
        put("goal", dev.fluwy.app.llm.str("Melhoria e motivo")); put("evidence", dev.fluwy.app.llm.str("Métricas/falhas"))
        put("changes", dev.fluwy.app.llm.str("JSON [{path, content|null}]"))
    }, listOf("goal", "evidence", "changes"))

    fun available(agentId: String?): Boolean = (agentId == null || agentId == GeneralAgent.ID) && Evolution.enabled

    /** Aceita changes como texto JSON ou lista; content pode vir como objeto ou texto. */
    fun parseChanges(raw: Any?): List<EvolutionRepo.Change>? {
        val arr = when (raw) {
            is JsonArray -> raw
            is JsonPrimitive -> runCatching { Json.parseToJsonElement(raw.content) as JsonArray }.getOrNull()
            is String -> runCatching { Json.parseToJsonElement(raw) as JsonArray }.getOrNull()
            else -> null
        } ?: return null
        return arr.map { e ->
            val o = e as? JsonObject ?: return null
            val path = o["path"]?.jsonPrimitive?.contentOrNull ?: return null
            val content = when (val c = o["content"]) { null, is JsonNull -> null; is JsonPrimitive -> c.content; else -> c.toString() }
            EvolutionRepo.Change(path, content)
        }
    }
}

internal fun AgentRunner.evolveTool(sessionId: String, a: JsonObject): AgentRunner.ToolResult {
    if (!Evolution.enabled) return AgentRunner.ToolResult(Prompts.render("evo.off"), isError = true)
    val goal = a["goal"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val evidence = a["evidence"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val changes = EvolveSchema.parseChanges(a["changes"]) ?: return AgentRunner.ToolResult(Prompts.render("evo.done", mapOf("msg" to "ERRO: changes inválido")), isError = true)
    val r = runCatching { Evolution.evolve(goal, evidence, changes) }.getOrElse { dev.fluwy.app.diag.ErrorLog.log("evolution", it, "evolve", sessionId); EvolutionRepo.Result(false, "erro interno") }
    if (r.ok) runCatching { dev.fluwy.app.diag.ActivityLog.write("evolução", r.message, sessionId) }
    return AgentRunner.ToolResult(Prompts.render("evo.done", mapOf("msg" to (if (r.ok) "" else "ERRO: ") + r.message)), isError = !r.ok)
}
