package dev.fluwy.app.prompts

/** Economia de tokens, feedback 👍/👎, memória por arquivos (/memories) e agendamento por linguagem natural. */
internal object DefaultsEconomiaMemoria {
    private fun p(id: String, group: String, title: String, default: String) = PromptDef(id = id, group = group, title = title,
        description = "Texto enviado ao modelo ($title).", default = default)

    val all = listOf(
        p("economy.read_unchanged", "Agente", "Leitura inalterada (cache por hash)",
            """[Inalterado desde a leitura #{{n}}: {{path}} (linhas {{from}}–{{to}}) tem o mesmo conteúdo que você já leu. Use o que está no contexto.]"""),
    )
}
