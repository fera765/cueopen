package dev.fluwy.app.prompts

/** Economia de tokens, feedback 👍/👎, memória por arquivos (/memories) e agendamento por linguagem natural. */
internal object DefaultsEconomiaMemoria {
    private fun p(id: String, group: String, title: String, default: String) = PromptDef(id = id, group = group, title = title,
        description = "Texto enviado ao modelo ($title).", default = default)

    val all = listOf(
        p("economy.read_unchanged", "Agente", "Leitura inalterada (cache por hash)",
            """[Inalterado desde a leitura #{{n}}: {{path}} (linhas {{from}}–{{to}}) tem o mesmo conteúdo que você já leu. Use o que está no contexto.]"""),
        p("memory_files.tool", "Memória", "Ferramenta memory · descrição",
            """Memória em arquivos por tópico (diretório /memories), que persiste entre conversas. Comandos: view (lista /memories ou mostra um arquivo com números de linha; view_range opcional), create (path + file_text; cria ou substitui), str_replace (old_str único → new_str), insert (insert_line + insert_text), delete, rename (new_path). No INÍCIO de uma tarefa relevante, veja o arquivo do tópico antes de agir. Grave só aprendizados DURÁVEIS (preferências, decisões, como algo funciona, lições do que deu certo/errado), um arquivo por tópico (ex.: /memories/preferencias.md, /memories/projetos/site.md), curtos e atualizados (edite em vez de duplicar). Opcional: linha "expira: AAAA-MM-DD" para fatos temporários. NUNCA grave senhas, tokens, códigos, cartões ou documentos; o app recusa."""),
        p("memory_files.section", "Memória", "Prompt de sistema · diretório de memória",
            """## Diretório de memória (/memories)
Arquivos existentes (caminho — 1ª linha). Antes de tarefas sobre estes tópicos, leia o arquivo com memory view; ao aprender algo durável, atualize-o.
{{index}}"""),
        p("feedback.section", "Memória", "Prompt de sistema · lições do feedback 👍/👎",
            """## Lições do feedback (tipo de tarefa: {{type}}; sinais do usuário, use para ajustar a resposta)
{{lessons}}"""),
        p("schedule.tool_add", "Agendamento", "Ferramenta cron_add · descrição",
            """Agenda uma tarefa para rodar sozinha (numa conversa nova e isolada) e enviar o resultado como notificação, guardado no histórico da tarefa. Use para pedidos como "todo dia às 8h me mande as notícias de X". Passe title, prompt (instrução autossuficiente) e when em linguagem natural (uma vez, diária, semanal, mensal, dias úteis ou cron). Fluxo obrigatório: chame SEM confirmed → o app devolve o entendimento (regra e próximas execuções); mostre ao usuário e peça confirmação (ask_question com Confirmar/Ajustar); só então chame de novo com confirmed=true. Para repetir por intervalo dentro desta mesma conversa, use set_schedule."""),
        p("schedule.confirm_needed", "Agendamento", "Agendamento · confirmar antes de criar",
            """[Ainda NÃO agendado] Entendi assim: {{summary}}
Mostre este entendimento ao usuário em uma frase e pergunte se confirma (ask_question: Confirmar / Ajustar). Só depois da confirmação chame a ferramenta de novo com os mesmos dados e confirmed=true."""),
        p("schedule.created", "Agendamento", "Agendamento · criado",
            """Tarefa agendada (id {{id}}): {{summary}}. Cada execução roda numa conversa nova, envia o resultado como notificação e fica no histórico da tarefa (Agenda › Agendadas). Pausar/editar: cron_update; remover: cron_remove. O Android pode atrasar alguns minutos por economia de bateria."""),
    )
}
