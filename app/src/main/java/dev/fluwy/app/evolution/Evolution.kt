package dev.fluwy.app.evolution

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Ponto único da camada evolutiva local. Hooks lidos pelo agente:
 * - plan/pre-tool: `order:<ferramenta>` (ordem das ferramentas) · pick-skill: `skill:<nome>`
 * - retry/timeout: `timeout:webapi:<slug>`, `retries:webapi:<slug>`, `poll:<slug>` · pick-model: `model` · compactação: `compact:factor`
 * - post-tool / end-of-task: métricas (sucesso, falhas por ferramenta, tokens, tempo) que fecham os canários.
 * Desligada, sem módulos ou com erro no módulo → null = comportamento original. Sem Context até [init] (testes JVM).
 */
object Evolution {
    @Volatile var repo: EvolutionRepo? = null; private set
    private val engine = PolicyEngine()
    private val cache = ConcurrentHashMap<String, PolicyEngine.Module>()
    @Volatile private var currentType = ""
    private data class Open(val start: Long, val tokens: Long, val type: String, val fails: MutableMap<String, Int> = ConcurrentHashMap())
    private val open = ConcurrentHashMap<String, Open>()
    private val _version = MutableStateFlow(0)
    /** Muda a cada aplicação/reversão/reset (a UI e o tema observam). */
    val version: StateFlow<Int> = _version
    @Volatile var failRate: (String) -> Double? = { null }
    @Volatile var log: (String) -> Unit = {}

    fun init(filesDir: File) { if (repo == null) attach(EvolutionRepo(File(filesDir, "evolution"))) }
    fun attach(r: EvolutionRepo?) { repo = r; reload() }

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

    private fun lookup(key: String, tool: String, f: (PolicyEngine.Module, PolicyEngine.Ctx) -> Any?): Any? {
        if (cache.isEmpty() || !enabled) return null
        val ctx = PolicyEngine.Ctx(currentType, tool, failRate)
        for ((p, m) in cache.toSortedMap()) {
            val v = try { f(m, ctx) } catch (e: Throwable) { disable(p, e.message ?: "erro"); null }
            if (v != null) return v
        }
        return null
    }

    /** Parâmetro numérico sobreposto pela camada (ou null). */
    fun param(key: String): Double? = lookup(key, key.substringAfter(':', "")) { m, c -> engine.number(m, key, c) } as Double?

    /** Modelo sugerido, só se estiver entre os configurados pelo usuário. */
    fun model(configured: List<String>): String? =
        (lookup("model", "") { m, c -> (engine.value(m, "model", c) as? JsonPrimitive)?.content } as String?)?.takeIf { it in configured }

    fun compactFactor(): Double = param("compact:factor") ?: 1.0

    fun onTaskBegin(sessionId: String, type: String, tokens: Long, now: Long = System.currentTimeMillis()) {
        currentType = type
        open.putIfAbsent(sessionId, Open(now, tokens, type))
    }

    fun onTool(sessionId: String, tool: String, ok: Boolean) {
        if (!ok) open[sessionId]?.fails?.merge(tool, 1, Int::plus)
    }

    fun onTaskEnd(sessionId: String, success: Boolean, tokens: Long, now: Long = System.currentTimeMillis()) {
        val o = open.remove(sessionId) ?: return
        val r = repo ?: return
        if (!enabled) return
        val decided = r.recordTask(EvoMetric(now, success, (tokens - o.tokens).coerceAtLeast(0), (now - o.start).coerceAtLeast(0), o.fails.toMap()))
        decided.forEach { (c, d) -> log("canário ${c.id} ${c.path}: ${if (d.promote) "promovida" else "revertida"} (${d.reason})") }
        if (decided.isNotEmpty()) reload()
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

    fun reset() { val r = repo ?: return; val wasOn = enabled; r.reset(); open.clear(); if (wasOn) r.setState(EvoState(enabled = true)); reload() }
}
