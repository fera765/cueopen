package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

/**
 * Trace estruturado de execução, derivado do [ExecutionLedger] — a camada de observabilidade agregável/exportável.
 *
 * Regra de privacidade: o trace carrega SÓ metadados. Objetivo, resultado e resumo de operação nunca entram em
 * texto: viram hash SHA-256 curto + tamanho em caracteres. Assim dá para exportar/compartilhar o JSON de custo e
 * desempenho sem vazar segredo, conversa ou conteúdo sensível.
 *
 * Tudo aqui é função pura sobre [ExecutionLedger.Run], testável sem Android.
 */
object RunTrace {

    /** Um passo (chamada de ferramenta) já sanitizado. */
    data class Step(
        val tool: String,
        val at: Long,
        val ms: Long,
        val ok: Boolean,
        val reused: Boolean,
        val argsHash: String,
        val summaryHash: String,
        val summaryChars: Int,
    )

    /** Uma execução inteira, sanitizada e com custo. */
    data class Trace(
        val runId: String,
        val sessionHash: String,
        val agentId: String,
        val state: String,
        val stopReason: String,
        val startedAt: Long,
        val endedAt: Long?,
        val durationMs: Long,
        val goalHash: String,
        val goalChars: Int,
        val resultHash: String,
        val resultChars: Int,
        val steps: List<Step>,
        val okSteps: Int,
        val errorSteps: Int,
        val tokensIn: Long,
        val tokensOut: Long,
        val costUsd: Double,
    ) {
        val totalTokens: Long get() = tokensIn + tokensOut
    }

    /** Totais agregados de um conjunto de traces. */
    data class Totals(
        val runs: Int = 0,
        val steps: Int = 0,
        val errorSteps: Int = 0,
        val tokensIn: Long = 0,
        val tokensOut: Long = 0,
        val costUsd: Double = 0.0,
        val durationMs: Long = 0,
    ) {
        val totalTokens: Long get() = tokensIn + tokensOut
        operator fun plus(t: Trace): Totals = Totals(
            runs = runs + 1,
            steps = steps + t.steps.size,
            errorSteps = errorSteps + t.errorSteps,
            tokensIn = tokensIn + t.tokensIn,
            tokensOut = tokensOut + t.tokensOut,
            costUsd = costUsd + t.costUsd,
            durationMs = durationMs + t.durationMs,
        )
    }

    /** Uso de uma ferramenta no conjunto: chamadas, erros e tempo. Custo por tool não é atribuível sem preço por chamada. */
    data class ToolUsage(val tool: String, val calls: Int, val errors: Int, val reused: Int, val totalMs: Long)

