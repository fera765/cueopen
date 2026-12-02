package dev.fluwy.app.prompts

// Textos do skill-creator (planejar, gerar, avaliar em contexto separado e revisar). Usados por skills/creator/*.
internal object DefaultsSkillCreator {
    private const val G = "Skills · skill-creator"

    val all = listOf(
        PromptDef(
            id = "skill_creator.paused",
            group = G,
            title = "Skill-creator pausado",
            description = "Mensagem no chat quando o usuário pausa o skill-creator.",
            default = """Skill-creator pausado. O rascunho atual ficou salvo em /root/workspace/skill-rascunhos/{{draft}}. Para continuar de onde parou, envie `/skill-creator continuar`.""",
        ),
        PromptDef(
            id = "skill_creator.quick_request",
            group = G,
            title = "Modo rápido · pedido de skill de especialista",
            description = "Pedido enviado ao planejador quando o exército ou uma seção precisa de um especialista que ainda não existe.",
            default = """Crie uma skill de especialista para o papel "{{role}}". Ela será carregada por um agente geral que vai executar tarefas como esta:
{{task}}
A skill precisa ser completa e reutilizável, com esta estrutura OBRIGATÓRIA:
- SKILL.md: frontmatter só com name e description (o que faz e quando usar, com termos que o usuário diria) e o passo a passo, citando os arquivos abaixo pelo caminho.
- conhecimento/: ao menos 1 referência .md do domínio (boas práticas, checklists, padrões).
- assets/: ao menos 1 modelo de formato de saída (ex.: assets/modelo-saida.md) que o especialista preenche ao entregar.
{{#scripts}}- scripts/: ao menos 1 script (.py, .sh ou .js) para a parte determinística da tarefa (cálculo, conversão, verificação, build ou deploy); roda só no sandbox.
{{/scripts}}Proibido: 'allowed-tools' ou qualquer concessão de permissão no frontmatter; senhas, tokens ou chaves reais nos arquivos (use placeholders como <SUA_CHAVE>).""",
        ),
        PromptDef(
            id = "skill_creator.plan",
            group = G,
            title = "Planejar a skill",
            description = "Capturar a intenção: casos de uso, gatilhos, divisão SKILL.md/conhecimento/scripts e, se faltar o essencial, perguntas (flag ask). Saída JSON.",
            default = """Você é o skill-creator do Fluwy e segue o processo da Anthropic para criar Agent Skills.
Pedido do usuário: {{request}}
Skills que já existem (não duplique): {{existing}}

Etapa 1 — capturar a intenção (rápido e preciso):
1. O que a skill deve permitir fazer? Quando deve acionar (pedidos e termos do usuário)? Qual o formato da saída?
2. Liste 3 a 6 casos de uso concretos e os gatilhos (quando usar e quando NÃO usar).
3. Divulgação progressiva: SKILL.md só com o essencial (Claude já é capaz; não explique o óbvio); referências longas em conhecimento/*.md; operações determinísticas ou repetitivas em scripts/.
4. Graus de liberdade: instruções abertas quando várias abordagens servem; passos exatos ou script quando a tarefa é frágil.
5. description em terceira pessoa: O QUE faz + QUANDO usar (termos que o usuário diria), até 1024 caracteres, sem tags XML.
6. name: minúsculas, números e hífens, até 64 caracteres, sem "anthropic" nem "claude" (prefira forma de gerúndio ou substantivo claro).
{{#ask}}
7. Se faltar informação ESSENCIAL que você não consegue presumir com segurança (ex.: formato de saída obrigatório, público, fonte de dados), devolva até 3 perguntas curtas em "questions". Na dúvida razoável, presuma e deixe "questions" vazio.
{{/ask}}

Responda SOMENTE com JSON:
{"name": "...", "description": "...", "use_cases": ["..."], "triggers": ["..."], "not_triggers": ["..."], "skill_md": "o que entra no SKILL.md", "knowledge": ["conhecimento/arquivo.md: conteúdo"], "scripts": ["scripts/arquivo.py: o que faz"]{{#ask}}, "questions": []{{/ask}}}""",
        ),
        PromptDef(
            id = "skill_creator.generate",
            group = G,
            title = "Gerar os arquivos da skill",
            description = "Escreve a skill mínima que resolve os evals já criados (SKILL.md conciso, conhecimento/, scripts/). Saída JSON com os arquivos.",
            default = """Você é o skill-creator do Fluwy. Os evals já foram escritos (evals antes da documentação). Escreva a skill MÍNIMA que faz esses casos passarem.
Pedido do usuário: {{request}}
Plano (JSON):
{{plan}}

Evals que a skill precisa resolver:
{{evals}}

Regras (boas práticas da Anthropic):
- SKILL.md começa com frontmatter YAML entre linhas '---' contendo SOMENTE name e description (opcionais: license, allowed-tools, metadata). name exatamente "{{name}}"; description em terceira pessoa com o que faz + quando usar.
- Corpo conciso: só o que o modelo ainda não sabe. Imperativo. Seções curtas: "Passo a passo", "Formato da saída" e "Arquivos" (quando houver). Bem menos de 500 linhas.
- Detalhes e referências longas em conhecimento/*.md (um nível de profundidade); o SKILL.md diz QUANDO ler cada um, pelo caminho /root/skills/{{name}}/conhecimento/....
- Operações determinísticas (cálculo, conversão, validação) em scripts/, chamadas pelo caminho completo (ex.: python3 /root/skills/{{name}}/scripts/x.py). Sem segredos, sem rede desnecessária, sem binários.
- Não escreva evals/ (já existem). Caminhos permitidos: SKILL.md, conhecimento/..., scripts/..., assets/.... Sem "..".

Responda SOMENTE com JSON: {"files": {"SKILL.md": "conteúdo", "conhecimento/x.md": "conteúdo"}}""",
        ),
        PromptDef(
            id = "skill_creator.fix_invalid",
            group = G,
            title = "Corrigir arquivos inválidos",
            description = "Quando a validação (frontmatter, caminhos, tamanho) recusa os arquivos gerados.",
            default = """Os arquivos da skill foram recusados pela validação:
{{errors}}

Arquivos atuais (JSON):
{{files}}

Corrija apenas o necessário e responda SOMENTE com JSON: {"files": {"SKILL.md": "conteúdo", ...}} com TODOS os arquivos.""",
        ),
        PromptDef(
            id = "skill_creator.revise",
            group = G,
            title = "Revisar a skill a partir das falhas",
            description = "Iteração: recebe os casos que falharam e reescreve SKILL.md/conhecimento/scripts.",
            default = """Você é o skill-creator do Fluwy. A skill "{{name}}" foi testada em contexto separado e passou em {{score}}.
Pedido original do usuário: {{request}}

Falhas observadas (prompt do caso, critério e motivo do avaliador):
{{failures}}

Arquivos atuais (JSON):
{{files}}

Itere a partir das falhas observadas, sem quebrar o que passou:
- [execução]: torne explícito o passo ou o formato que faltou (um exemplo curto ajuda); mova detalhes longos para conhecimento/; use script quando a operação for determinística.
- [não acionou] / [não devia acionar]: ajuste a description (o que faz + quando usar + quando não usar).
- Não acrescente texto que não resolve nenhuma falha. Mantenha o name "{{name}}" e não escreva evals/.

Responda SOMENTE com JSON: {"files": {"SKILL.md": "conteúdo", ...}} com TODOS os arquivos.""",
        ),
        PromptDef(
            id = "skill_creator.cases",
            group = G,
            title = "Criar os casos de teste",
            description = "Evals primeiro: {{positive}} prompts realistas com expectations verificáveis + {{negative}} casos que não devem acionar, escritos antes da skill.",
            default = """Escreva os evals ANTES da skill (processo da Anthropic: evals primeiro, depois a skill mínima que os resolve).
Skill planejada: {{name}}
description planejada: {{description}}
Pedido original do usuário: {{request}}
Plano:
{{plan}}

Crie {{positive}} casos POSITIVOS: pedidos realistas e variados (como um usuário escreveria, com detalhes concretos) que devem usar a skill. Cada um com expected_output (1 frase) e 2 a 4 expectations objetivas e verificáveis só pela resposta (ex.: "lista exatamente 5 títulos", "inclui a seção Riscos").
Crie {{negative}} casos NEGATIVOS: pedidos parecidos no tema (quase acionam), mas que NÃO devem acionar a skill.

Responda SOMENTE com JSON:
{"evals": [{"prompt": "...", "expected_output": "...", "expectations": ["..."], "should_trigger": true}, {"prompt": "...", "expected_output": "", "expectations": [], "should_trigger": false}]}""",
        ),
        PromptDef(
            id = "skill_creator.run",
            group = G,
            title = "Execução isolada de um caso",
            description = "System da chamada isolada: o system do agente geral + a skill carregada como skill_load faria (sem histórico do chat).",
            default = """{{agent}}

# Contexto de avaliação
Você já chamou skill_load e recebeu o resultado abaixo. Não há ferramentas nesta conversa: responda direto com o resultado final que entregaria ao usuário, seguindo a skill.

{{skill}}

## Conteúdo dos arquivos complementares (o que file_read devolveria)
{{files}}""",
        ),
        PromptDef(
            id = "skill_creator.trigger",
            group = G,
            title = "Teste de acionamento",
            description = "O modelo decide, só por name + description, se usaria a skill para o pedido. Saída JSON.",
            default = """Você é o agente geral do Fluwy. Skills disponíveis (só nome e descrição):
- {{name}}: {{description}}
{{others}}

Pedido do usuário: {{prompt}}

Você chamaria skill_load("{{name}}") para atender este pedido? Use a skill só se o pedido corresponder à descrição dela.
Responda SOMENTE com JSON: {"use": true ou false, "motivo": "..."}""",
        ),
        PromptDef(
            id = "skill_creator.judge",
            group = G,
            title = "Avaliador",
            description = "Grader (agents/grader.md da Anthropic): julga CADA expectation com passed + evidence. Saída JSON {expectations:[...]}.",
            default = """Você é o grader, um avaliador rigoroso e objetivo: avalie cada expectation separadamente.

Pedido: {{prompt}}
Saída esperada (referência): {{expected}}

Expectations:
{{criteria}}

Resposta avaliada:
<<<
{{answer}}
>>>

Para cada expectation: passed=true só com evidência clara na resposta (cite o trecho); na dúvida ou se só parece atender na superfície, false. Não avalie estilo além das expectations.
Responda SOMENTE com JSON, uma entrada por expectation, na mesma ordem e com o mesmo texto:
{"expectations": [{"text": "...", "passed": true ou false, "evidence": "trecho citado ou o que faltou"}]}""",
        ),
        PromptDef(
            id = "skill_creator.baseline_run",
            group = G,
            title = "Linha de base (sem a skill)",
            description = "System da chamada isolada que mede o mesmo caso SEM a skill, para comparar com skill x sem skill.",
            default = """{{agent}}

# Contexto de avaliação
Não há ferramentas nem skills carregadas nesta conversa. Responda direto com o resultado final que entregaria ao usuário.""",
        ),
        PromptDef(
            id = "skill_creator.description",
            group = G,
            title = "Otimizar a description (acionamento)",
            description = "Quando só o acionamento falhou: reescreve a description com os casos que devem e não devem acionar. Saída JSON.",
            default = """Otimize a description da skill "{{name}}" para acionamento. O agente decide usar a skill SÓ por name + description.
description atual: {{description}}

Falhas de acionamento:
{{failures}}

Pedidos que DEVEM acionar:
{{should}}

Pedidos que NÃO devem acionar:
{{should_not}}

Escreva em terceira pessoa: o que faz + "Use quando …" com os termos que o usuário diria + quando não usar, se ajudar a separar dos casos negativos. Até 1024 caracteres, sem tags XML, uma linha.
Responda SOMENTE com JSON: {"description": "..."}""",
        ),
        PromptDef(
            id = "skill_creator.edit",
            group = G,
            title = "Editar uma skill existente",
            description = "Modo edição: aplica mudanças mínimas e focadas pedidas pelo usuário (flag retry com as falhas dos evals). Saída JSON.",
            default = """Você é o skill-creator do Fluwy em modo EDIÇÃO da skill "{{name}}".
Pedido de mudança do usuário: {{request}}

Arquivos atuais (JSON):
{{files}}
{{#retry}}

A versão editada falhou nestes evals (contexto separado). Corrija a causa sem desfazer o pedido:
{{failures}}
{{/retry}}

Regras:
- Mudanças MÍNIMAS e focadas no pedido; não reescreva o que não precisa mudar. Mantenha name "{{name}}" e o padrão: SKILL.md conciso, detalhes em conhecimento/, operações determinísticas em scripts/.
- Se o pedido mudar quando a skill deve ser usada, ajuste a description (terceira pessoa, o que faz + quando usar).
- Não escreva evals/.

Responda SOMENTE com JSON: {"files": {"caminho": "conteúdo COMPLETO de cada arquivo alterado ou novo"}, "deleted": ["caminho de arquivo a apagar"], "summary": "resumo curto em pt-BR do que mudou"}""",
        ),
        PromptDef(
            id = "skill_creator.edit_cases",
            group = G,
            title = "Casos novos de uma edição",
            description = "Modo edição: casos que verificam o pedido de mudança, somados aos evals salvos da skill. Saída JSON.",
            default = """A skill "{{name}}" vai ser editada.
description atual: {{description}}
Pedido de mudança: {{request}}
Evals que já existem:
{{existing}}

Crie {{positive}} casos POSITIVOS novos que só passam se a mudança pedida for aplicada (expectations objetivas e verificáveis pela resposta) e {{negative}} caso(s) que NÃO devem acionar a skill. Não repita os existentes.

Responda SOMENTE com JSON:
{"evals": [{"prompt": "...", "expected_output": "...", "expectations": ["..."], "should_trigger": true}, {"prompt": "...", "expectations": [], "should_trigger": false}]}""",
        ),
        PromptDef(
            id = "skill_creator.with_answers",
            group = G,
            title = "Pedido completado com as respostas",
            description = "Junta o pedido original às respostas do card de perguntas da captura de intenção.",
            default = """{{request}}

Respostas do usuário às perguntas essenciais:
{{answers}}""",
        ),
        PromptDef(
            id = "skill_creator.started",
            group = G,
            title = "skill_create · iniciado",
            description = "Resultado da ferramenta skill_create quando o fluxo começa.",
            default = """O skill-creator começou em segundo plano; o progresso e o placar de cada rodada aparecem no chat e o resultado chega numa mensagem própria. Responda em 1 frase que a skill está sendo criada e testada, e não repita o trabalho.""",
        ),
        PromptDef(
            id = "skill_creator.busy",
            group = G,
            title = "skill_create · já em andamento",
            description = "Quando já existe um skill-creator rodando neste chat.",
            default = """Já há um skill-creator em andamento neste chat. Aguarde o resultado antes de pedir outra skill.""",
        ),
    )
}
