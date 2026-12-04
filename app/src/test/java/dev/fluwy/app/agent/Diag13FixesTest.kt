package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** diag13: saída arquivada em cadeia, rg/grep do busybox, .fluwy de projeto, cabeçalhos do resumo e teto de falhas do LLM. */
class Diag13FixesTest {
    @Test fun saidaJaCortadaNaoEArquivadaDeNovo() {
        val cut = "x".repeat(4000) + "\n…[6216 caracteres omitidos — saída completa em /root/workspace/.fluwy/out/o4bdc_14216.txt (no shell use esse caminho absoluto)]…\n" + "y".repeat(4000)
        assertTrue(ContextManager.isAlreadyArchived(cut, 8_000))
        assertFalse(ContextManager.isAlreadyArchived("z".repeat(20_000), 8_000))
    }

    @Test fun rgEGrepComExcludeInstalamFerramentas() {
        val rg = ShellCommandPolicy.withSearchTools("cd /root/workspace/app && rg -n \"final-cta\" src")
        assertTrue(rg.contains("apk add --no-cache ripgrep grep") && rg.endsWith("rg -n \"final-cta\" src"))
        assertTrue(ShellCommandPolicy.withSearchTools("grep -R -n x src --exclude=A.jsx").contains("grep -q GNU"))
        assertEquals("grep -n x a.txt", ShellCommandPolicy.withSearchTools("grep -n x a.txt"))
        assertEquals("echo org", ShellCommandPolicy.withSearchTools("echo org"))
    }

    @Test fun fluwyDoProjetoEAchadoNaPastaDoProjeto() {
        val root = Files.createTempDirectory("ws").toFile()
        File(root, "app/.fluwy").mkdirs(); File(root, "app/.fluwy/TIME.md").writeText("t")
        val asked = File(root, ".fluwy/TIME.md")
        assertEquals(File(root, "app/.fluwy/TIME.md"), projectRelativeFile(root, ".fluwy/TIME.md", asked))
        val out = File(root, ".fluwy/out/o1_2.txt")
        assertEquals(out, projectRelativeFile(root, ".fluwy/out/o1_2.txt", out))
        root.deleteRecursively()
    }

    @Test fun resumoComCabecalhosVariantesEValido() {
        val body = (1..8).joinToString("\n\n") { n -> (if (n % 2 == 0) "### $n) Seção" else "## **$n. Seção**") + "\n" + "conteúdo real da seção $n com detalhes ".repeat(3) }
        assertTrue(CompactionSummary.isValid(body, null))
        val lista = (1..8).joinToString("\n") { "$it. item de lista comum sem cabeçalho nenhum aqui, texto suficiente" }
        assertFalse(CompactionSummary.isValid(lista, null))
    }

    @Test fun cincoFalhasSeguidasParamEUmSucessoZera() {
        val s = "sess-" + System.nanoTime()
        repeat(4) { assertFalse(LlmFailureBudget.onFailure(s)) }
        assertTrue(LlmFailureBudget.onFailure(s))
        assertEquals(5, LlmFailureBudget.count(s))
        LlmFailureBudget.onSuccess(s)
        assertEquals(0, LlmFailureBudget.count(s))
        repeat(3) { LlmFailureBudget.onFailure(s) }
        LlmFailureBudget.reset(s)
        assertFalse(LlmFailureBudget.onFailure(s))
        assertEquals("Parado: o modelo gpt-6-luna falhou 5 vezes — limite de uso", LlmFailureBudget.stopTitle("gpt-6-luna", 5, "limite de uso"))
    }
}
