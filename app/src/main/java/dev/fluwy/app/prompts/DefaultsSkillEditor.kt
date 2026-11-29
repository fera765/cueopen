package dev.fluwy.app.prompts

// Textos do skill-editor ("Editar com IA" e ferramenta skill_edit). Usados por skills/creator/SkillEditRunner e agent/*.
internal object DefaultsSkillEditor {
    private const val G = "Skills · skill-editor"

    val all = listOf(
        PromptDef(
            id = "skill_editor.welcome",
            group = G,
            title = "Boas-vindas do chat de edição",
            description = "Primeira mensagem do chat aberto por \"Editar com IA\"; nada é enviado ao modelo até o usuário pedir.",
            default = """Você está editando a skill **{{name}}**.
{{description}}

Diga o que quer mudar (ex.: "inclua uma seção de exemplos", "a saída deve ser em tabela"). Cada pedido passa pelo skill-creator em modo edição: aplico mudanças mínimas, revalido, rodo os evals da skill e os casos novos do pedido em contexto separado e só substituo a skill instalada se passar em todos. Se falhar, a versão anterior continua.""",
        ),
        PromptDef(
            id = "skill_editor.tool",
            group = G,
            title = "Ferramenta skill_edit",
            description = "Descrição da ferramenta skill_edit do agente geral.",
            default = """Edita uma skill instalada com o skill-creator em modo edição: mudanças mínimas, revalidação, evals da skill + casos novos em contexto separado; só substitui a instalada se passar (senão mantém a anterior). O progresso, o diff e o resultado aparecem no chat. Use quando o usuário pedir para mudar/melhorar uma skill existente ("edite a skill X…"). Não use para criar skills novas (skill_create).""",
        ),
        PromptDef(
            id = "skill_editor.started",
            group = G,
            title = "skill_edit · iniciado",
            description = "Resultado da ferramenta skill_edit quando a edição começa.",
            default = """A edição da skill {{name}} começou em segundo plano; progresso, diff e resultado aparecem no chat. Responda em 1 frase que a skill está sendo editada e testada, e não repita o trabalho.""",
        ),
        PromptDef(
            id = "skill_editor.not_found",
            group = G,
            title = "skill_edit · skill não encontrada",
            description = "Quando o nome passado a skill_edit não existe.",
            default = """ERRO: não há skill chamada "{{name}}". Skills instaladas: {{available}}.""",
        ),
    )
}
