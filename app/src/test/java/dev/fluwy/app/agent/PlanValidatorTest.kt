package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.PlanPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanValidatorTest {

    private fun plan(vararg phases: PlanPhase) = ChatItem.Plan(goal = "objetivo", phases = phases.toList())

    @Test fun detectaDependenciaInvalida() {
        val p = plan(
            PlanPhase("Levantar requisitos"),
            PlanPhase("Implementar", dependsOn = listOf(5)),
        )
        val errs = PlanValidator.validate(p)
        assertTrue("deveria apontar dependência inexistente: $errs", errs.any { it.contains("inexistente") })
    }

    @Test fun detectaCiclo() {
        val p = plan(
            PlanPhase("A", dependsOn = listOf(1)),
            PlanPhase("B", dependsOn = listOf(0)),
        )
        val errs = PlanValidator.validate(p)
        assertTrue("deveria apontar ciclo: $errs", errs.any { it.contains("ciclo") })
    }

    @Test fun detectaEtapaConcluidaSemEvidencia() {
        val p = plan(
            PlanPhase("Feita sem comprovação", done = true),
            PlanPhase("Pendente"),
        )
        assertEquals(listOf(0), PlanValidator.completedWithoutEvidence(p))
    }

    @Test fun planoValidoPassa() {
        val p = plan(
            PlanPhase("Preparar", criterion = "ambiente pronto"),
            PlanPhase("Executar", criterion = "testes verdes", dependsOn = listOf(0)),
        )
        assertEquals(emptyList<String>(), PlanValidator.validate(p))
    }
}
