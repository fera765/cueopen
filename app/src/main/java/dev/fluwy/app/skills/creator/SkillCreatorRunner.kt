package dev.fluwy.app.skills.creator

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.prompts.Prompts
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Liga o [SkillCreatorLoop] ao chat: um cartão de progresso (passo "skill_create") com o placar de cada rodada e,
 * no fim, uma mensagem com o link `fluwy://skill/<nome>` que abre a skill na tela Skills.
 */
object SkillCreatorRunner {
    const val LINK_PREFIX = "fluwy://skill/"
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val jobs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    /** Pausados: chat → (pedido, pasta do rascunho). "/skill-creator continuar" retoma. */
    private val paused = ConcurrentHashMap<String, Pair<String, File>>()
    private val _active = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    /** Chats com o skill-creator rodando: o composer troca Enviar por Pausar. */
    val active: kotlinx.coroutines.flow.StateFlow<Set<String>> = _active
    private val currentDraft = ConcurrentHashMap<String, File>()
    private val currentStep = ConcurrentHashMap<String, ChatItem.Step>()

    fun isPaused(sessionId: String) = paused.containsKey(sessionId)

    /** Pausa de verdade: cancela a coroutine, marca o passo como pausado e guarda o rascunho para continuar. */
    fun pause(sessionId: String): Boolean {
        val job = jobs[sessionId] ?: return false
        val req = pendingRequest[sessionId].orEmpty()
        currentDraft[sessionId]?.let { paused[sessionId] = req to it }
        job.cancel(kotlinx.coroutines.CancellationException("pausado pelo usuário"))
        return true
    }

