package dev.fluwy.app.agent.memfiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.io.path.createTempDirectory

class MemoryFilesTest {
    private fun mf() = MemoryFiles(createTempDirectory("mem").toFile())

    @Test fun comandosDaMemoryTool() {
        val m = mf()
        assertTrue(MemoryFilesTool.run(m, "create", "/memories/preferencias.md", fileText = "# Preferências\n- Respostas curtas").startsWith("Arquivo"))
        m.view("/memories").let { assertTrue(it, it.contains("/memories/preferencias.md (") && it.contains("— Preferências")) }
        assertTrue(MemoryFilesTool.run(m, "str_replace", "/memories/preferencias.md", oldStr = "curtas", newStr = "curtas e em pt-BR").startsWith("Trecho"))
        assertTrue(MemoryFilesTool.run(m, "insert", "/memories/preferencias.md", insertLine = 1, insertText = "- Usa Android").startsWith("Inserido"))
        assertEquals("   2\t- Usa Android", m.view("/memories/preferencias.md", 2, 2))
        assertTrue(MemoryFilesTool.run(m, "rename", "/memories/preferencias.md", newPath = "/memories/perfil/prefs.md").startsWith("Renomeado"))
        assertTrue(m.view("/memories/perfil/prefs.md").contains("pt-BR"))
        assertTrue(MemoryFilesTool.run(m, "delete", "/memories/perfil").startsWith("Apagado"))
        assertTrue(m.files().isEmpty())
    }

    @Test fun caminhosInvalidosESensiveisSaoRecusados() {
        val m = mf()
        assertTrue(m.create("/memories/../x.md", "a").startsWith("ERRO"))
        assertTrue(m.create("/etc/x.md", "a").startsWith("ERRO"))
        assertTrue(m.create("/memories/x.sh", "a").startsWith("ERRO"))
        assertTrue(m.create("/memories/x.md", "minha senha: hunter22").startsWith("RECUSADO"))
        assertTrue(m.create("/memories/x.md", "cartão 4111 1111 1111 1111").startsWith("RECUSADO"))
        assertTrue(m.create("/memories/x.md", "x".repeat(MemoryFiles.MAX_FILE + 1)).startsWith("ERRO"))
        assertNull(SensitiveText.blockReason("O token de acesso expirou ontem; refazer login"))
        assertEquals("ligar para [telefone] ou [e-mail]", SensitiveText.scrub("ligar para +55 11 91234-5678 ou ana@x.com"))
    }

    @Test fun curadoriaDedupeExpiraECorta() {
        val m = mf()
        m.create("/memories/a.md", "# A\n- Usuário prefere respostas curtas em português\n- outra coisa útil aqui\n- Usuário prefere respostas curtas em português")
        m.create("/memories/tmp.md", "# Temp\nexpira: 2020-01-01\n- algo")
        val r = MemoryFilesCurator.curate(m, today = LocalDate.of(2026, 1, 1))
        assertEquals(1, r.expired); assertEquals(1, r.deduped)
        assertFalse(m.view("/memories").contains("tmp.md"))
        assertEquals(1, Regex("prefere").findAll(m.resolve("/memories/a.md")!!.readText()).count())
        val big = "# Big\n" + (1..2000).joinToString("\n") { "- item $it" }
        m.resolve("/memories/big.md")!!.writeText(big)
        MemoryFilesCurator.curate(m, today = LocalDate.of(2026, 1, 1))
        val t = m.resolve("/memories/big.md")!!.readText()
        assertTrue(t.length <= MemoryFiles.MAX_FILE && t.startsWith("# Big") && t.endsWith("item 2000"))
    }
}
