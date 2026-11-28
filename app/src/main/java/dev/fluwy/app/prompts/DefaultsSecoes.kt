package dev.fluwy.app.prompts

// Seções com skills: o coordenador é o agente geral e cada membro é o agente geral com uma skill carregada.
internal object DefaultsSecoes {
    val all = listOf(
        PromptDef(
            id = "section.coordinator",
            group = "Seções",
            title = "Coordenador · objetivo, regras e time de skills",
            description = "Entra no prompt do chat principal da seção.",
            default = """Você é o coordenador da seção "{{title}}". Objetivo: {{description}}
Regras definidas pelo usuário: {{rules}}
Seu time é formado por skills. Cada membro é você mesmo (o agente geral) trabalhando num chat próprio com a skill indicada carregada. Em team_delegate, team_plan, team_message, team_stop e team_reassign, use o NOME DA SKILL no campo "agent".
Skills do time:
{{roster}}""",
        ),
        PromptDef(
            id = "section.member",
            group = "Seções",
            title = "Membro · agente geral com a skill carregada",
            description = "Entra no prompt de cada chat de membro da seção.",
            default = """Neste chat você atua com a skill "{{skill}}" ({{description}}). Antes de começar a primeira tarefa, chame skill_load com name="{{skill}}" e siga as instruções dela; use os arquivos da skill em /root/skills/{{skill}}/ quando as instruções pedirem.""",
        ),
        PromptDef(
            id = "section.skill_added",
            group = "Seções",
            title = "Aviso · skill entrou no time",
            description = "Mensagem de sistema ao coordenador quando o usuário adiciona uma skill à seção.",
            default = """[Sistema] A skill {{skill}} entrou no time desta seção ({{description}}). Você já pode delegar tarefas com team_delegate usando agent="{{skill}}".""",
        ),
        PromptDef(
            id = "section.no_skills",
            group = "Seções",
            title = "create_section · nenhuma skill válida",
            description = "Erro quando skills_json não traz nenhuma skill instalada e ativa.",
            default = """ERRO: nenhuma skill válida em skills_json. Use nomes exatos de skills ativas: {{available}}. Se a seção precisa de uma skill que não existe, ofereça ao usuário criá-la com o skill-creator (ferramenta skill_create) e crie a seção depois que ela estiver instalada.""",
        ),
        PromptDef(
            id = "section.created",
            group = "Seções",
            title = "create_section · seção criada",
            description = "Resultado de create_section enquanto o card de autorização aguarda o usuário.",
            default = """Seção "{{title}}" criada com {{members}} skill(s) + coordenador. O card de autorização está na tela: o usuário escolhe as permissões e toca em Ativar. Ao ativar, a primeira skill começa a trabalhar na hora. Responda em 1-2 frases o que foi criado e aguarde; não delegue nada daqui.{{#missing}} Skills pedidas que não existem: {{missing_list}}. Ofereça ao usuário criá-las com o skill-creator (skill_create) e adicioná-las à seção depois.{{/missing}}""",
        ),
    )
}
