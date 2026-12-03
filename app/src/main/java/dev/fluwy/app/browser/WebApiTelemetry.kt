package dev.fluwy.app.browser

/** Telemetria por etapa do [WebApiExecutor] (últimas chamadas por API), lida pelo diagnóstico. Puro (JVM). */
object WebApiTelemetry {
    enum class Stage(val label: String) {
        RESOLVE_ARGS("resolver args"), VALIDATE_SCHEMA("validar schema"), CACHE_GET("cache (leitura)"), PLAN("montar plano"),
        EXECUTE("executar"), DETECT_BLOCK("detectar bloqueio"), EXTRACT("extrair"), VALIDATE_OUTPUT("validar saída"), CACHE_PUT("cache (gravar)"),
    }

    data class Step(val stage: Stage, val ms: Long, val ok: Boolean, val note: String = "")
    data class Trace(val slug: String, val at: Long, val steps: List<Step>) {
        val ok get() = steps.all { it.ok }
        val failedAt get() = steps.firstOrNull { !it.ok }?.stage
        fun line(): String = slug + " " + (if (ok) "OK" else "FALHOU em " + failedAt?.label) + " · " +
            steps.joinToString(" → ") { it.stage.label + " " + it.ms + "ms" + (if (it.ok) "" else "✗") + (if (it.note.isNotBlank()) " (" + it.note.take(80) + ")" else "") }
    }

    class Recorder(private val slug: String, private val clock: () -> Long) {
        private val steps = ArrayList<Step>()
        private var t = clock()
        fun mark(stage: Stage, ok: Boolean = true, note: String = "") { val now = clock(); steps += Step(stage, now - t, ok, note); t = now }
        fun trace() = Trace(slug, clock(), steps.toList())
    }

    private const val MAX = 40
    private val traces = ArrayDeque<Trace>()
    @Synchronized fun record(t: Trace) { traces.addLast(t); while (traces.size > MAX) traces.removeFirst() }
    @Synchronized fun recent(slug: String? = null): List<Trace> = traces.filter { slug == null || it.slug == slug }
    /** Bloco de texto para o relatório de diagnóstico. */
    fun report(): String = recent().takeLast(15).joinToString("\n") { it.line() }.ifBlank { "(nenhuma chamada de Web API nesta execução)" }
    @Synchronized fun clear() = traces.clear()
}
