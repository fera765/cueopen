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
 * ou ≥ [MIN_REPEATS] repetições) é rebaixada (`order:<ferramenta>` −1) quando a taxa de falha passar de 30%; se
 * a evidência se concentrar num tipo de tarefa, a regra e a taxa usadas ficam limitadas a esse tipo.
 * Também REABILITA: uma ferramenta rebaixada que ficou [WINDOW] tarefas sem falhar perde a regra (assim as regras
 * não se acumulam até o limite e a evolução nunca trava). Falha grave (≥ 2×[MIN_REPEATS] repetições) pode propor
 * depois de [SEVERE_COOLDOWN_MS]; o normal é no máximo 1 por dia. Entra em canário (avaliado por sucesso, falhas, repetições, chamadas e tokens por tarefa,
 * com reversão automática) e passa pelo EvolutionGuard. Puro (JVM).
 */
object AutoProposal {
    const val DAY_MS = 86_400_000L
    const val WINDOW = 10
    const val MIN_TASKS = 3
    const val MIN_REPEATS = 3
    const val PATH = "policy/auto.json"
    const val SEVERE_COOLDOWN_MS = DAY_MS / 4
    private val ORDER = Regex("\"order:([^\"]+)\"")
    private val TASK_TYPES = setOf("geral", "compras", "pesquisa", "codigo", "escrita", "arquivos", "agenda", "automacao")

    data class Proposal(val goal: String, val evidence: String, val change: EvolutionRepo.Change)

    private fun core(t: String) = !t.lowercase().startsWith("skill") && EvolutionGuard.DENY.none { t.lowercase().contains(it) }

    fun propose(metrics: List<EvoMetric>, state: EvoState, now: Long, existing: String? = null): Proposal? {
        if (!state.enabled) return null
        val since = now - state.lastAuto
        if (since < SEVERE_COOLDOWN_MS) return null
        val recent = metrics.takeLast(WINDOW)
        val failTasks = recent.flatMap { it.toolFails.filterValues { n -> n > 0 }.keys }.groupingBy { it }.eachCount()
        val repeats = recent.flatMap { it.repeats.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
        val prev = runCatching { Json.parseToJsonElement(existing ?: "") as? JsonObject }.getOrNull()
        val oldRules = (prev?.get("rules") as? JsonArray).orEmpty()
        // 1) Reabilitar: regras de ferramentas que voltaram a funcionar saem (só com a janela cheia de evidência).
        if (recent.size >= WINDOW && since >= DAY_MS) {
            val healthy = oldRules.filter { r ->
                val t = ORDER.find(r.toString())?.groupValues?.get(1) ?: return@filter false
                (failTasks[t] ?: 0) == 0 && (repeats[t] ?: 0) == 0
            }
            if (healthy.isNotEmpty()) {
                val names = healthy.mapNotNull { ORDER.find(it.toString())?.groupValues?.get(1) }
                val content = buildJsonObject {
                    put("params", (prev?.get("params") as? JsonObject) ?: JsonObject(emptyMap()))
                    put("rules", JsonArray(oldRules - healthy.toSet()))
                    put("canary", buildJsonObject { put("tasks", 5) })
                }.toString()
                if (EvolutionGuard.check(PATH, content).ok)
                    return Proposal("Reabilitar ${names.joinToString()}", "${names.joinToString()} sem falhas nas últimas ${recent.size} tarefas", EvolutionRepo.Change(PATH, content))
            }
        }
        if (oldRules.size >= EvolutionGuard.MAX_RULES) return null
        val tool = (failTasks.keys + repeats.keys).filter { t ->
            core(t) && ((failTasks[t] ?: 0) >= MIN_TASKS || (repeats[t] ?: 0) >= MIN_REPEATS) && oldRules.none { it.toString().contains("\"order:$t\"") }
        }.maxByOrNull { (failTasks[it] ?: 0) + 2 * (repeats[it] ?: 0) } ?: return null
        // Antes de 1 dia, só falha grave (laço de repetições) justifica mexer.
        if (since < DAY_MS && (repeats[tool] ?: 0) < 2 * MIN_REPEATS) return null
        val failedTasks = recent.filter { (it.toolFails[tool] ?: 0) > 0 }
        val typeCounts = failedTasks.map { it.type.trim().lowercase() }.filter { it in TASK_TYPES }.groupingBy { it }.eachCount()
        if (typeCounts.isNotEmpty() && typeCounts.values.sum() != failedTasks.size) return null
        val dominantType = typeCounts.entries
            .filter { (type, count) -> count >= MIN_TASKS && count * 3 >= failedTasks.size * 2 }
            .maxByOrNull { it.value }?.key
        // Falha grave em uma única categoria pode ser contida nela; evidência distribuída não vira regra ampla.
        val typeScope = dominantType ?: when {
            typeCounts.isEmpty() -> null // métricas antigas sem type: mantém compatibilidade, usando taxa global
            since < DAY_MS && typeCounts.size == 1 -> typeCounts.keys.single()
            else -> return null
        }
        val content = buildJsonObject {
            put("params", JsonObject(emptyMap()))
            put("rules", buildJsonArray {
                oldRules.forEach { add(it) }
                add(buildJsonObject {
                    put("when", buildJsonObject {
                        put("tool", tool)
                        if (typeScope == null) put("failRateAbove", 0.3)
                        else { put("type", typeScope); put("failRateByTypeAbove", 0.3) }
                    })
                    put("set", buildJsonObject { put("order:$tool", JsonPrimitive(-1)) })
                })
            })
            put("canary", buildJsonObject { put("tasks", 5) })
        }.toString()
        if (!EvolutionGuard.check(PATH, content).ok) return null
        val ev = "$tool falhou em ${failTasks[tool] ?: 0} das últimas ${recent.size} tarefas" +
            (typeScope?.let { " do tipo $it" } ?: "") + "; ${repeats[tool] ?: 0} chamadas falhas repetidas"
        return Proposal("Rebaixar $tool quando falha muito" + (typeScope?.let { " em $it" } ?: ""), ev, EvolutionRepo.Change(PATH, content))
    }
}
