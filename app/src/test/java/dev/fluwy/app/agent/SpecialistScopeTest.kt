package dev.fluwy.app.agent

import dev.fluwy.app.data.GeneralAgent
import dev.fluwy.app.data.Session
import dev.fluwy.app.skills.SkillPromptBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecialistScopeTest {
    private val all = listOf("devops", "designer", "redator", "qa")
    private fun block(s: Session) = SkillPromptBlock.render(SpecialistScope.visible(s, all) { it }.map { SkillPromptBlock.Entry(it, "desc $it") })

    @Test fun `chat comum ve todas as skills`() {
        assertEquals(all, SpecialistScope.visible(Session(), all) { it })
    }

    @Test fun `especialista do exercito ve so a propria skill`() {
        val s = Session(squadParentId = "lider", specialistSkill = "devops")
        val b = block(s)
        assertTrue("<name>devops</name>" in b)
        listOf("designer", "redator", "qa").forEach { assertFalse(it in b) }
        assertTrue(SpecialistScope.canLoad(s, "devops"))
        assertFalse(SpecialistScope.canLoad(s, "designer"))
    }

    @Test fun `membro de secao ve so a skill dele`() {
        val s = Session(agentId = GeneralAgent.memberId("redator"), sectionId = "sec")
        assertEquals(listOf("redator"), SpecialistScope.visible(s, all) { it })
    }

    @Test fun `worker sem skill nao recebe bloco`() {
        val s = Session(squadParentId = "lider")
        assertEquals("", block(s))
        assertFalse(SpecialistScope.canLoad(s, "devops"))
    }

    @Test fun `limites e progresso`() {
        assertEquals(3, SpecialistScope.concurrency(3))
        assertEquals(8, SpecialistScope.concurrency(3, 50))
        assertEquals(1, SpecialistScope.concurrency(0))
        assertEquals(40, SpecialistScope.maxNewSkills(99))
        assertEquals("2/5 concluídos · 1 com falha · 2 na fila ou trabalhando", ArmyProgress.label(2, 1, 5))
        assertEquals("5/5 concluídos", ArmyProgress.label(5, 0, 5))
    }

    @Test fun `cartao ordena arquivos da skill`() {
        assertEquals(listOf("SKILL.md", "conhecimento/a.md", "assets/m.md", "scripts/s.py"),
            SpecialistScope.orderedFiles(listOf("scripts/s.py", "evals/e.json", "assets/m.md", "SKILL.md", "conhecimento/a.md")))
    }
}
