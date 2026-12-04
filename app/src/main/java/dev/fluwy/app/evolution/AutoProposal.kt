package dev.fluwy.app.evolution

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Proposta automática de evolução no fim de tarefas com falhas recorrentes: se uma ferramenta falhou em ≥3 das
 * últimas 10 tarefas, rebaixa a ordem dela (`order:<ferramenta>` −1) quando a taxa de falha passar de 30%.
 * No máximo 1 proposta por dia; entra em canário como qualquer evolução e passa pelo EvolutionGuard
 * (ferramentas cujo nome cai na denylist são ignoradas). Puro (JVM).
 */
object AutoProposal {
    const val DAY_MS = 86_400_000L
    const val WINDOW = 10
    const val MIN_TASKS = 3
    const val PATH = "policy/auto.json"

    data class Proposal(val goal: String, val evidence: String, val change: EvolutionRepo.Change)

    fun propose(metrics: List<EvoMetric>, state: EvoState, now: Long, existing: String? = null): Proposal? {
        if (!state.enabled || now - state.lastAuto < DAY_MS) return null
        val recent = metrics.takeLast(WINDOW)
        val counts = recent.flatMap { it.toolFails.filterValues { n -> n > 0 }.keys }.groupingBy { it }.eachCount()
        val prev = runCatching { Json.parseToJsonElement(existing ?: "") as? JsonObject }.getOrNull()
        val oldRules = (prev?.get("rules") as? JsonArray).orEmpty()
        val (tool, n) = counts.entries.filter { (t, c) ->
            c >= MIN_TASKS && EvolutionGuard.DENY.none { t.lowercase().contains(it) } && oldRules.none { it.toString().contains("\"order:$t\"") }
        }.maxByOrNull { it.value }?.toPair() ?: return null
        if (oldRules.size >= EvolutionGuard.MAX_RULES) return null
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
        return Proposal("Rebaixar $tool quando falha muito", "$tool falhou em $n das últimas ${recent.size} tarefas", EvolutionRepo.Change(PATH, content))
    }
}
