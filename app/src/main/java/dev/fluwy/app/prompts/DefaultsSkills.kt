package dev.fluwy.app.prompts

// Textos que o motor de skills envia ao modelo (resultado de skill_load, erros e o skill-creator).
internal object DefaultsSkills {
    val all = listOf(
        PromptDef(
            id = "skills.load",
            group = "Skills",
            title = "skill_load · cabeçalho do SKILL.md carregado",
            description = "Resultado de skill_load: instruções da skill e a árvore de arquivos montada no sandbox.",
            default = """# Skill: {{name}}
Pasta da skill no terminal: {{path}}
Siga as instruções abaixo. Arquivos complementares: leia com file_read (ou cat) só quando as instruções pedirem; scripts rodam pelo shell a partir do caminho completo.

## Arquivos
{{tree}}

## SKILL.md
{{body}}""",
        ),
        PromptDef(
            id = "skills.not_found",
            group = "Skills",
            title = "skill_load · skill não encontrada",
            description = "Quando o nome pedido não existe ou está desativado.",
            default = """ERRO: não há skill ativa chamada "{{name}}". Skills ativas: {{available}}. Use exatamente um destes nomes, ou siga sem skill.""",
        ),
    ) + DefaultsSkillCreator.all + DefaultsSkillEditor.all
}
