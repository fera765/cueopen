package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillFrontmatter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Otimização da description (scripts/run_loop.py da Anthropic): trigger evals (`query` + `should_trigger`) divididos em
 * treino/teste estratificados (holdout 40%), cada consulta roda [runsPerQuery] vezes; passa se a taxa de acionamento
 * for ≥ [threshold] (deve acionar) ou < [threshold] (não deve). O modelo que melhora a description só vê as falhas do
 * TREINO; a melhor description é escolhida pela nota no TESTE (evita overfitting). Para em [maxIterations] ou quando o
 * treino passa inteiro.
 */
class DescriptionOptimizer(
    private val trigger: suspend (description: String, query: String) -> Boolean,
    private val improve: suspend (currentFiles: Map<String, String>, failures: String, train: List<TestCase>) -> Map<String, String>,
    private val runsPerQuery: Int = RUNS_PER_QUERY,
    private val threshold: Double = THRESHOLD,
    private val maxIterations: Int = MAX_ITERATIONS,
    private val holdout: Double = HOLDOUT,
    private val concurrency: Int = SkillEvaluator.CONCURRENCY,
) {
    data class QueryResult(val case: TestCase, val triggerRate: Double, val pass: Boolean)
    data class Iteration(val iteration: Int, val description: String, val files: Map<String, String>, val train: List<QueryResult>, val test: List<QueryResult>) {
        val trainPassed get() = train.count { it.pass }
        val testPassed get() = test.count { it.pass }
    }
    data class Result(val best: Iteration, val history: List<Iteration>) {
        val bestScore get() = if (best.test.isNotEmpty()) "${best.testPassed}/${best.test.size}" else "${best.trainPassed}/${best.train.size}"
    }

    suspend fun run(files: Map<String, String>, cases: List<TestCase>): Result {
        val (train, test) = split(cases, holdout)
        val history = mutableListOf<Iteration>()
        var current = files
        for (i in 1..maxIterations) {
            val desc = SkillFrontmatter.parse(current["SKILL.md"].orEmpty()).description
            val results = evaluate(desc, train + test)
            val it = Iteration(i, desc, current, results.take(train.size), results.drop(train.size))
            history += it
            if (it.train.all { r -> r.pass } || i == maxIterations) break
            val failures = it.train.filter { r -> !r.pass }.joinToString("\n") { r ->
                (if (r.case.shouldTrigger) "[não acionou] " else "[não devia acionar] ") + r.case.prompt.take(300) + " (taxa ${"%.2f".format(java.util.Locale.ROOT, r.triggerRate)})"
            }
            val next = improve(current, failures, train)
            if (next == current) break
            current = next
        }
        return Result(pickBest(history), history)
    }

    private suspend fun evaluate(description: String, cases: List<TestCase>): List<QueryResult> = coroutineScope {
        val sem = Semaphore(concurrency.coerceAtLeast(1))
        cases.map { c ->
            async {
                val hits = (1..runsPerQuery).map { async { sem.withPermit { trigger(description, c.prompt) } } }.awaitAll().count { it }
                val rate = hits.toDouble() / runsPerQuery
                QueryResult(c, rate, passes(rate, c.shouldTrigger, threshold))
            }
        }.awaitAll()
    }

    companion object {
        const val RUNS_PER_QUERY = 3
        const val THRESHOLD = 0.5
        const val MAX_ITERATIONS = 2
        const val HOLDOUT = 0.4
        const val SEED = 42L

        fun passes(rate: Double, shouldTrigger: Boolean, threshold: Double = THRESHOLD) = if (shouldTrigger) rate >= threshold else rate < threshold

        /** Split estratificado por should_trigger, determinístico (semente fixa); cada grupo cede ≥1 ao teste se tiver ≥2. */
        fun split(cases: List<TestCase>, holdout: Double = HOLDOUT, seed: Long = SEED): Pair<List<TestCase>, List<TestCase>> {
            if (holdout <= 0.0) return cases to emptyList()
            val rnd = java.util.Random(seed)
            val train = mutableListOf<TestCase>(); val test = mutableListOf<TestCase>()
            listOf(true, false).forEach { flag ->
                val g = cases.filter { it.shouldTrigger == flag }.shuffled(rnd)
                val n = if (g.size < 2) 0 else maxOf(1, (g.size * holdout).toInt())
                test += g.take(n); train += g.drop(n)
            }
            return train to test
        }

        /** Melhor iteração pelo TESTE (desempate: treino, depois a mais antiga = description mais estável). */
        fun pickBest(history: List<Iteration>): Iteration =
            history.maxWithOrNull(compareBy<Iteration>({ if (it.test.isEmpty()) it.trainPassed else it.testPassed }, { it.trainPassed }, { -it.iteration }))!!
    }
}
