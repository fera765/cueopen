package dev.fluwy.app.agent.feedback

import dev.fluwy.app.agent.memfiles.MemoryFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class FeedbackStoreTest {
    @Test fun votoPersistidoViraLicaoSemDadosSensiveis() {
        val dir = createTempDirectory("fb").toFile()
        val mem = MemoryFiles(File(dir, "memories"))
        val s = FeedbackStore(File(dir, "feedback.json"), mem)
        s.rate("m1", "s1", -1, "faltou o link; meu email é ana@x.com e senha: abc123", "Pesquise notícias de IA de hoje")
        assertEquals(-1, s.of("m1")!!.rating)
        assertEquals("pesquisa", s.of("m1")!!.taskType)
        // persistido
        assertEquals(-1, FeedbackStore(File(dir, "feedback.json"), mem).of("m1")!!.rating)
        val file = mem.resolve("/memories/feedback/pesquisa.md")!!.readText()
        assertTrue(file, file.contains("faltou: faltou o link"))
        assertFalse(file.contains("ana@x.com")); assertFalse(file.contains("abc123"))
        val block = s.lessonsFor("procure notícias de futebol")
        assertTrue(block.startsWith("👍 0 · 👎 1"))
        assertEquals("", s.lessonsFor("escreva um e-mail"))
        // mesmo voto de novo desfaz; 👍 troca
        assertNull(s.rate("m1", "s1", -1, "", "x"))
        assertEquals(1, s.rate("m1", "s1", 1, "", "Pesquise notícias de IA de hoje")!!.rating)
    }

    @Test fun tipoDeTarefaECompacto() {
        assertEquals("compras", FeedbackLessons.taskType("quero comprar um tênis barato na loja"))
        assertEquals("geral", FeedbackLessons.taskType("oi tudo bem"))
        val txt = "# x\n" + (1..20).joinToString("\n") { "- 👎 2026-01-0$it: não atendeu — \"pedido $it\"; faltou: detalhe longo ".repeat(1) }
        assertTrue(FeedbackLessons.compact(txt, 300).length <= 300)
    }
}
