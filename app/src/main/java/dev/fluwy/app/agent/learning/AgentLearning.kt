package dev.fluwy.app.agent.learning

import dev.fluwy.app.agent.feedback.FeedbackLessons
import dev.fluwy.app.agent.memfiles.MemoryFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class LearningState(val tools: Map<String, ToolStat> = emptyMap(), val tune: TuneState = TuneState())

/**
 * Ciclo de autoaperfeiçoamento do agente geral (no código, não em prompt):
 * métricas por ferramenta/skill → pré-condições → reflexão no fim da tarefa → lições em /memories/lições → até 3 lições
 * no início de tarefas parecidas → 👍/👎 ajusta as lições usadas. Métricas em [file]; lições no sistema de memória.
 */
class AgentLearning(private val file: File, private val memory: MemoryFiles) {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var state: LearningState = load()
    private val traces = ConcurrentHashMap<String, MutableList<LessonReflector.Step>>()
    private val skillsUsed = ConcurrentHashMap<String, MutableSet<String>>()
    private val injected = ConcurrentHashMap<String, List<TaskLesson>>()
    private val sessionType = ConcurrentHashMap<String, String>()
    private val precondFail = ConcurrentHashMap<String, Pair<Long, String>>()

    private fun load(): LearningState = runCatching { json.decodeFromString(LearningState.serializer(), file.readText()) }.getOrDefault(LearningState())

    @Synchronized private fun save() = runCatching {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp"); tmp.writeText(json.encodeToString(LearningState.serializer(), state)); tmp.renameTo(file)
    }.onFailure { dev.fluwy.app.diag.ErrorLog.log("learning", it) }

    init {
        TuneHooks.param = { k, d -> param(k, d) }
        TuneHooks.onPoll = { slug, ok, raw -> recordPoll(slug, ok, raw) }
        dev.fluwy.app.evolution.Evolution.failRate = { t -> state.tools[t]?.let { s -> if (s.ok + s.fail == 0) null else s.fail.toDouble() / (s.ok + s.fail) } }
        dev.fluwy.app.evolution.Evolution.failRateByType = { type, tool -> state.tools["$type|$tool"]?.let { s ->
            if (s.ok + s.fail == 0) null else s.fail.toDouble() / (s.ok + s.fail)
        } }
    }

    fun stats(): Map<String, ToolStat> = state.tools

    // ---- autoajuste de parâmetros (AutoTune) ----
    fun param(key: String, default: Double, sessionId: String? = null): Double = dev.fluwy.app.evolution.Evolution.param(key, sessionId) ?: AutoTune.num(state.tune, key, default)
    fun tuneLog(): List<TuneAdjust> = state.tune.log

    /** Modelo preferido aprendido para o tipo da tarefa desta sessão (só se ainda estiver entre os configurados). */
    fun preferredModel(sessionId: String, configured: List<String>): String? =
        dev.fluwy.app.evolution.Evolution.model(configured, sessionId) ?: sessionType[sessionId]?.let { state.tune.params["model:$it"] }?.takeIf { it in configured }

    @Synchronized fun recordPoll(slug: String, ok: Boolean, raw: String, now: Long = System.currentTimeMillis()) {
        state = state.copy(tools = ToolReliability.record(state.tools, "poll:$slug", "geral", ok, raw, "", now)); save()
    }

    /** Avalia os ajustes em curso e propõe novos (chamado no fim de cada tarefa). */
    @Synchronized fun autoTune(inp: AutoTune.Input, now: Long = System.currentTimeMillis()): List<TuneAdjust> {
        val evaluated = AutoTune.evaluate(state.tune, state.tools)
        val adj = AutoTune.propose(evaluated, inp.copy(stats = state.tools), now)
        state = state.copy(tune = AutoTune.apply(evaluated, adj)); save()
        return adj
    }

    @Synchronized fun revertTune(id: String) { state = state.copy(tune = AutoTune.revert(state.tune, id)); save() }
    fun typeOf(request: String) = FeedbackLessons.taskType(request)

    private val lastRequest = ConcurrentHashMap<String, String>()

    /** Novo pedido do usuário na sessão: fixa o tipo de tarefa (chamado a cada montagem do prompt; só reinicia se o pedido mudou). */
    fun beginTask(sessionId: String, request: String) {
        if (lastRequest.put(sessionId, request) == request) return
        sessionType[sessionId] = typeOf(request)
    }

