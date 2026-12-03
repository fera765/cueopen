package dev.fluwy.app.prompts

// Autoevolução (self_improve).
internal object DefaultsAutoevolucao {
    private fun p(id: String, d: String) = PromptDef(id = id, group = "Autoevolução", title = id, description = "", default = d)

    val all = listOf(
        p("self.tool", """Propõe melhoria no código do Fluwy por PR (nunca merge). 1ª chamada prepara o repo; edite; 2ª valida e mostra a proposta."""),
        p("self.off", """Autoevolução desligada ou sem repo/token. Não tente outro caminho."""),
        p("self.ready", """Repo em {{dir}}, branch {{branch}} (base {{base}}). Edite só agent/, testes de agent/, ui/Chat*|Agent*, docs/features/; depois chame self_improve de novo."""),
        p("self.refused", """RECUSADO: caminhos proibidos: {{paths}}. Reverta-os."""),
        p("self.wait", """Aguardando aprovação; aprovada, chame self_improve de novo."""),
        p("self.done", """{{msg}}"""),
    )
}
