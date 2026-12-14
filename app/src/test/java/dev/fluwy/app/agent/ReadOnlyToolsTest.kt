package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadOnlyToolsTest {
    @Test fun classificacaoReadOnlyExplicita() {
        // Read-only e independentes: paralelizáveis quando não há gate.
        assertTrue(ReadOnlyTools.parallelizable("web_fetch", hasActionGate = false))
        assertTrue(ReadOnlyTools.parallelizable("file_read", hasActionGate = false))
        assertTrue(ReadOnlyTools.parallelizable("memory_search", hasActionGate = false))
        // Efeito colateral / dependência de estado: nunca paralelizam.
        assertFalse(ReadOnlyTools.parallelizable("send_file", hasActionGate = false))
        assertFalse(ReadOnlyTools.parallelizable("browser_click", hasActionGate = false))
        assertFalse(ReadOnlyTools.parallelizable("workflow_manage", hasActionGate = false))
        // Superset de ExecutionLedger.IDEMPOTENT.
        assertTrue(ExecutionLedger.IDEMPOTENT.all { it in ReadOnlyTools.SET })
    }

    @Test fun naoParalelizaComActionGate() {
        assertFalse(ReadOnlyTools.parallelizable("web_fetch", hasActionGate = true))
    }

    @Test fun ordemPreservadaComPrefetch() {
        // Simula o dispatch: prefetch de read-only resolvido fora de ordem, execução sequencial na ordem original.
        data class Call(val id: String, val name: String)
        val calls = listOf(
            Call("c1", "web_fetch"), Call("c2", "send_file"), Call("c3", "web_search"), Call("c4", "file_read"),
        )
        // Mapa id→resultado preenchido em ordem arbitrária (como o awaitAll concorrente devolveria).
        val prefetch = mapOf("c4" to "R4", "c1" to "R1", "c3" to "R3")
        val saida = calls.map { prefetch[it.id] ?: "seq:${it.name}" }
        assertEquals(listOf("R1", "seq:send_file", "R3", "R4"), saida)
    }
}
