package dev.fluwy.app.prompts

// Qualidade da entrega: validação do UI kit (fluwyui) e chats de edição vinculados a um único item.
internal object DefaultsQualidade {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "Qualidade e edição", title = title,
        description = "Aviso montado conforme o contexto (UI kit inválido, edição vinculada a um item).", default = default)

    val all = listOf(
        p("uikit.invalid", "Aviso: bloco fluwyui inválido", """[Sistema] Um elemento do UI kit na sua resposta não pôde ser desenhado:
{{problems}}
Reenvie a resposta com o bloco ```fluwyui corrigido: chart precisa de labels (nome de cada categoria) e values numéricos, um por label, em todas as séries; pie usa 1 série com valores ≥ 0; informe unit quando houver (ex.: "%"). Não explique o erro ao usuário."""),
        p("edit_target.refused", "Edição vinculada: alteração fora do alvo recusada", """RECUSADO: este chat está vinculado só à {{kind}} "{{target}}". Não posso {{op}} "{{requested}}" aqui. Você pode mudar nome, versão, descrição e código do próprio item (salvar sempre substitui "{{target}}"; um slug novo renomeia o item). Para mexer em outro item, o usuário deve abrir a edição dele."""),
    )
}