    @Synchronized
    fun recordTool(sessionId: String, tool: String, apiSlug: String?, argsJson: String, ok: Boolean, raw: String, now: Long = System.currentTimeMillis()) {
        val type = sessionType[sessionId] ?: "geral"
        val name = if (tool == "webapi_call" && apiSlug != null) "webapi:$apiSlug" else tool
        state = state.copy(tools = ToolReliability.record(state.tools, name, type, ok, raw, argsJson, now))
        val kind = if (ok) "" else ToolReliability.kindOf(raw)
        traces.getOrPut(sessionId) { mutableListOf() }.add(LessonReflector.Step(name, ok, kind))
        ToolPreconditions.family(tool, apiSlug)?.let { f ->
            if (ok) precondFail.remove(f) else if (kind == "precondicao") precondFail[f] = now to firstLine(raw)
        }
        save()
    }

    private fun firstLine(raw: String) = raw.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(160)

    fun precondition(tool: String, apiSlug: String?, waStatus: String, now: Long = System.currentTimeMillis()): ToolPreconditions.Blocked? =
        ToolPreconditions.check(ToolPreconditions.family(tool, apiSlug), ToolPreconditions.isProbe(tool, apiSlug), precondFail, now, waStatus)

    fun provenTools(request: String): Set<String> =
        ToolReliability.provenFor(state.tools, typeOf(request)).filterNot { it.startsWith("webapi:") }.toSet()

    fun skillLoaded(sessionId: String, name: String) { skillsUsed.getOrPut(sessionId) { ConcurrentHashMap.newKeySet() }.add(name) }

    // ---- lições ----
    fun lessons(type: String): List<TaskLesson> =
        memory.resolve(LessonBook.path(type))?.takeIf { it.isFile }?.let { LessonBook.parse(type, it.readText()) }.orEmpty()

    @Synchronized private fun write(type: String, list: List<TaskLesson>) = runCatching {
        if (list.isEmpty()) memory.delete(LessonBook.path(type)) else memory.create(LessonBook.path(type), LessonBook.serialize(type, list))
    }

    fun allLessons(): List<TaskLesson> = memory.resolve(LessonBook.DIR)?.takeIf { it.isDirectory }?.listFiles()
        ?.filter { it.name.endsWith(".md") }?.flatMap { f -> lessons(f.name.removeSuffix(".md")) }.orEmpty()

    fun deleteLesson(l: TaskLesson) = write(l.type, lessons(l.type).filterNot { it == l })

    /** Bloco compacto (≤ 3 lições) para o início da tarefa; lembra quais foram usadas para o 👍/👎. */
    fun lessonsFor(sessionId: String, request: String): String {
        val pick = LessonBook.select(lessons(typeOf(request)).filter(LessonGuard::safe), request)
        if (pick.isEmpty()) return ""
        injected[sessionId] = pick
        return pick.joinToString("\n", transform = LessonBook::compact)
    }

    /** Fim da tarefa: atualiza skills usadas e devolve o pedido de reflexão (null = nada a aprender). */
    fun endTask(sessionId: String, request: String, success: Boolean, model: String = ""): Reflection? {
        val type = sessionType[sessionId] ?: typeOf(request)
        if (model.isNotBlank()) synchronized(this) {
            state = state.copy(tools = ToolReliability.record(state.tools, "model:$type|$model", "geral", success, "", "", System.currentTimeMillis())); save()
        }
        val steps = traces.remove(sessionId).orEmpty()
        val skills = skillsUsed.remove(sessionId).orEmpty()
        if (skills.isNotEmpty()) synchronized(this) {
            var t = state.tools
            for (sk in skills) t = ToolReliability.record(t, SkillRanker.generalKey(sk), type, success, "", "", System.currentTimeMillis())
            state = state.copy(tools = t); save()
        }
        if (LessonGuard.untrusted(request) || !LessonReflector.worth(steps)) return null
        return Reflection(type, FeedbackLessons.clean(request, 160), LessonReflector.trace(steps), steps, success)
    }

    data class Reflection(val type: String, val request: String, val trace: String, val steps: List<LessonReflector.Step>, val success: Boolean)

    /** Grava a lição (do modelo ou heurística) se passar na guarda de segurança. */
    fun learn(r: Reflection, modelReply: String?): TaskLesson? {
        val l = modelReply?.let { LessonReflector.parse(r.type, it) } ?: LessonReflector.heuristic(r.type, r.steps) ?: return null
        val clean = l.copy(worked = FeedbackLessons.clean(l.worked, 160), failed = FeedbackLessons.clean(l.failed, 160), fix = FeedbackLessons.clean(l.fix, 200))
        if (!LessonGuard.safe(clean)) return null
        write(r.type, LessonBook.merge(lessons(r.type), clean))
        return clean
    }

    fun onFeedback(sessionId: String, rating: Int) {
        val used = injected[sessionId].orEmpty()
        if (used.isEmpty()) return
        val type = used.first().type
        write(type, LessonBook.feedback(lessons(type), used, if (rating > 0) 1 else -1))
    }

    fun resetMetrics() { synchronized(this) { state = LearningState(tune = state.tune); save() } }
}
