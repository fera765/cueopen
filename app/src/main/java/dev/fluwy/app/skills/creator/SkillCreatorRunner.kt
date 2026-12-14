package dev.fluwy.app.skills.creator

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.QuestionOption
import dev.fluwy.app.data.QuestionSpec
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.prompts.Prompts
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Liga o [SkillCreatorLoop] (criar) e o [SkillEditLoop] (editar, ver [SkillEditRunner]) ao chat: um cartão de progresso
 * (passo "skill_create") com o placar de cada rodada e, no fim, uma mensagem com o link `fluwy://skill/<nome>`.
 * Um fluxo por chat; Pausar cancela e guarda o ponto de retomada.
 */
object SkillCreatorRunner {
    const val LINK_PREFIX = "fluwy://skill/"
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val jobs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    /** Pausados: chat → como retomar. "/skill-creator continuar" retoma. */
    private val paused = ConcurrentHashMap<String, () -> Boolean>()
    private val restartOf = ConcurrentHashMap<String, () -> Boolean>()
    /** Pedidos aguardando as respostas do card de perguntas (captura da intenção). */
    private val awaiting = ConcurrentHashMap<String, Pair<String, (String) -> Unit>>()
    private val _active = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    /** Chats com o skill-creator rodando: o composer troca Enviar por Pausar. */
    val active: kotlinx.coroutines.flow.StateFlow<Set<String>> = _active
    private val currentDraft = ConcurrentHashMap<String, File>()
    internal val currentStep = ConcurrentHashMap<String, ChatItem.Step>()

    fun isPaused(sessionId: String) = paused.containsKey(sessionId)
    fun isRunning(sessionId: String) = sessionId in running

    /** Pausa de verdade: cancela a coroutine, marca o passo como pausado e guarda como retomar. */
    fun pause(sessionId: String): Boolean {
        val job = jobs[sessionId] ?: return false
        restartOf[sessionId]?.let { paused[sessionId] = it }
        job.cancel(kotlinx.coroutines.CancellationException("pausado pelo usuário"))
        return true
    }

    fun resume(sessionId: String): Boolean = paused.remove(sessionId)?.invoke() ?: false

    /** "@skill-creator X" ou "/skill-creator X" → "X"; null se não for o comando. "" = comando sem descrição. */
    fun parseCommand(text: String): String? {
        val t = text.trim()
        val m = Regex("^[@/]skill-creator(?:\\s+|$)([\\s\\S]*)$", RegexOption.IGNORE_CASE).find(t) ?: return null
        return m.groupValues[1].trim()
    }

    /** O usuário respondeu (ou fechou) o card de perguntas do skill-creator: segue com o pedido completado. */
    fun onAnswered(sessionId: String, answers: String?): Boolean {
        val (req, onInstalled) = awaiting.remove(sessionId) ?: return false
        val full = if (answers.isNullOrBlank()) req else Prompts.render("skill_creator.with_answers", mapOf("request" to req, "answers" to answers))
        start(sessionId, full, allowQuestions = false, onInstalled = onInstalled)
        return true
    }

