package dev.fluwy.app.prompts

// Aprovações: respostas da trava de ações sensíveis configurada em Configurações › Aprovações.
internal object DefaultsAprovacoes {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "Aprovações", title = title,
        description = "Resposta devolvida ao agente quando a política de aprovação decide a ação.", default = default)

    val all = listOf(
        p("gate.blocked", "Ação bloqueada nas configurações", """BLOQUEADO: o usuário proibiu "{{category}}" em Configurações › Aprovações. Nada foi executado. Não tente de novo nem por outro caminho; siga sem essa ação ou finalize explicando o que ficou de fora."""),
        p("agent_system.approvals", "Regras de aprovação no prompt do agente", """Políticas de aprovação do usuário: {{rules}}. Ações bloqueadas nunca devem ser tentadas; nas que pedem aprovação, o app mostra um card e você espera."""),
    )
}
