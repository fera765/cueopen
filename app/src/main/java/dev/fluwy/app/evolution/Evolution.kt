package dev.fluwy.app.evolution

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Ponto único da camada evolutiva local. Hooks lidos pelo agente:
 * - plan/pre-tool: `order:<ferramenta>` (ordem das ferramentas). Foco no núcleo (uso de ferramentas); skills não são evoluídas.
 * - retry/timeout: `timeout:webapi:<slug>`, `retries:webapi:<slug>`, `poll:<slug>` · pick-model: `model` · compactação: `compact:factor`
 * - post-tool / end-of-task: métricas (sucesso, falhas por ferramenta, tokens, tempo) que fecham os canários.
 * Desligada, sem módulos ou com erro no módulo → null = comportamento original. Sem Context até [init] (testes JVM).
 */
object Evolution {
    @Volatile var repo: EvolutionRepo? = null; private set
    private val engine = PolicyEngine()
    private val cache = ConcurrentHashMap<String, PolicyEngine.Module>()
    private data class Open(val start: Long, val tokens: Long, val type: String, val fails: MutableMap<String, Int> = ConcurrentHashMap(),
        val failedArgs: MutableSet<String> = ConcurrentHashMap.newKeySet(), val repeats: MutableMap<String, Int> = ConcurrentHashMap(),
        val calls: java.util.concurrent.atomic.AtomicInteger = java.util.concurrent.atomic.AtomicInteger())
    private val open = ConcurrentHashMap<String, Open>()
    private val _version = MutableStateFlow(0)
    /** Muda a cada aplicação/reversão/reset (a UI e o tema observam). */
    val version: StateFlow<Int> = _version
    @Volatile var failRate: (String) -> Double? = { null }
    @Volatile var failRateByType: (String, String) -> Double? = { _, _ -> null }
    @Volatile var log: (String) -> Unit = {}

    fun init(filesDir: File) { if (repo == null) attach(EvolutionRepo(File(filesDir, "evolution"))) }
    fun attach(r: EvolutionRepo?) { repo = r; experience = ExperienceMemory(r?.root?.let { File(it, "experience.json") }); reload() }

    /** Erro → correção aprendida (funciona mesmo com as políticas desligadas: é memória, não mudança de comportamento). */
    @Volatile private var lastConsolidation = 0L
    @Volatile var experience: ExperienceMemory = ExperienceMemory(null); private set

    /** Resultado de ferramenta para a memória de experiência; devolve a dica quando o erro já tem correção conhecida. */
    fun experienceFor(sessionId: String, tool: String, ok: Boolean, args: String, output: String): String? =
        if (ok) { experience.onSuccess(sessionId, tool, args); null } else experience.onFailure(sessionId, tool, output)

    @Volatile private var on = false
    val enabled: Boolean get() = on
    fun setEnabled(on: Boolean) { repo?.let { it.setState(it.state().copy(enabled = on)) }; reload() }

    fun reload() {
        cache.clear()
        val r = repo ?: run { on = false; return bump() }
        val st = r.state()
        on = st.enabled
        r.modules().filter { it.startsWith("policy/") && it !in st.disabled }.forEach { p ->
            runCatching { engine.parse(p, r.read(p)!!) }.onSuccess { cache[p] = it }.onFailure { disable(p, "JSON inválido") }
        }
        bump()
    }
    private fun bump() { _version.value = _version.value + 1 }

    /** Erro no módulo → desativa e volta ao padrão. */
    fun disable(path: String, why: String) {
        cache.remove(path)
        repo?.let { it.setState(it.state().let { s -> s.copy(disabled = s.disabled + (path to why.take(200))) }) }
        log("módulo $path desativado: $why")
    }

    /** Tipo de tarefa DA SESSÃO (não global): sem sessão, só vale se houver exatamente uma tarefa aberta. */
    fun typeFor(sessionId: String?): String =
        sessionId?.let { open[it]?.type } ?: open.values.map { it.type }.distinct().singleOrNull().orEmpty()

    private fun lookup(key: String, tool: String, sessionId: String?, f: (PolicyEngine.Module, PolicyEngine.Ctx) -> Any?): Any? {
        if (cache.isEmpty() || !enabled) return null
        val ctx = PolicyEngine.Ctx(typeFor(sessionId), tool, failRate, failRateByType)
        for ((p, m) in cache.toSortedMap()) {
            val v = try { f(m, ctx) } catch (e: Throwable) { disable(p, e.message ?: "erro"); null }
            if (v != null) return v
        }
        return null
    }

    /** Parâmetro numérico sobreposto pela camada (ou null). */
    fun param(key: String, sessionId: String? = null): Double? = lookup(key, key.substringAfter(':', ""), sessionId) { m, c -> engine.number(m, key, c) } as Double?