    /** Retoma a partir do rascunho salvo (ou do zero, se não houver arquivos válidos). */
    fun resume(sessionId: String): Boolean {
        val (req, dir) = paused.remove(sessionId) ?: return false
        val seed = runCatching { dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() } }.getOrNull()?.takeIf { "SKILL.md" in it }
        return start(sessionId, req, seed = seed)
    }

    private val pendingRequest = ConcurrentHashMap<String, String>()

    /** "@skill-creator X" ou "/skill-creator X" → "X"; null se não for o comando. "" = comando sem descrição. */
    fun parseCommand(text: String): String? {
        val t = text.trim()
        val m = Regex("^[@/]skill-creator(?:\\s+|$)([\\s\\S]*)$", RegexOption.IGNORE_CASE).find(t) ?: return null
        return m.groupValues[1].trim()
    }

    fun isRunning(sessionId: String) = sessionId in running

    /** Começa o fluxo em segundo plano. Devolve false se já houver um em andamento neste chat. */
    fun start(sessionId: String, request: String, onInstalled: (String) -> Unit = {}, seed: Map<String, String>? = null): Boolean {
        if (!running.add(sessionId)) return false
        paused.remove(sessionId)
        pendingRequest[sessionId] = request
        _active.value = _active.value + sessionId
        val app = FluwyApp.instance
        jobs[sessionId] = app.agent.scope.launch {
            try { run(app, sessionId, request, onInstalled, seed) }
            catch (c: kotlinx.coroutines.CancellationException) {
                currentStep[sessionId]?.let { st -> app.store.replaceItem(sessionId, st.copy(title = st.title.substringBefore(" · ", "Skill-creator") + " · pausado", status = StepStatus.ERROR)) }
                app.store.addItem(sessionId, ChatItem.Assistant(final = true, text = Prompts.render("skill_creator.paused",
                    mapOf("draft" to (currentDraft[sessionId]?.name ?: "")))))
            }
            catch (t: Throwable) {
                dev.fluwy.app.diag.ErrorLog.log("skill-creator", "Falhou: ${t.message}")
                app.store.addItem(sessionId, ChatItem.Assistant(text = "O skill-creator parou com erro: ${t.message ?: t.javaClass.simpleName}", final = true))
            } finally {
                running.remove(sessionId); jobs.remove(sessionId); currentStep.remove(sessionId); currentDraft.remove(sessionId)
                _active.value = _active.value - sessionId
            }
        }
        return true
    }

    private suspend fun run(app: FluwyApp, sessionId: String, request: String, onInstalled: (String) -> Unit, seed: Map<String, String>?) {
        val store = app.store
        var step = ChatItem.Step(tool = "skill_create", title = "Skill-creator · planejando", args = request.take(200), status = StepStatus.RUNNING)
        store.addItem(sessionId, step)
        val log = StringBuilder()
        fun update(title: String, line: String? = null, status: StepStatus = StepStatus.RUNNING) {
            line?.let { log.append(it).append('\n') }
            step = step.copy(title = "Skill-creator · $title", result = log.toString().takeLast(4_000), status = status)
            store.replaceItem(sessionId, step)
            currentStep[sessionId] = step
        }
        val slug = SkillPlanner.slug(request).take(40)
        val draftDir = File(app.sandbox.workspaceFor(sessionId), "skill-rascunhos/$slug")
        currentDraft[sessionId] = draftDir
        currentStep[sessionId] = step
        val agentSystem = Prompts.render("agent_system", mapOf("fluwy" to "Fluwy", "informado" to "não informado", "session_id" to "/root/workspace", "session_id_2" to "/root/workspace"))
        val loop = SkillCreatorLoop(OpenRouterCreatorModel(app.llm, sessionId), app.skills, draftDir, agentSystem) { p ->
            when (p) {
                CreatorProgress.Planning -> update("planejando")
                is CreatorProgress.Planned -> update("gerando", "Plano: ${p.name} — ${p.useCases.size} caso(s) de uso")
                is CreatorProgress.Generated -> update("rodada ${p.round}", "Rodada ${p.round}: ${p.files.size} arquivo(s) em /root/workspace/skill-rascunhos/$slug")
                is CreatorProgress.CasesReady -> update("avaliando", "Casos de teste: ${p.positive} + ${p.negative} de não acionamento")
                is CreatorProgress.Evaluating -> update("avaliando rodada ${p.round} (${p.done}/${p.total})")
                is CreatorProgress.Scored -> update("rodada ${p.score.round}: ${p.score.label}", "Placar rodada ${p.score.round}: ${p.score.label}")
                is CreatorProgress.Revising -> update("revisando", "Revisando a partir das falhas…")
            }
        }
        when (val out = loop.run(request, seed)) {
            is CreatorOutcome.Installed -> {
                update("instalada", "Instalada: ${out.name}", StepStatus.OK)
                store.addItem(sessionId, ChatItem.Assistant(final = true, text =
                    "Skill **${out.name}** criada e instalada (passou em ${out.rounds.last().label} na rodada ${out.rounds.size}). " +
                        "[Abrir a skill]($LINK_PREFIX${out.name})"))
                runCatching { onInstalled(out.name) }
            }
            is CreatorOutcome.Draft -> {
                update("rascunho", out.reason, StepStatus.ERROR)
                val fails = out.failures.take(6).joinToString("\n") { "- ${it.case.prompt.take(90)} — ${it.reason.take(160)}" }
                store.addItem(sessionId, ChatItem.Assistant(final = true, text = buildString {
                    append("A skill não passou em todos os testes (${out.reason}). ")
                    out.rounds.lastOrNull()?.let { append("Último placar: ${it.label}. ") }
                    if (out.name != null) append("Salvei como rascunho **desativado**: [abrir ${out.name}]($LINK_PREFIX${out.name}).") else append("Não consegui salvar o rascunho.")
                    if (fails.isNotBlank()) append("\n\nFalhas:\n").append(fails)
                }))
            }
            is CreatorOutcome.Failed -> {
                update("falhou", out.reason, StepStatus.ERROR)
                store.addItem(sessionId, ChatItem.Assistant(final = true, text = "Não consegui criar a skill: ${out.reason}"))
            }
        }
    }
}
