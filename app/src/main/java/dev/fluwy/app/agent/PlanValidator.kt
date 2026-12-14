package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem

/**
 * Validação estrutural leve de um plano (Kotlin puro, sem rede nem efeitos): fases com título,
 * dependências dentro do intervalo e sem ciclos. Não bloqueia o agente — alimenta avisos acionáveis
 * em update_plan e a checagem de conclusões sem comprovação.
 */
object PlanValidator {

    /** Erros estruturais, em pt-BR curto. Lista vazia = plano íntegro. */
    fun validate(plan: ChatItem.Plan): List<String> {
        val errors = mutableListOf<String>()
        val n = plan.phases.size
        if (n == 0) errors += "O plano não tem fases."
        var depProblem = false
        plan.phases.forEachIndexed { i, ph ->
            if (ph.title.isBlank()) errors += "A fase ${i + 1} está sem título."
            ph.dependsOn.forEach { dep ->
                when {
                    dep < 0 || dep >= n -> { errors += "A fase ${i + 1} depende de uma fase inexistente ($dep)."; depProblem = true }
                    dep == i -> { errors += "A fase ${i + 1} depende de si mesma."; depProblem = true }
                }
            }
        }
        // Só procura ciclo quando as dependências são válidas (evita ruído sobre índices já reprovados).
        if (!depProblem) cycle(plan)?.let { path ->
            errors += "Há um ciclo de dependências entre as fases: " + path.joinToString(" → ") { (it + 1).toString() } + "."
        }
        return errors
    }

    /** Índices (base 0) de fases concluídas (done=true) sem evidence E sem criterion — conclusão não comprovável. */
    fun completedWithoutEvidence(plan: ChatItem.Plan): List<Int> =
        plan.phases.mapIndexedNotNull { i, ph ->
            if (ph.done && ph.evidence.isBlank() && ph.criterion.isBlank()) i else null
        }

    /** DFS: devolve um ciclo de exemplo (índices base 0, fechando no início) ou null. */
    private fun cycle(plan: ChatItem.Plan): List<Int>? {
        val n = plan.phases.size
        val state = IntArray(n) // 0 = novo, 1 = na pilha, 2 = pronto
        val stack = ArrayDeque<Int>()
        fun dfs(u: Int): List<Int>? {
            state[u] = 1; stack.addLast(u)
            for (v in plan.phases[u].dependsOn) {
                if (v < 0 || v >= n) continue
                if (state[v] == 1) {
                    val from = stack.indexOf(v)
                    return stack.toList().subList(from, stack.size) + v
                }
                if (state[v] == 0) dfs(v)?.let { return it }
            }
            stack.removeLast(); state[u] = 2
            return null
        }
        for (i in 0 until n) if (state[i] == 0) dfs(i)?.let { return it }
        return null
    }
}
