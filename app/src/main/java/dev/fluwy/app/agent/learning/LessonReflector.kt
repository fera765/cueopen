package dev.fluwy.app.agent.learning

/**
 * Reflexão barata ao fim da tarefa: o modelo rápido recebe só o pedido (curto, sem dados sensíveis) e o rastro de
 * ferramentas (nome, ok/erro, tipo de erro) — nunca a saída das ferramentas, que é conteúdo não confiável.
 * Sem modelo (ou resposta inválida) cai numa lição determinística do rastro.
 */
object LessonReflector {
    data class Step(val tool: String, val ok: Boolean, val kind: String = "")

    /** Vale refletir: houve erro e a tarefa seguiu (recuperação = lição útil). */
    fun worth(steps: List<Step>): Boolean = steps.size >= 2 && steps.any { !it.ok }

    fun trace(steps: List<Step>, max: Int = 24): String =
        steps.takeLast(max).joinToString(", ") { if (it.ok) "${it.tool} ok" else "${it.tool} erro:${it.kind}" }

    private val FIELD = Regex("(?im)^\\s*[-*]?\\s*(funcionou|falhou|corre[cç][aã]o)\\s*:\\s*(.+)$")

    fun parse(type: String, reply: String): TaskLesson? {
        if (reply.trim().uppercase().startsWith("NADA")) return null
        val f = FIELD.findAll(reply).associate { it.groupValues[1].lowercase().take(4) to it.groupValues[2].trim().take(200) }
        val fix = f["corr"].orEmpty()
        if (fix.length < 8) return null
        return TaskLesson(type, f["func"].orEmpty(), f["falh"].orEmpty(), fix)
    }

    /** Lição sem modelo: a 1ª ferramenta que falhou e a que resolveu logo depois. */
    fun heuristic(type: String, steps: List<Step>): TaskLesson? {
        val i = steps.indexOfFirst { !it.ok }.takeIf { it >= 0 } ?: return null
        val bad = steps[i]
        val fix = steps.drop(i + 1).firstOrNull { it.ok && it.tool != bad.tool }
            ?: steps.drop(i + 1).firstOrNull { it.ok } ?: return null
        val how = if (fix.tool == bad.tool) "corrigir os argumentos de ${bad.tool} (erro ${bad.kind}) antes de repetir"
            else "usar ${fix.tool} quando ${bad.tool} der erro ${bad.kind}"
        return TaskLesson(type, "${fix.tool} resolveu", "${bad.tool} falhou (${bad.kind})", how)
    }
}
