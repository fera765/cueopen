package dev.fluwy.app.agent.checkpoint

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.StepStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CheckpointRevertTest {
    private fun ws() = Files.createTempDirectory("cp").toFile()

    @Test fun restauraAlteradosApagadosERemoveCriados() {
        val root = ws()
        File(root, "src").mkdirs()
        File(root, "src/a.txt").writeText("antes")
        File(root, "NOTES.md").writeText("notas 1")
        File(root, "gone.txt").writeText("vai sumir")
        File(root, "node_modules/x").mkdirs(); File(root, "node_modules/x/i.js").writeText("pesado")
        val cp = WorkspaceCheckpoints(root)
        cp.snapshot("u1")
        File(root, "src/a.txt").writeText("depois, maior")
        File(root, "NOTES.md").writeText("notas 2")
        File(root, "gone.txt").delete()
        File(root, "novo/dir").mkdirs(); File(root, "novo/dir/b.txt").writeText("criado")
        File(root, "node_modules/x/i.js").writeText("mudou mas é ignorado")
        val plan = cp.plan("u1")!!
        assertEquals(setOf("src/a.txt", "NOTES.md", "gone.txt"), plan.restored.toSet())
        assertEquals(listOf("novo/dir/b.txt"), plan.deleted)
        cp.restore("u1")
        assertEquals("antes", File(root, "src/a.txt").readText())
        assertEquals("notas 1", File(root, "NOTES.md").readText())
        assertEquals("vai sumir", File(root, "gone.txt").readText())
        assertFalse(File(root, "novo").exists())
        assertEquals("mudou mas é ignorado", File(root, "node_modules/x/i.js").readText())
        root.deleteRecursively()
    }

    @Test fun arquivoAcimaDoLimiteFicaSemCopia() {
        val root = ws()
        File(root, "big.bin").writeBytes(ByteArray(2_000))
        val cp = WorkspaceCheckpoints(root, maxFileBytes = 1_000)
        assertNull(cp.snapshot("u1").entries.single().blob)
        File(root, "big.bin").writeBytes(ByteArray(3_000))
        assertEquals(listOf("big.bin"), cp.restore("u1")!!.notRestored)
        assertEquals(3_000L, File(root, "big.bin").length())
        root.deleteRecursively()
    }

    @Test fun blobsSaoCompartilhadosEDropLimpa() {
        val root = ws()
        File(root, "a.txt").writeText("igual")
        val cp = WorkspaceCheckpoints(root)
        cp.snapshot("u1"); cp.snapshot("u2")
        assertEquals(1, File(root, ".fluwy/checkpoints/blobs").list()!!.size)
        cp.drop(listOf("u1", "u2"))
        assertEquals(0, File(root, ".fluwy/checkpoints/blobs").list()!!.size)
        root.deleteRecursively()
    }

    private val u1 = ChatItem.User(id = "u1", text = "primeira")
    private val u2 = ChatItem.User(id = "u2", text = "segunda")
    private val session = Session(id = "s", items = listOf(u1, ChatItem.Assistant(text = "r1"), u2,
        ChatItem.Step(tool = "browser_click", title = "Clicar em Enviar mensagem", args = "{}", status = StepStatus.OK),
        ChatItem.Step(tool = "file_write", title = "Enviar arquivo", args = "{}", status = StepStatus.OK),
        ChatItem.Approval(tool = "uic_pay", callKey = "k", category = "purchase", summary = "Pagar R$ 10", state = "used"),
        ChatItem.Assistant(text = "r2")),
        llm = listOf(LlmMessage("user", "primeira"), LlmMessage("assistant", "r1"), LlmMessage("user", "segunda"), LlmMessage("assistant", "r2")),
        summary = "", compactions = 0)

    @Test fun truncaHistoricoDaUiEDoLlm() {
        val cp = ConversationCheckpoint("u2", 0, itemCount = 2, llmCount = 2, summary = "", compactions = 0)
        val t = ConversationRevert.truncate(session, cp)!!
        assertEquals(listOf("u1"), t.items.filterIsInstance<ChatItem.User>().map { it.id })
        assertEquals(2, t.items.size)
        assertEquals(listOf("primeira", "r1"), t.llm.map { it.content })
    }

    @Test fun compactacaoDepoisDoPontoVoltaOResumoAntigo() {
        val compacted = session.copy(llm = listOf(LlmMessage("user", "x")), summary = "resumo novo", compactions = 1)
        val cp = ConversationCheckpoint("u2", 0, itemCount = 2, llmCount = 2, summary = "resumo antigo", compactions = 0)
        val t = ConversationRevert.truncate(compacted, cp)!!
        assertTrue(t.llm.isEmpty())
        assertEquals("resumo antigo", t.summary)
        assertNull(ConversationRevert.truncate(session, cp.copy(userItemId = "nao-existe")))
    }

    @Test fun listaAcoesExternasQueNaoVoltam() {
        val ext = ConversationRevert.externalActions(ConversationRevert.itemsAfter(session, "u2"))
        assertTrue(ext.any { it.contains("Pagar R$ 10") })
        assertTrue(ext.any { it.startsWith("Enviar") && it.contains("Clicar em Enviar") })
        assertFalse(ext.any { it.contains("Enviar arquivo") })
    }
}
