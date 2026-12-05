package dev.fluwy.app.evolution

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Interpretador da DSL de políticas (módulos policy/NOME.json). Roda em "sandbox": só enxerga [Ctx] (tipo da tarefa,
 * ferramenta em questão e taxas de falha agregadas global ou por tipo) — sem segredos, sem rede, sem arquivos; limite de passos e de tempo.
 *
 * Formato: {"params": {chave: valor}, "rules": [{"when": {type, tool, failRateAbove, failRateBelow, failRateByTypeAbove, failRateByTypeBelow}, "set": {chave: valor}}]}.
 * A primeira regra que casa e define a chave vence; depois "params"; senão null (comportamento original).
 */
class PolicyEngine(private val maxSteps: Int = 2_000, private val budgetNanos: Long = 20_000_000L, private val clock: () -> Long = System::nanoTime) {
    class SandboxError(msg: String) : RuntimeException(msg)

    /** O que um hook pode ver. Nada de segredos: só nomes e números agregados. */
    data class Ctx(
        val type: String = "",
        val tool: String = "",
        val failRate: (String) -> Double? = { null },
        val failRateByType: (String, String) -> Double? = { _, _ -> null },
    )

    data class Module(val path: String, val root: JsonObject)

    fun parse(path: String, content: String): Module = Module(path, Json.parseToJsonElement(content) as JsonObject)

    /** Valor da chave segundo um módulo; lança [SandboxError] se estourar passos/tempo. */
    fun value(m: Module, key: String, ctx: Ctx): JsonPrimitive? {
        val start = clock(); var steps = 0
        fun tick() { if (++steps > maxSteps || clock() - start > budgetNanos) throw SandboxError("módulo ${m.path} excedeu o limite do sandbox") }
        (m.root["rules"] as? JsonArray)?.forEach { r ->
            tick()
            val o = r as? JsonObject ?: return@forEach
            val set = o["set"] as? JsonObject ?: return@forEach
            val v = set[key] as? JsonPrimitive ?: return@forEach
            if (matches(o["when"] as? JsonObject, ctx, ::tick)) return v
        }
        tick()
        return (m.root["params"] as? JsonObject)?.get(key) as? JsonPrimitive
    }

    private fun matches(w: JsonObject?, ctx: Ctx, tick: () -> Unit): Boolean {
        if (w == null) return true
        for ((k, v) in w) {
            tick()
            val p = v as? JsonPrimitive ?: return false
            val ok = when (k) {
                "type" -> p.content.equals(ctx.type, ignoreCase = true)
                "tool" -> p.content == ctx.tool
                "failRateAbove" -> (ctx.failRate(ctx.tool) ?: return false) > (p.doubleOrNull ?: return false)
                "failRateBelow" -> (ctx.failRate(ctx.tool) ?: return false) < (p.doubleOrNull ?: return false)
                "failRateByTypeAbove" -> (ctx.failRateByType(ctx.type, ctx.tool) ?: return false) > (p.doubleOrNull ?: return false)
                "failRateByTypeBelow" -> (ctx.failRateByType(ctx.type, ctx.tool) ?: return false) < (p.doubleOrNull ?: return false)
                else -> false
            }
            if (!ok) return false
        }
        return true
    }

    /** Número da chave, cortado à faixa permitida pelo [EvolutionGuard]. */
    fun number(m: Module, key: String, ctx: Ctx): Double? {
        val r = EvolutionGuard.rangeOf(key) ?: return null
        return value(m, key, ctx)?.doubleOrNull?.coerceIn(r)
    }

    fun canaryTasks(m: Module): Int =
        ((m.root["canary"] as? JsonObject)?.get("tasks") as? JsonPrimitive)?.doubleOrNull?.toInt()?.coerceIn(2, 50) ?: EvoCommit.DEFAULT_CANARY
}
