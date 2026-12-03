package dev.fluwy.app.agent

import dev.fluwy.app.data.SessionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Execução e veredito de um worker (multi_agents e exército).
 *
 * Causa raiz do diag10: o orçamento de 6000 tokens por worker era comparado à ENTRADA estimada (~30 mil tokens de
 * system prompt + ferramentas); o loop concluía "não cabe" antes da 1ª chamada, marcava DONE e o worker aparecia
 * "Pronto para integração" com 0 tokens. Agora o orçamento do worker conta só tokens de SAÍDA, e worker que não
 * chamou o modelo, saiu com 0 tokens ou sem relatório é FALHA.
 */
object WorkerRunPolicy {
    private const val MIN_REPLY = 128L
    private const val MAX_REPLY = 16_000L

    /** Limite de saída da próxima resposta (orçamento por saída), ou null quando o orçamento acabou. */
    fun replyLimit(outputBudget: Long, usedOutput: Long): Int? {
        val remaining = outputBudget - usedOutput.coerceAtLeast(0)
        return if (remaining < MIN_REPLY) null else remaining.coerceAtMost(MAX_REPLY).toInt()
    }

    data class Snapshot(
        val status: SessionStatus?,
        val llmCalls: Int,
        val tokens: Long,
        val report: String,
        val errors: List<String>,
    )

    data class Verdict(val status: SessionStatus, val ok: Boolean, val label: String, val report: String, val errors: List<String>, val tokens: Long)

    /** Classifica o resultado: DONE só com chamada real ao modelo, tokens > 0, relatório e nenhum erro. */
    fun classify(s: Snapshot, timedOut: Boolean = false): Verdict {
        val errors = s.errors.toMutableList()
        if (timedOut) errors += "Tempo limite por inatividade: o worker ficou sem progresso (nenhum token, item ou ferramenta nova)."
        if (s.llmCalls <= 0 || s.tokens <= 0) errors += "Worker não executou: nenhuma chamada ao modelo (0 tokens). Verifique provedor/modelo configurado."
        else if (s.report.isBlank() && s.status == SessionStatus.DONE) errors += "Worker terminou sem relatório final."
        val ok = !timedOut && s.status == SessionStatus.DONE && errors.isEmpty()
        val status = when {
            ok -> SessionStatus.DONE
            s.status == SessionStatus.STOPPED && !timedOut -> SessionStatus.STOPPED
            s.status == SessionStatus.WAITING_USER && s.llmCalls > 0 -> SessionStatus.WAITING_USER
            else -> SessionStatus.ERROR
        }
        val label = when (status) {
            SessionStatus.DONE -> "Pronto para integração"
            SessionStatus.STOPPED -> "Cancelado"
            SessionStatus.WAITING_USER -> "Precisa de intervenção"
            else -> "Falhou"
        }
        return Verdict(status, ok, label, s.report, errors, s.tokens)
    }

    /**
     * Roda [block] (o loop do worker) SEM teto fixo de tempo: só encerra quando [progress] não muda por [idleMs]
     * (esperando aprovação do usuário — [waitingUser] — não conta) ou por cancelamento do usuário (propagado).
     * Exceções viram FALHA com a mensagem visível.
     */
    suspend fun execute(idleMs: Long, block: suspend () -> Unit, snapshot: () -> Snapshot,
                        progress: () -> Long = { 0L }, waitingUser: () -> Boolean = { false }): Verdict {
        var timedOut = false
        try {
            kotlinx.coroutines.coroutineScope {
                val job = launch { block() }
                val watch = IdleWatch(idleMs, System.currentTimeMillis())
                val tick = (idleMs / 5).coerceIn(10L, 5_000L)
                while (job.isActive) {
                    if (watch.observe(progress(), System.currentTimeMillis(), waitingUser())) { timedOut = true; job.cancel(); break }
                    kotlinx.coroutines.withTimeoutOrNull(tick) { job.join() }
                }
                job.join()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val s = snapshot()
            return classify(s.copy(status = SessionStatus.ERROR, errors = s.errors + ("Worker falhou: " + (t.message ?: t.toString()).take(300))))
        }
        return classify(snapshot(), timedOut)
    }
}
