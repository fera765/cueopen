package dev.fluwy.app.agent

/** Texto do progresso agregado do exército no chat do coordenador. Puro. */
object ArmyProgress {
    fun label(done: Int, failed: Int, total: Int): String {
        val finished = done + failed
        return "$done/$total concluídos" + (if (failed > 0) " · $failed com falha" else "") +
            (if (finished < total) " · ${total - finished} na fila ou trabalhando" else "")
    }
}
