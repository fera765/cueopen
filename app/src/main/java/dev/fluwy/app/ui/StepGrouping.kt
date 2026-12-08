package dev.fluwy.app.ui

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.StepStatus

/**
 * Agrupa passos de ferramenta consecutivos (genéricos) do chat em blocos recolhíveis, mantendo os índices da lista
 * (o LazyColumn continua com uma linha por item: o primeiro do bloco mostra o cabeçalho, os demais só aparecem expandidos).
 * Lógica pura, testada na JVM.
 */
object StepGrouping {
    /** Blocos com menos passos que isso não são agrupados. */
    const val MIN_GROUP = 3

    /** Passos com card próprio (não entram em grupo). */
    val SPECIAL = setOf(dev.fluwy.app.agent.TEAM_MEMBER_STEP, dev.fluwy.app.agent.BuildSquad.STEP, "team_delegate", "team_status",
        "reply_audio", "page", "login_needed", dev.fluwy.app.agent.INSTALL_CONNECTOR_STEP, dev.fluwy.app.agent.HUMAN_VERIFY_STEP)

    fun groupable(i: ChatItem): Boolean = i is ChatItem.Step && i.tool !in SPECIAL

    data class Group(val headId: String, val lastId: String, val ids: List<String>, val status: StepStatus, val errors: Int, val running: Int) {
        val size get() = ids.size
        val label: String get() = buildString {
            append(size).append(" ações")
            if (running > 0) append(" · executando")
            if (errors > 0) append(" · ").append(errors).append(if (errors == 1) " erro" else " erros")
        }
    }

    /** Mapa id do item → grupo a que pertence (só itens de blocos com [MIN_GROUP]+ passos). */
    fun group(items: List<ChatItem>, min: Int = MIN_GROUP): Map<String, Group> {
        val out = HashMap<String, Group>()
        var run = ArrayList<ChatItem.Step>()
        fun flush() {
            if (run.size >= min) {
                val g = Group(run.first().id, run.last().id, run.map { it.id }, status(run), run.count { it.status == StepStatus.ERROR }, run.count { it.status == StepStatus.RUNNING })
                run.forEach { out[it.id] = g }
            }
            run = ArrayList()
        }
        items.forEach { if (groupable(it)) run.add(it as ChatItem.Step) else flush() }
        flush()
        return out
    }

    /** Status do bloco: executando se algum executa; erro se algum falhou; senão ok. */
    fun status(steps: List<ChatItem.Step>): StepStatus = when {
        steps.any { it.status == StepStatus.RUNNING } -> StepStatus.RUNNING
        steps.any { it.status == StepStatus.ERROR } -> StepStatus.ERROR
        else -> StepStatus.OK
    }

    /**
     * Estado padrão do bloco. Abre sozinho SÓ quando há erro (para o usuário ver a falha) — e erro não oscila.
     * Não depende de "executando": antes o bloco abria/fechava a cada nova ação (status alternava OK/RUNNING entre
     * passos). Enquanto roda normalmente ele fica recolhido mostrando a ação atual; a escolha manual do usuário manda.
     */
    fun defaultExpanded(g: Group): Boolean = g.errors > 0

    /**
     * Item visível? Expandido: todos. Recolhido: só a ÚLTIMA ação (a atual) — o cabeçalho é desenhado à parte, no
     * topo, na posição do headId. Antes o recolhido mostrava o headId (a PRIMEIRA ação).
     */
    fun visible(id: String, g: Group?, expanded: Boolean): Boolean = g == null || expanded || id == g.lastId
}
