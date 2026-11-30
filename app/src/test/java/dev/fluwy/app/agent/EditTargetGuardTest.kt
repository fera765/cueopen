package dev.fluwy.app.agent

import dev.fluwy.app.data.EditTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditTargetGuardTest {
    private val existing = setOf("busca_a", "busca_b")
    private fun check(t: EditTarget?, tool: String, vararg a: Pair<String, String>) = EditTargetGuard.check(t, tool, a.toMap()) { it in existing }

    @Test fun noTargetAllowsAll() {
        assertEquals(EditTargetGuard.Decision.Allow, check(null, "webapi_save", "slug" to "busca_b"))
    }

    @Test fun webApiSaveReplacesRenamesOrRefuses() {
        val t = EditTarget("webapi", "busca_a")
        assertEquals(EditTargetGuard.Decision.Allow, check(t, "webapi_save", "slug" to "busca_a"))
        assertEquals(EditTargetGuard.Decision.Rename("busca_a", "busca_nova"), check(t, "webapi_save", "slug" to "busca_nova"))
        assertTrue(check(t, "webapi_save", "slug" to "busca_b") is EditTargetGuard.Decision.Refuse)
        assertTrue(check(t, "webapi_promote", "slug" to "busca_b") is EditTargetGuard.Decision.Refuse)
        assertEquals(EditTargetGuard.Decision.Allow, check(t, "webapi_test", "slug" to "x"))
        assertEquals(EditTargetGuard.Decision.Allow, check(t, "webapi_call", "api" to "busca_b"))
    }

    @Test fun skillAndWorkflowScopes() {
        val s = EditTarget("skill", "resumos")
        assertTrue(check(s, "skill_create", "description" to "outra") is EditTargetGuard.Decision.Refuse)
        assertTrue(check(s, "skill_edit", "name" to "outra") is EditTargetGuard.Decision.Refuse)
        assertEquals(EditTargetGuard.Decision.Allow, check(s, "skill_edit", "name" to "Resumos"))
        val w = EditTarget("workflow", "f1")
        assertEquals(EditTargetGuard.Decision.Allow, check(w, "workflow_manage", "action" to "update", "id" to "f1"))
        assertEquals(EditTargetGuard.Decision.Allow, check(w, "workflow_manage", "action" to "list"))
        assertTrue(check(w, "workflow_manage", "action" to "update", "id" to "f2") is EditTargetGuard.Decision.Refuse)
        assertTrue(check(w, "workflow_manage", "action" to "create") is EditTargetGuard.Decision.Refuse)
        assertTrue(check(w, "workflow_manage", "action" to "delete", "id" to "f2") is EditTargetGuard.Decision.Refuse)
        assertTrue(check(EditTarget("connector", "c1"), "connector_propose") is EditTargetGuard.Decision.Refuse)
    }
}