    /** Hash curto e estável (SHA-256, 16 hex) para correlacionar sem expor o conteúdo. */
    fun hash16(text: String): String {
        if (text.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** Custo estimado a partir de tokens e preço por milhão. Preço zero/negativo ou tokens negativos viram 0. */
    fun estimateCostUsd(tokensIn: Long, tokensOut: Long, pricePerMillionIn: Double, pricePerMillionOut: Double): Double {
        val inCost = tokensIn.coerceAtLeast(0) / 1_000_000.0 * pricePerMillionIn.coerceAtLeast(0.0)
        val outCost = tokensOut.coerceAtLeast(0) / 1_000_000.0 * pricePerMillionOut.coerceAtLeast(0.0)
        return inCost + outCost
    }

    /** Motivo de parada legível a partir do estado, quando o ledger não registrou um explícito. */
    fun stopReasonOf(run: ExecutionLedger.Run): String =
        run.stopReason.takeIf { it.isNotBlank() } ?: when (run.state.uppercase()) {
            "DONE", "COMPLETED", "OK" -> "concluido"
            "ERROR", "FAILED" -> "erro"
            "RUNNING" -> "em_andamento"
            "STOPPED", "CANCELLED", "CANCELED" -> "interrompido"
            "WAITING_USER" -> "aguardando_usuario"
            else -> run.state.lowercase().ifBlank { "desconhecido" }
        }

    /**
     * Converte uma execução do ledger em trace sanitizado. Tokens/custo/agente vêm do próprio run quando anotados
     * (ver [ExecutionLedger.annotate]); os parâmetros permitem completar na exportação sem reescrever o ledger.
     */
    fun fromRun(
        run: ExecutionLedger.Run,
        agentId: String = run.agentId,
        tokensIn: Long = run.tokensIn,
        tokensOut: Long = run.tokensOut,
        pricePerMillionIn: Double = 0.0,
        pricePerMillionOut: Double = 0.0,
    ): Trace {
        val steps = run.ops.map { op ->
            Step(
                tool = op.tool,
                at = op.at,
                ms = op.ms.coerceAtLeast(0),
                ok = op.ok,
                reused = op.reused,
                argsHash = op.argsHash,
                summaryHash = hash16(op.summary),
                summaryChars = op.summary.length,
            )
        }
        val cost = if (run.costUsd > 0) run.costUsd
            else estimateCostUsd(tokensIn, tokensOut, pricePerMillionIn, pricePerMillionOut)
        return Trace(
            runId = run.runId,
            sessionHash = hash16(run.sessionId),
            agentId = agentId,
            state = run.state,
            stopReason = stopReasonOf(run),
            startedAt = run.startedAt,
            endedAt = run.endedAt,
            durationMs = ((run.endedAt ?: run.startedAt) - run.startedAt).coerceAtLeast(0),
            goalHash = hash16(run.goal),
            goalChars = run.goal.length,
            resultHash = hash16(run.result),
            resultChars = run.result.length,
            steps = steps,
            okSteps = steps.count { it.ok },
            errorSteps = steps.count { !it.ok },
            tokensIn = tokensIn.coerceAtLeast(0),
            tokensOut = tokensOut.coerceAtLeast(0),
            costUsd = cost,
        )
    }

    fun fromRuns(runs: List<ExecutionLedger.Run>): List<Trace> = runs.map { fromRun(it) }

    fun totals(traces: List<Trace>): Totals = traces.fold(Totals()) { acc, t -> acc + t }

    /** Dia (yyyy-MM-dd) do início da execução, no fuso informado. */
    fun dayKey(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate().toString()

    /** Custo/uso por dia, em ordem cronológica. */
    fun aggregateByDay(traces: List<Trace>, zone: ZoneId = ZoneId.systemDefault()): Map<String, Totals> =
        traces.groupBy { dayKey(it.startedAt, zone) }
            .mapValues { (_, list) -> totals(list) }
            .toSortedMap()

    /** Custo/uso por agente (agentId vazio vira "sem_agente"). */
    fun aggregateByAgent(traces: List<Trace>): Map<String, Totals> =
        traces.groupBy { it.agentId.ifBlank { "sem_agente" } }
            .mapValues { (_, list) -> totals(list) }
            .toSortedMap()

    /** Uso por ferramenta, da mais chamada para a menos chamada. */
    fun aggregateByTool(traces: List<Trace>): List<ToolUsage> =
        traces.flatMap { it.steps }
            .groupBy { it.tool }
            .map { (tool, steps) ->
                ToolUsage(
                    tool = tool,
                    calls = steps.size,
                    errors = steps.count { !it.ok },
                    reused = steps.count { it.reused },
                    totalMs = steps.sumOf { it.ms },
                )
            }
            .sortedWith(compareByDescending<ToolUsage> { it.calls }.thenBy { it.tool })

    private fun totalsJson(t: Totals): JsonObject = buildJsonObject {
        put("runs", t.runs)
        put("steps", t.steps)
        put("errorSteps", t.errorSteps)
        put("tokensIn", t.tokensIn)
        put("tokensOut", t.tokensOut)
        put("totalTokens", t.totalTokens)
        put("costUsd", t.costUsd)
        put("durationMs", t.durationMs)
    }

    private fun traceJson(t: Trace): JsonObject = buildJsonObject {
        put("runId", t.runId)
        put("sessionHash", t.sessionHash)
        put("agentId", t.agentId)
        put("state", t.state)
        put("stopReason", t.stopReason)
        put("startedAt", t.startedAt)
        t.endedAt?.let { put("endedAt", it) }
        put("durationMs", t.durationMs)
        put("goalHash", t.goalHash)
        put("goalChars", t.goalChars)
        put("resultHash", t.resultHash)
        put("resultChars", t.resultChars)
        put("okSteps", t.okSteps)
        put("errorSteps", t.errorSteps)
        put("tokensIn", t.tokensIn)
        put("tokensOut", t.tokensOut)
        put("totalTokens", t.totalTokens)
        put("costUsd", t.costUsd)
        put("steps", buildJsonArray {
            t.steps.forEach { s ->
                add(buildJsonObject {
                    put("tool", s.tool)
                    put("at", s.at)
                    put("ms", s.ms)
                    put("ok", s.ok)
                    put("reused", s.reused)
                    put("argsHash", s.argsHash)
                    put("summaryHash", s.summaryHash)
                    put("summaryChars", s.summaryChars)
                })
            }
        })
    }

    /**
     * Exporta os traces em JSON (metadados + agregados por dia/agente/tool). Seguro para compartilhar:
     * nenhum texto de objetivo, resultado, argumento ou resumo entra no arquivo.
     */
    fun exportJson(traces: List<Trace>, zone: ZoneId = ZoneId.systemDefault()): String {
        val root = buildJsonObject {
            put("schema", "fluwy.run-trace/1")
            put("totals", totalsJson(totals(traces)))
            put("byDay", buildJsonObject {
                aggregateByDay(traces, zone).forEach { (day, t) -> put(day, totalsJson(t)) }
            })
            put("byAgent", buildJsonObject {
                aggregateByAgent(traces).forEach { (agent, t) -> put(agent, totalsJson(t)) }
            })
            put("byTool", buildJsonArray {
                aggregateByTool(traces).forEach { u ->
                    add(buildJsonObject {
                        put("tool", u.tool)
                        put("calls", u.calls)
                        put("errors", u.errors)
                        put("reused", u.reused)
                        put("totalMs", u.totalMs)
                    })
                }
            })
            put("runs", JsonArray(traces.map { traceJson(it) }))
        }
        return Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), root)
    }
}