    /** Começa a criação em segundo plano. Devolve false se já houver um fluxo em andamento neste chat. */
    fun start(sessionId: String, request: String, seed: Map<String, String>? = null, allowQuestions: Boolean = true, onInstalled: (String) -> Unit = {}): Boolean {
        val slug = SkillPlanner.slug(request).take(40)
        val draftDir = File(FluwyApp.instance.sandbox.workspaceFor(sessionId), "skill-rascunhos/$slug")
        val restart = {
            val s = runCatching { draftDir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(draftDir).invariantSeparatorsPath to it.readText() } }.getOrNull()?.takeIf { "SKILL.md" in it }
            start(sessionId, request, seed = s, allowQuestions = false, onInstalled = onInstalled)
        }
        return launch(sessionId, "Skill-creator", request, restart) { card -> currentDraft[sessionId] = draftDir; runCreate(sessionId, request, seed, allowQuestions, draftDir, slug, card, onInstalled) }
    }

    /** Infra comum: um job por chat, cartão de progresso, pausa e erros. */
    internal fun launch(sessionId: String, label: String, args: String, restart: () -> Boolean, block: suspend (ProgressCard) -> Unit): Boolean {
        if (!running.add(sessionId)) return false
        paused.remove(sessionId)
        restartOf[sessionId] = restart
        _active.value = _active.value + sessionId
        val app = FluwyApp.instance
        jobs[sessionId] = app.agent.scope.launch {
            val card = ProgressCard(sessionId, label, args)
            try { block(card) }
            catch (c: kotlinx.coroutines.CancellationException) {
                card.update("pausado", status = StepStatus.ERROR)
                app.store.addItem(sessionId, ChatItem.Assistant(final = true, text = Prompts.render("skill_creator.paused",
                    mapOf("draft" to (currentDraft[sessionId]?.name ?: "")))))
            }
            catch (t: Throwable) {
                dev.fluwy.app.diag.ErrorLog.log("skill-creator", "Falhou: ${t.message}")
                app.store.addItem(sessionId, ChatItem.Assistant(text = "O skill-creator parou com erro: ${t.message ?: t.javaClass.simpleName}", final = true))
            } finally {
                running.remove(sessionId); jobs.remove(sessionId); currentStep.remove(sessionId); currentDraft.remove(sessionId); restartOf.remove(sessionId)
                _active.value = _active.value - sessionId
            }
        }
        return true
    }

    /** Passo "skill_create" no chat, atualizado a cada evento do fluxo. */
    internal class ProgressCard(private val sessionId: String, private val label: String, args: String) {
        private val store = FluwyApp.instance.store
        private val log = StringBuilder()
        private var step = ChatItem.Step(tool = "skill_create", title = "$label · começando", args = args.take(200), status = StepStatus.RUNNING)
        init { store.addItem(sessionId, step); currentStep[sessionId] = step }

        fun update(title: String, line: String? = null, status: StepStatus = StepStatus.RUNNING) {
            line?.let { log.append(it).append('\n') }
            step = step.copy(title = "$label · $title", result = log.toString().takeLast(4_000), status = status)
            store.replaceItem(sessionId, step)
            currentStep[sessionId] = step
        }

        fun onProgress(p: CreatorProgress, where: String) = when (p) {
            CreatorProgress.Planning -> update("capturando a intenção")
            is CreatorProgress.Planned -> update("escrevendo os evals", "Intenção: ${p.name} — ${p.useCases.size} caso(s) de uso")
            is CreatorProgress.CasesReady -> update("linha de base", "Evals: ${p.positive} devem acionar + ${p.negative} não devem")
            is CreatorProgress.Baseline -> update("gerando", "Linha de base: ${p.score.passed}/${p.score.positives.size}")
            is CreatorProgress.Generated -> update("rodada ${p.round}", "Rodada ${p.round}: ${p.files.size} arquivo(s)$where")
            is CreatorProgress.Evaluating -> update("avaliando rodada ${p.round} (${p.done}/${p.total})")
            is CreatorProgress.Scored -> update("rodada ${p.score.round}: ${p.score.label}",
                "Placar rodada ${p.score.round}: ${p.score.label} (${p.score.comparison}" + (if (p.score.reusedCount > 0) ", ${p.score.reusedCount} reaproveitado(s))" else ")"))
            is CreatorProgress.Revising -> update("revisando", if (p.descriptionOnly) "Otimizando a description (acionamento)…" else "Revisando a partir das falhas…")
        }
    }

    internal fun agentSystem() = Prompts.render("agent_system", mapOf("fluwy" to "Fluwy", "work_loop" to Prompts.render("agent_system.work_loop"), "informado" to "não informado", "session_id" to "/root/workspace", "session_id_2" to "/root/workspace"))

    private suspend fun runCreate(sessionId: String, request: String, seed: Map<String, String>?, allowQuestions: Boolean, draftDir: File, slug: String, card: ProgressCard, onInstalled: (String) -> Unit) {
        val app = FluwyApp.instance
        val store = app.store
        val loop = SkillCreatorLoop(OpenRouterCreatorModel(app.llm, sessionId), app.skills, draftDir, agentSystem(), sessionId = sessionId) { card.onProgress(it, " em /root/workspace/skill-rascunhos/$slug") }
        when (val out = loop.run(request, seed, allowQuestions)) {
            is CreatorOutcome.NeedsInfo -> {
                card.update("aguardando respostas", "Faltam ${out.questions.size} informação(ões) essenciais.", StepStatus.OK)
                awaiting[sessionId] = request to onInstalled
                store.addItem(sessionId, ChatItem.Question(questions = out.questions.map {
                    QuestionSpec(question = it, header = "Skill", options = listOf(QuestionOption("Você decide", "Presuma o mais comum")), allowOther = true)
                }))
            }
            is CreatorOutcome.Installed -> {
                card.update("instalada", "Instalada: ${out.name}", StepStatus.OK)
                store.addItem(sessionId, ChatItem.Assistant(final = true, text =
                    "Skill **${out.name}** criada e instalada (${out.rounds.last().comparison}; ${out.rounds.last().label} na rodada ${out.rounds.size}). " +
                        "Evals salvos em `evals/evals.json`. [Abrir a skill]($LINK_PREFIX${out.name})"))
                runCatching { onInstalled(out.name) }
            }
            is CreatorOutcome.Draft -> {
                card.update("rascunho", out.reason, StepStatus.ERROR)
                val fails = out.failures.take(6).joinToString("\n") { "- ${it.case.prompt.take(90)} — ${it.reason.take(160)}" }
                store.addItem(sessionId, ChatItem.Assistant(final = true, text = buildString {
                    append("A skill não passou em todos os testes (${out.reason}). ")
                    out.rounds.lastOrNull()?.let { append("Último placar: ${it.label}. ") }
                    if (out.name != null) append("Salvei como rascunho **desativado**: [abrir ${out.name}]($LINK_PREFIX${out.name}).") else append("Não consegui salvar o rascunho.")
                    if (fails.isNotBlank()) append("\n\nFalhas:\n").append(fails)
                }))
            }
            is CreatorOutcome.Failed -> {
                card.update("falhou", out.reason, StepStatus.ERROR)
                store.addItem(sessionId, ChatItem.Assistant(final = true, text = "Não consegui criar a skill: ${out.reason}"))
            }
        }
    }
}
