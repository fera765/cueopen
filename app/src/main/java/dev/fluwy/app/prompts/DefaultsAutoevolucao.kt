package dev.fluwy.app.prompts

// Evolução local (evolve).
internal object DefaultsAutoevolucao {
    private fun p(id: String, d: String) = PromptDef(id = id, group = "Autoevolução", title = id, description = "", default = d)

    val all = listOf(
        p("evo.tool", """Altera a camada evolutiva local (JSON em policy/*.json ou ui/*.json; params por chave: order:, skill:, timeout:webapi:, retries:webapi:, poll:, model, compact:factor; ou tokens de tema). Entra em canário e é revertida se as métricas piorarem."""),
        p("evo.off", """Evolução local desligada."""),
        p("evo.done", """{{msg}}"""),
    )
}
