package dev.fluwy.app.prompts

// WhatsApp em lista e ask_select.
internal object DefaultsWhatsApp {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "WhatsApp e seleção", title = title,
        description = "Aviso de contexto.", default = default)

    val all = listOf(
        p("wa.multi_wait", "Envio em lista aguardando confirmação", """AGUARDANDO CONFIRMAÇÃO do envio para {{n}} destinatários. Nada enviado; aprovado, repita a MESMA chamada."""),
        p("wa.multi_denied", "Envio em lista negado", """NEGADO pelo usuário: envio em lista. Não tente de novo."""),
        p("select.shown", "Lista de seleção exibida", """Lista com {{n}} itens exibida; aguardando a seleção."""),
        p("select.answered", "Seleção confirmada", """[Seleção] Selecionados: {{n}} — ids: {{ids}}. Use só esses."""),
        p("select.dismissed", "Seleção cancelada", """[Seleção] O usuário fechou a lista sem escolher. Não envie nada."""),
        p("select.auto", "Seleção em modo autônomo", """MODO AUTÔNOMO: ninguém vai escolher. Decida com os dados que tem e continue."""),
    )
}
