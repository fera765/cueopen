package dev.fluwy.app.prompts

/** Economia de tokens, feedback 👍/👎, memória por arquivos (/memories) e agendamento por linguagem natural. */
internal object DefaultsEconomiaMemoria {
    private fun p(id: String, group: String, title: String, default: String) = PromptDef(id = id, group = group, title = title,
        description = "Texto enviado ao modelo ($title).", default = default)

    val all = listOf(
        p("economy.read_unchanged", "Agente", "Leitura inalterada (cache por hash)",
            """[Inalterado desde a leitura #{{n}}: {{path}} (linhas {{from}}–{{to}}) tem o mesmo conteúdo que você já leu. Use o que está no contexto.]"""),
        p("memory_files.tool", "Memória", "Ferramenta memory · descrição",
            """Memória em arquivos por tópico (diretório /memories), que persiste entre conversas. Comandos: view (lista /memories ou mostra um arquivo com números de linha; view_range opcional), create (path + file_text; cria ou substitui), str_replace (old_str único → new_str), insert (insert_line + insert_text), delete, rename (new_path). Grave só aprendizados DURÁVEIS (preferências, decisões, como algo funciona), um arquivo por tópico (ex.: /memories/preferencias.md, /memories/projetos/site.md), curtos e atualizados (edite em vez de duplicar). Opcional: linha "expira: AAAA-MM-DD" para fatos temporários. NUNCA grave senhas, tokens, códigos, cartões ou documentos; o app recusa."""),
        p("memory_files.section", "Memória", "Prompt de sistema · diretório de memória",
            """## Diretório de memória (/memories)
Arquivos (caminho — 1ª linha). Antes de tarefas destes tópicos, leia o arquivo (memory view); atualize-o ao aprender algo durável.
{{index}}"""),
        p("feedback.section", "Memória", "Prompt de sistema · lições do feedback 👍/👎",
            """## Lições ({{type}}; feedback e tarefas anteriores)
{{lessons}}"""),
        p("learning.reflect", "Memória", "Reflexão pós-tarefa",
            """Tarefa ({{type}}, {{status}}): {{request}}
Ferramentas: {{trace}}
UMA lição reutilizável, sem dados pessoais:
funcionou: …
falhou: …
correção: …
Nada a aprender: NADA"""),
        p("learning.experience_hint", "Agente", "Erro já visto com correção aprendida",
            """Experiência: este erro já aconteceu {{seen}}× e foi resolvido {{resolved}}×. O que funcionou antes ({{tool}}): {{fix}}"""),
        p("team.reconsider", "Seções", "Etapa refeita várias vezes sem aprovação",
            """ATENÇÃO: a etapa {{task}} já voltou {{attempts}}× sem passar na revisão{{failed}}. Antes de outro redo, reconsidere a abordagem: se ela está correta e boa, mantenha-a e mude só a execução (instrução mais concreta, etapa menor, outra skill via team_reassign); se não está, troque de abordagem e replaneje com team_plan. Confira também se o critério da revisão é realmente necessário."""),
        p("hub.npm_broken", "Conectores", "npm corrompido sem reparo",
            """{{what}}: o npm do Linux do app está corrompido e o reparo automático não resolveu. Abra Apps › Conectores e toque em Reinstalar."""),
        p("learning.precondition", "Agente", "Pré-condição não atendida",
            """NÃO EXECUTADO: {{what}} sem login/conexão ({{why}}). Peça ao usuário para conectar e confira o status antes de repetir."""),
        p("learning.loop", "Agente", "Quebra-loop · mesma falha repetida",
            """PARE DE REPETIR. A ferramenta {{tool}} falhou {{count}}× seguidas com o MESMO erro. Repetir a mesma chamada não vai funcionar. Pare, diagnostique em 1 frase a causa real pela evidência do erro acima e MUDE de abordagem: corrija os parâmetros de forma concreta, use outra ferramenta, ou conclua a tarefa explicando o bloqueio ao usuário. NÃO envie de novo a mesma chamada."""),
        p("learning.reflect_tool", "Agente", "Reflexão estruturada na falha de ferramenta",
            """A chamada falhou. Antes de tentar de novo: diagnostique em 1 frase a causa pela evidência do erro acima e corrija a PRÓXIMA chamada de forma concreta (ajuste o parâmetro/formato específico ou troque de abordagem). Não repita a mesma chamada na esperança de outro resultado."""),
        p("learning.pre_finish", "Agente", "Verificar antes de concluir",
            """Antes de concluir: verifique o resultado com uma ferramenta, não só por autoexame — reconfira números rodando a conta, abra/cheque o arquivo gerado, confirme que citações/dados existem. Se já verificou e está correto, chame finish de novo que ele conclui. Esta checagem é pedida uma vez por tarefa."""),
        p("schedule.tool_add", "Agendamento", "Ferramenta cron_add · descrição",
            """Agenda uma tarefa para rodar sozinha (numa conversa nova e isolada) e enviar o resultado como notificação, guardado no histórico da tarefa. Use para pedidos como "todo dia às 8h me mande as notícias de X". Passe title, prompt (instrução autossuficiente) e when em linguagem natural (uma vez, diária, semanal, mensal, dias úteis ou cron). Fluxo obrigatório: chame SEM confirmed → o app devolve o entendimento (regra e próximas execuções); mostre ao usuário e peça confirmação (ask_question com Confirmar/Ajustar); só então chame de novo com confirmed=true. Para repetir por intervalo dentro desta mesma conversa, use set_schedule."""),
        p("schedule.confirm_needed", "Agendamento", "Agendamento · confirmar antes de criar",
            """[Ainda NÃO agendado] Entendi assim: {{summary}}
Mostre este entendimento ao usuário em uma frase e pergunte se confirma (ask_question: Confirmar / Ajustar). Só depois da confirmação chame a ferramenta de novo com os mesmos dados e confirmed=true."""),
        p("schedule.created", "Agendamento", "Agendamento · criado",
            """Tarefa agendada (id {{id}}): {{summary}}. Cada execução roda numa conversa nova, envia o resultado como notificação e fica no histórico da tarefa (Agenda › Agendadas). Pausar/editar: cron_update; remover: cron_remove. O Android pode atrasar alguns minutos por economia de bateria."""),
    )
}
