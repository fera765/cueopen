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
A skill precisa ser completa e reutilizável: SKILL.md com passo a passo e formato de saída; conhecimento/ com referências do domínio quando forem longas; scripts/ quando houver cálculo, conversão ou verificação repetível. A description diz o que a skill faz e quando usar, com termos que o usuário diria.""",
        ),
        PromptDef(
            id = "skill_creator.plan",
            group = G,
            title = "Planejar a skill",
            description = "Primeira etapa: casos de uso, gatilhos e divisão entre SKILL.md, conhecimento/ e scripts/. Saída JSON.",
            default = """Você é o skill-creator do Fluwy e projeta Agent Skills no padrão Anthropic.
Pedido do usuário: {{request}}
Skills que já existem (não duplique): {{existing}}

Planeje a skill antes de escrever:
1. Liste 3 a 6 casos de uso concretos (pedidos reais que um usuário faria).
2. Liste os gatilhos: quando o agente deve usar a skill e quando NÃO deve.
3. Divulgação progressiva: decida o que vai no SKILL.md (passo a passo enxuto, imperativo, menos de 500 linhas), o que vai em conhecimento/*.md (referências longas, lidas só quando necessário) e o que vira scripts/ (tarefas determinísticas ou repetitivas; Python 3, Shell ou Node).
4. Escreva a description: diga O QUE a skill faz e QUANDO usar, em até 1024 caracteres, terceira pessoa, sem tags XML.
5. name: minúsculas, números e hífens, até 64 caracteres, sem "anthropic" nem "claude".

Responda SOMENTE com JSON:
{"name": "...", "description": "...", "use_cases": ["..."], "triggers": ["..."], "not_triggers": ["..."], "skill_md": "o que entra no SKILL.md", "knowledge": ["conhecimento/arquivo.md: conteúdo"], "scripts": ["scripts/arquivo.py: o que faz"]}""",
        ),
        PromptDef(
            id = "skill_creator.generate",
            group = G,
            title = "Gerar os arquivos da skill",
            description = "Segunda etapa: escreve SKILL.md, conhecimento/ e scripts/ a partir do plano. Saída JSON com os arquivos.",
            default = """Você é o skill-creator do Fluwy. Escreva a skill completa a partir do plano.
Pedido do usuário: {{request}}
Plano (JSON):
{{plan}}

Regras:
- SKILL.md começa com frontmatter YAML entre linhas '---' contendo SOMENTE name e description (opcionais: license, allowed-tools, metadata).
- O name do frontmatter é exatamente "{{name}}".
- Corpo do SKILL.md: instruções imperativas ("Faça", "Verifique"), seções "Quando usar", "Passo a passo", "Formato da saída" e "Arquivos" (quando houver). Menos de 500 linhas.
- Referências longas vão em conhecimento/*.md; o SKILL.md diz QUANDO ler cada uma, pelo caminho /root/skills/{{name}}/conhecimento/....
- Scripts vão em scripts/ e são chamados pelo caminho completo (ex.: python3 /root/skills/{{name}}/scripts/x.py). Sem segredos, sem rede desnecessária, sem binários.
- Caminhos relativos permitidos: SKILL.md, conhecimento/..., scripts/..., assets/.... Sem "..".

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
            default = """Você é o skill-creator do Fluwy. A skill "{{name}}" foi avaliada e passou em {{score}}.
Pedido original do usuário: {{request}}

Falhas (prompt do caso, critério e motivo do avaliador):
{{failures}}

Arquivos atuais (JSON):
{{files}}

Revise a skill para corrigir as causas das falhas, sem quebrar o que passou:
- Falha de execução: deixe as instruções mais explícitas, acrescente exemplos ou o formato de saída exigido, mova detalhes para conhecimento/ se o SKILL.md estiver longo.
- Falha de acionamento (usou quando não devia, ou não usou quando devia): ajuste a description (o que faz + quando usar + quando não usar).
- Mantenha o name "{{name}}" e o SKILL.md com menos de 500 linhas.

Responda SOMENTE com JSON: {"files": {"SKILL.md": "conteúdo", ...}} com TODOS os arquivos.""",
        ),
        PromptDef(
            id = "skill_creator.cases",
            group = G,
            title = "Criar os casos de teste",
            description = "Avaliação: {{positive}} prompts realistas com critérios verificáveis + {{negative}} casos que não devem acionar a skill.",
            default = """Crie casos de teste para avaliar a skill abaixo.
name: {{name}}
description: {{description}}
Pedido original do usuário: {{request}}

Crie {{positive}} casos POSITIVOS: pedidos realistas e variados (como um usuário escreveria, com detalhes concretos) que devem usar a skill, cada um com 2 a 4 critérios objetivos e verificáveis só pela resposta (ex.: "lista exatamente 5 títulos", "inclui a seção Riscos").
Crie {{negative}} casos NEGATIVOS: pedidos parecidos no tema, mas que NÃO devem acionar a skill.

Responda SOMENTE com JSON:
{"cases": [{"prompt": "...", "criteria": ["..."], "should_trigger": true}, {"prompt": "...", "criteria": [], "should_trigger": false}]}""",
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
            description = "Chamada separada que julga a resposta de um caso com rubrica objetiva. Saída JSON {pass, motivo}.",
            default = """Você é um avaliador rigoroso e objetivo. Julgue se a resposta cumpre TODOS os critérios.

Pedido: {{prompt}}

Critérios (todos obrigatórios):
{{criteria}}

Resposta avaliada:
<<<
{{answer}}
>>>

Rubrica: pass=true só se cada critério for claramente atendido pela resposta; na dúvida, false. Não avalie estilo além dos critérios.
Responda SOMENTE com JSON: {"pass": true ou false, "motivo": "frase curta citando o critério que falhou ou confirmando todos"}""",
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
