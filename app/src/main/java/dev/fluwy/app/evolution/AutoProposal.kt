package dev.fluwy.app.evolution

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Proposta automática focada no núcleo (uso de ferramentas), nunca em skills: nas últimas [WINDOW] tarefas, pontua
 * cada ferramenta por tarefas com falha + 2× chamadas falhas repetidas (mesmos args). A pior (≥ [MIN_TASKS] tarefas
 * ou ≥ [MIN_REPEATS] repetições) é rebaixada (`order:<ferramenta>` −1) quando a taxa de falha passar de 30%.
 * No máximo 1 por dia; entra em canário (avaliado por sucesso, falhas, repetições, chamadas e tokens por tarefa,
 * com reversão automática) e passa pelo EvolutionGuard. Puro (JVM).
 */
object AutoProposal {
    const val DAY_MS = 86_400_000L
    const val WINDOW = 10
    const val MIN_TASKS = 3
    const val MIN_REPEATS = 3
    const val PATH = "policy/auto.json"

    data class Proposal(val goal: String, val evidence: String, val change: EvolutionRepo.Change)

    private fun core(t: String) = !t.lowercase().startsWith("skill") && EvolutionGuard.DENY.none { t.lowercase().contains(it) }

    fun propose(metrics: List<EvoMetric>, state: EvoState, now: Long, existing: String? = null): Proposal? {
        if (!state.enabled || now - state.lastAuto < DAY_MS) return null
        val recent = metrics.takeLast(WINDOW)
        val failTasks = recent.flatMap { it.toolFails.filterValues { n -> n > 0 }.keys }.groupingBy { it }.eachCount()
        val repeats = recent.flatMap { it.repeats.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
        val prev = runCatching { Json.parseToJsonElement(existing ?: "") as? JsonObject }.getOrNull()
        val oldRules = (prev?.get("rules") as? JsonArray).orEmpty()
        if (oldRules.size >= EvolutionGuard.MAX_RULES) return null
        val tool = (failTasks.keys + repeats.keys).filter { t ->
            core(t) && ((failTasks[t] ?: 0) >= MIN_TASKS || (repeats[t] ?: 0) >= MIN_REPEATS) && oldRules.none { it.toString().contains("\"order:$t\"") }
        }.maxByOrNull { (failTasks[it] ?: 0) + 2 * (repeats[it] ?: 0) } ?: return null
        val content = buildJsonObject {
            put("params", JsonObject(emptyMap()))
            put("rules", buildJsonArray {
                oldRules.forEach { add(it) }
                add(buildJsonObject {
                    put("when", buildJsonObject { put("tool", tool); put("failRateAbove", 0.3) })
                    put("set", buildJsonObject { put("order:$tool", JsonPrimitive(-1)) })
                })
            })
            put("canary", buildJsonObject { put("tasks", 5) })
        }.toString()
        if (!EvolutionGuard.check(PATH, content).ok) return null
        val ev = "$tool falhou em ${failTasks[tool] ?: 0} das últimas ${recent.size} tarefas; ${repeats[tool] ?: 0} chamadas falhas repetidas"
        return Proposal("Rebaixar $tool quando falha muito", ev, EvolutionRepo.Change(PATH, content))
    }
}
