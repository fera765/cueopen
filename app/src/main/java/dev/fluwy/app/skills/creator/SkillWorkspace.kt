package dev.fluwy.app.skills.creator

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Workspace do skill-creator (layout da Anthropic): ao lado do rascunho, `<skill>-workspace/iteration-N/` com
 * `benchmark.json` e `eval-<id>/<configuração>/grading.json`, mais `history.json` na raiz. Fica FORA da pasta da skill,
 * então não entra no pacote nem no contexto do agente. Falhas de gravação não interrompem o loop.
 */
object SkillWorkspace {
    fun dir(draftDir: File) = File(draftDir.parentFile, draftDir.name + "-workspace")

    fun saveIteration(draftDir: File, round: Int, skillName: String, score: RoundScore) = runCatching {
        val it = File(dir(draftDir), "iteration-$round").apply { mkdirs() }
        val bench = score.benchmark(skillName)
        File(it, "benchmark.json").writeText(bench.encode(java.time.Instant.now().toString()))
        bench.runs.forEach { r ->
            File(it, "eval-${r.evalId}/${r.configuration}").apply { mkdirs() }.resolve("grading.json").writeText(SkillGrading.encode(r.assertions))
        }
        appendHistory(File(dir(draftDir), "history.json"), skillName, round, bench.withSkill.mean)
    }.onFailure { dev.fluwy.app.diag.ErrorLog.log("skill", "Workspace do skill-creator: ${it.message}") }

    /** `history.json`: versões v0..vN com expectation_pass_rate; a melhor fica marcada como current_best. */
    fun historyJson(skillName: String, rates: List<Double>, startedAt: String): String {
        val best = rates.indices.maxByOrNull { rates[it] } ?: -1
        return buildJsonObject {
            put("started_at", startedAt); put("skill_name", skillName)
            if (best >= 0) put("current_best", "v$best")
            put("iterations", buildJsonArray {
                rates.forEachIndexed { i, r ->
                    add(buildJsonObject {
                        put("version", "v$i"); if (i > 0) put("parent", "v${i - 1}")
                        put("expectation_pass_rate", SkillGrading.round2(r))
                        put("grading_result", when { i == 0 -> "baseline"; r > rates[i - 1] -> "won"; r < rates[i - 1] -> "lost"; else -> "tie" })
                        put("is_current_best", i == best)
                    })
                }
            })
        }.toString()
    }

    private fun appendHistory(f: File, skillName: String, round: Int, rate: Double) {
        val prev = if (round <= 1 || !f.isFile) emptyList() else
            Regex("\"expectation_pass_rate\":([0-9.]+)").findAll(f.readText()).map { it.groupValues[1].toDouble() }.toList()
        val started = Regex("\"started_at\":\"([^\"]+)\"").find(if (f.isFile && round > 1) f.readText() else "")?.groupValues?.get(1) ?: java.time.Instant.now().toString()
        f.writeText(historyJson(skillName, prev + rate, started))
    }
}
