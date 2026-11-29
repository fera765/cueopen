package dev.fluwy.app.skills.creator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecialistSkillSpecTest {
    private val full = listOf("SKILL.md", "conhecimento/guia.md", "assets/modelo-saida.md", "scripts/check.sh")

    @Test fun `estrutura completa passa`() {
        assertTrue(SpecialistSkillSpec.missing(full, needsScripts = true).isEmpty())
    }

    @Test fun `aponta cada parte que falta`() {
        assertEquals(3, SpecialistSkillSpec.missing(listOf("SKILL.md"), needsScripts = true).size)
        assertEquals(1, SpecialistSkillSpec.missing(listOf("SKILL.md", "conhecimento/a.md", "assets/x.md"), needsScripts = true).size)
        assertTrue(SpecialistSkillSpec.missing(listOf("SKILL.md", "conhecimento/a.md", "assets/x.md"), needsScripts = false).isEmpty())
    }

    @Test fun `tarefa deterministica exige scripts`() {
        assertTrue(SpecialistSkillSpec.needsScripts("devops", "configurar deploy e pipeline de CI/CD"))
        assertFalse(SpecialistSkillSpec.needsScripts("redator", "escrever um post leve sobre viagens"))
    }

    @Test fun `bloqueia permissoes e segredos`() {
        val md = "---\nname: devops\ndescription: Faz deploy.\nallowed-tools: Bash\n---\n"
        assertTrue(SpecialistSkillSpec.security(mapOf("SKILL.md" to md)).any { "permiss" in it })
        assertTrue(SpecialistSkillSpec.security(mapOf("conhecimento/a.md" to "token: ghp_abcdefghijklmnopqrstuvwxyz0123456789")).isNotEmpty())
        assertTrue(SpecialistSkillSpec.security(mapOf("SKILL.md" to "---\nname: devops\ndescription: Faz deploy.\n---\n", "assets/a.md" to "chave: <SUA_CHAVE>")).isEmpty())
    }
}