    /** Modelo sugerido, só se estiver entre os configurados pelo usuário. */
    fun model(configured: List<String>, sessionId: String? = null): String? =
        (lookup("model", "", sessionId) { m, c -> (engine.value(m, "model", c) as? JsonPrimitive)?.content } as String?)?.takeIf { it in configured }

    fun compactFactor(): Double = param("compact:factor") ?: 1.0

    fun onTaskBegin(sessionId: String, type: String, tokens: Long, now: Long = System.currentTimeMillis()) {
        open.putIfAbsent(sessionId, Open(now, tokens, type))
    }

    /** [args] só serve para detectar repetição de chamada que já falhou (guardado como hash, nunca o conteúdo). */
    fun onTool(sessionId: String, tool: String, ok: Boolean, args: String = "") {
        val o = open[sessionId] ?: return
        o.calls.incrementAndGet()
        val k = tool + "#" + args.hashCode()
        if (k in o.failedArgs) o.repeats.merge(tool, 1, Int::plus)
        if (!ok) { o.fails.merge(tool, 1, Int::plus); o.failedArgs += k }
    }

    fun onTaskEnd(sessionId: String, success: Boolean, tokens: Long, now: Long = System.currentTimeMillis()) {
        experience.endTask(sessionId)
        // Consolidação de memória de tempos em tempos (barata: só filtra a lista).
        if (System.currentTimeMillis() - lastConsolidation > 6 * 3600_000L) { lastConsolidation = System.currentTimeMillis(); runCatching { experience.consolidate() } }
        val o = open.remove(sessionId) ?: return
        val r = repo ?: return
        if (!enabled) return
        val decided = r.recordTask(EvoMetric(now, success, (tokens - o.tokens).coerceAtLeast(0), (now - o.start).coerceAtLeast(0), o.fails.toMap(), o.type, o.calls.get(), o.repeats.toMap()))
        decided.forEach { (c, d) -> log("canário ${c.id} ${c.path}: ${if (d.promote) "promovida" else "revertida"} (${d.reason})") }
        runCatching { r.trackExtras(now) }.onSuccess { made -> if (made.isNotEmpty()) log("registradas ${made.size} alteração(ões) em Web APIs/skills/workflows/lições") }
        if (decided.isNotEmpty()) reload()
        // Falhas recorrentes: propõe sozinho uma evolução (no máx. 1 por dia, sempre em canário).
        if (!success || o.fails.isNotEmpty() || o.repeats.isNotEmpty()) runCatching { AutoProposal.propose(r.metrics(), r.state(), now, r.read(AutoProposal.PATH)) }.getOrNull()?.let { p ->
            val res = evolve(p.goal, p.evidence, listOf(p.change), now)
            r.setState(r.state().copy(lastAuto = now))
            log("proposta automática: ${res.message}")
        }
    }

    /** Ferramenta evolve: valida, aplica em canário e recarrega. */
    fun evolve(goal: String, evidence: String, changes: List<EvolutionRepo.Change>, now: Long = System.currentTimeMillis()): EvolutionRepo.Result {
        val r = repo ?: return EvolutionRepo.Result(false, "camada indisponível")
        if (!enabled) return EvolutionRepo.Result(false, "desligada")
        if (goal.isBlank() || evidence.isBlank()) return EvolutionRepo.Result(false, "goal e evidence são obrigatórios")
        val res = r.apply(goal, evidence, changes, now) { c ->
            if (c.content == null || !c.path.startsWith("policy/")) EvoCommit.DEFAULT_CANARY
            else runCatching { engine.canaryTasks(engine.parse(c.path, c.content)) }.getOrDefault(EvoCommit.DEFAULT_CANARY)
        }
        if (res.ok) { r.setState(r.state().let { s -> s.copy(disabled = s.disabled - changes.map { it.path }.toSet()) }); smoke(res) }
        reload()
        return res
    }

    /** Teste de fumaça: avalia cada módulo novo com um contexto vazio; se falhar, reverte na hora. */
    private fun smoke(res: EvolutionRepo.Result) {
        val r = repo ?: return
        res.commits.filter { it.after != null && it.path.startsWith("policy/") }.forEach { c ->
            runCatching { val m = engine.parse(c.path, c.after!!); engine.value(m, "model", PolicyEngine.Ctx()); engine.number(m, "order:x", PolicyEngine.Ctx()) }
                .onFailure { r.revert(c.id, "teste de fumaça: ${it.message}", System.currentTimeMillis()) }
        }
    }

    fun revert(id: String): EvolutionRepo.Result = (repo?.revert(id, "revertida pelo usuário", System.currentTimeMillis()) ?: EvolutionRepo.Result(false, "")).also { reload() }

    fun reset() { val r = repo ?: return; val wasOn = enabled; r.reset(); open.clear(); experience = ExperienceMemory(File(r.root, "experience.json")); if (wasOn) r.setState(EvoState(enabled = true)); reload() }
}
