package dev.fluwy.app.prompts

// Qualidade da entrega: validação do UI kit (fluwyui) e chats de edição vinculados a um único item.
internal object DefaultsQualidade {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "Qualidade e edição", title = title,
        description = "Aviso montado conforme o contexto (UI kit inválido, edição vinculada a um item).", default = default)

    val all = listOf(
        p("uikit.invalid", "Aviso: bloco fluwyui inválido", """[Sistema] Um elemento do UI kit na sua resposta não pôde ser desenhado:
{{problems}}
Reenvie a resposta com o bloco ```fluwyui corrigido: chart precisa de labels (nome de cada categoria) e values numéricos, um por label, em todas as séries; pie usa 1 série com valores ≥ 0; informe unit quando houver (ex.: "%"). Não explique o erro ao usuário."""),
        p("uikit.show_ui.ok", "show_ui: painel mostrado", """Mostrei {{n}} bloco(s) no chat.{{#warnings}} Ignorados: {{warnings}}.{{/warnings}} Não repita o conteúdo em texto: no máximo 2 frases (conclusão e próximo passo).{{#interactive}} A interação do usuário chega como [Seleção · UI].{{/interactive}}"""),
        p("uikit.show_ui.empty", "show_ui: nenhum bloco válido", """ERRO: nenhum bloco válido ({{problems}}). Envie blocks=[{"type":…, campos}] com tipos: {{types}}."""),
        p("uikit.answer", "UI kit: resposta do usuário a um bloco", """[Seleção · UI] "{{title}}": {{value}}"""),
        p("edit_target.refused", "Edição vinculada: alteração fora do alvo recusada", """RECUSADO: este chat está vinculado só à {{kind}} "{{target}}". Não posso {{op}} "{{requested}}" aqui. Você pode mudar nome, versão, descrição e código do próprio item (salvar sempre substitui "{{target}}"; um slug novo renomeia o item). Para mexer em outro item, o usuário deve abrir a edição dele."""),
    )
}
