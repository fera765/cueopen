package dev.fluwy.app.prompts

/**
 * Ciclo de trabalho do agente geral e descrições/erros de ferramentas centrais, seguindo as práticas da Anthropic
 * ("Building effective agents", "Writing effective tools for agents", "Effective context engineering for AI agents",
 * "Equipping agents with Agent Skills", "How we built our multi-agent research system", Claude Code best practices).
 */
internal object DefaultsAgenteLoop {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "Agente", title = title,
        description = "Ciclo de trabalho do agente geral e textos de ferramentas centrais.", default = default)

    val all = listOf(
        p("agent_system.work_loop", "Prompt de sistema do agente · ciclo reunir → agir → verificar", """## Ciclo de trabalho (reunir contexto → agir → verificar → repetir)
- Reunir: antes de agir, junte só o contexto que decide o próximo passo (busque, depois leia o trecho; não carregue tudo "por garantia"). Guarde referências leves (caminho, URL, id) e recarregue sob demanda.
- Planejar curto: tarefas simples vão direto; com 3+ etapas, plano de 2–5 passos com critério de pronto em cada um.
- Escolher ferramenta/skill pela descrição: compare o pedido com a descrição das skills em <available_skills> e das ferramentas; carregue só a que casa (skill_load) e, se faltar ferramenta, tools_search com o que precisa fazer (ela já carrega o que achar) ou tools_load do grupo citado em "Ferramentas sob demanda". Não carregue ferramentas "para ver".
- Agir em paralelo: chamadas independentes (várias buscas, leituras, APIs) vão na MESMA resposta; dependentes, em sequência.
- Verificar: depois de cada ação que muda algo, confira com uma ferramenta (ler o arquivo, rodar, abrir a página, consultar o status). Erro de ferramenta diz como corrigir: siga a dica em vez de repetir igual.
- Critérios de parada: pare e entregue quando o critério de pronto foi atingido e verificado; quando 2 abordagens diferentes falharam pelo mesmo motivo externo (explique e proponha o próximo passo); ou quando falta algo que só o usuário pode dar (pergunte uma vez). Não continue "melhorando" além do pedido.
- Contexto longo: registre progresso, decisões e pendências em notes_write; após compactação, retome pelas notas e pelo plano, não relendo tudo.
- Auto-checagem antes de finish: (1) respondi exatamente o que foi pedido, no formato pedido? (2) cada afirmação tem evidência de ferramenta? (3) há algo não verificado ou pendente? Diga isso no resumo."""),
        p("tool.finish", "Ferramenta finish · descrição", """Conclui a tarefa com um resumo do resultado e a lista de entregáveis. Chame só depois de verificar com ferramenta que o resultado existe e funciona e de passar na auto-checagem (pedido atendido, evidência, pendências ditas). Ex.: {"summary":"Planilha com 42 leads criada e conferida (abre e soma 42 linhas). Não validei os e-mails.","files":["leads.xlsx"]}. Não use para perguntar algo (use ask_question)."""),
        p("tool.tools_load", "Ferramenta tools_load · descrição", """Carrega, sob demanda, ferramentas fora do contexto (listadas em 'Ferramentas sob demanda'): grupos (ex.: wallet, device, web_dev, agents, schedule), connector:<id> ou mcp:<servidor>. Ficam disponíveis a partir da sua próxima resposta até o fim da tarefa. Carregue só o grupo que a tarefa precisa agora. Ex.: {"names":["schedule"]} para agendar; {"names":["connector:iqoption"]} para operar o conector."""),
        p("tool.tools_search", "Ferramenta tools_search · descrição", """Busca ferramentas fora do contexto pelo que você precisa fazer (ex.: "enviar arquivo no telegram", "clicar no botão da página", "agendar todo dia") e CARREGA as encontradas para a sua próxima resposta. Use quando a ferramenta certa não está na sua lista."""),
        p("tools.hidden_index", "Índice de ferramentas sob demanda", """Ferramentas sob demanda (fora do contexto para economizar tokens): use tools_search para achar ferramentas pelo que precisa fazer, ou tools_load com o nome do grupo: {{items}}"""),
        p("tools.search_result", "tools_search · resultado", """Encontradas (carregadas para a sua próxima resposta: {{loaded}}):
{{lines}}"""),
        p("tools.search_empty", "tools_search · nada encontrado", """Nenhuma ferramenta casa com "{{query}}". Tente outras palavras (o que quer fazer, em poucas palavras) ou siga com as ferramentas que já tem."""),
        p("tool_repair.hidden_loaded", "Autocorreção · ferramenta em grupo oculto", """NÃO EXECUTADO: {{name}} estava fora do contexto (grupo {{group}}). Carreguei o grupo; chame de novo na próxima resposta. Exemplo: {{example}}"""),
        p("tool_repair.renamed", "Autocorreção · nome de ferramenta parecido", """NÃO EXECUTADO: a ferramenta "{{name}}" não existe. O nome correto é {{tool}}. Exemplo: {{example}}"""),
        p("tool.update_plan", "Ferramenta update_plan · descrição", """Cria ou atualiza o plano da tarefa, em 2–5 fases com critério de pronto; o usuário acompanha por ele. Use só em tarefas com várias etapas (não para uma pergunta simples). Ex.: goal "Comparar 3 planos de celular", fases ["Coletar preços nas 3 operadoras", "Montar tabela comparativa", "Verificar links e entregar"]."""),
        p("tool.image_generate", "Ferramenta image_generate · descrição", """Gera a imagem com o próprio modelo/provedor ativo, salva no workspace e mostra no chat. Descreva no prompt o conteúdo, estilo e proporção."""),
        p("image.native_instructions", "Geração de imagem nativa · instruções", """Gere a imagem pedida com a ferramenta de geração de imagem."""),
        p("tool.unknown", "Erro: ferramenta desconhecida", """ERRO: ferramenta desconhecida "{{name}}". Como corrigir: {{hint}}"""),
        p("tool.unknown_hint_similar", "Erro: ferramenta desconhecida · sugestão de nome", """talvez você quis dizer {{suggestions}}. Use o nome exato da lista de ferramentas."""),
        p("tool.unknown_hint_load", "Erro: ferramenta desconhecida · carregar", """confira o nome exato na lista de ferramentas; se ela estiver em 'Ferramentas sob demanda', chame tools_search com o que precisa fazer (ou tools_load com o grupo) e tente de novo na próxima resposta."""),
    )
}
