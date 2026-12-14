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

    @Test fun `especialista nao ve ferramenta fora do escopo no catalogo`() {
        val s = Session(squadParentId = "lider", specialistSkill = "devops")
        val scope = SpecialistScope.toolScope(s)!!
        val catalog = listOf("shell", "file_read", "browser_click", "wallet_swap", "wallet_request_transfer",
            "device_accessibility_click", "multi_agents", "build_team", "evolve", "skill_create",
            "set_schedule", "workflow_manage", "mcp_github__create_issue", "finish", "complete_step")
        val visible = SpecialistScope.visibleTools(s, catalog, scope)
        assertEquals(listOf("shell", "file_read", "browser_click", "finish", "complete_step"), visible)
        assertFalse("wallet" in scope.groups)
        assertFalse("device" in scope.groups)
    }

    @Test fun `chat comum nao tem recorte de especialista`() {
        assertEquals(null, SpecialistScope.toolScope(Session()))
        assertEquals(null, SpecialistScope.allowedGroups(Session()))
        val catalog = listOf("wallet_swap", "multi_agents")
        assertEquals(catalog, SpecialistScope.visibleTools(Session(), catalog, null))
    }

    @Test fun `allowed-tools declarado restringe ao declarado mais nucleo e controle`() {
        val s = Session(squadParentId = "lider", specialistSkill = "redator")
        val scope = SpecialistScope.toolScope(s, skillAllowedTools = listOf("browser_click", "file_write"))!!
        assertTrue(scope.allows("browser_click"))
        assertTrue(scope.allows("file_write"))
        assertTrue(scope.allows("shell")) // núcleo
        assertTrue(scope.allows("finish")) // controle
        assertFalse(scope.allows("browser_type")) // mesmo grupo, fora do declarado
        assertFalse(scope.allows("wallet_swap"))
    }

    @Test fun `categoria da skill soma grupo conservador sem abrir carteira`() {
        val s = Session(squadParentId = "lider", specialistSkill = "cobranca")
        val scope = SpecialistScope.toolScope(s, skillCategory = "Finanças e operações")!!
        assertTrue(scope.allows("pix_qr"))
        assertFalse(scope.allows("wallet_swap"))
        assertFalse(scope.allows("wallet_request_transfer"))
    }

    @Test fun `ampliacao so com aprovacao humana e nunca grupo negado`() {
        val s = Session(squadParentId = "lider", specialistSkill = "devops")
        val scope = SpecialistScope.toolScope(s)!!
        val pedido = SpecialistScope.ExpansionRequest(group = "device", reason = "preciso do aparelho")
        // Pedido do modelo, sem aprovação humana: nada muda.
        assertFalse(SpecialistScope.grant(scope, pedido, humanApproved = false).allows("device_screenshot"))
        // Com aprovação humana registrada: o grupo entra.
        assertTrue(SpecialistScope.grant(scope, pedido, humanApproved = true).allows("device_screenshot"))
        // Grupo negado não entra nem com aprovação.
        val negado = SpecialistScope.ExpansionRequest(group = "agents", reason = "quero subagentes")
        assertFalse(SpecialistScope.grant(scope, negado, humanApproved = true).allows("multi_agents"))
        // Concessão avulsa de dinâmica (MCP) também exige aprovação.
        val mcp = SpecialistScope.ExpansionRequest(tool = "mcp_github__create_issue", reason = "abrir issue")
        assertFalse(SpecialistScope.grant(scope, mcp, humanApproved = false).allows("mcp_github__create_issue"))
        assertTrue(SpecialistScope.grant(scope, mcp, humanApproved = true).allows("mcp_github__create_issue"))
    }

    @Test fun `cartao ordena arquivos da skill`() {
        assertEquals(listOf("SKILL.md", "conhecimento/a.md", "assets/m.md", "scripts/s.py"),
            SpecialistScope.orderedFiles(listOf("scripts/s.py", "evals/e.json", "assets/m.md", "SKILL.md", "conhecimento/a.md")))
    }
}
