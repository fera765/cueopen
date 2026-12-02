package dev.fluwy.app.agent

import dev.fluwy.app.data.LlmMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** diag7: resumo de compactação válido rejeitado, falso erro de shell por dado na saída e guard do modo exército. */
class Diag7FixesTest {
    private val body = (1..8).joinToString("\n\n") { "## $it. Seção\n" + "conteúdo real da seção $it com detalhes suficientes ".repeat(3) }

    @Test fun pedidoDeVariasLinhasCitadoContaComoPresente() {
        val original = "Tarefa do time:\nreescreva src/components/Nav.jsx com header fixo\ne CTA para o checkout"
        val fixed = CompactionSummary.withOriginal(body, listOf(LlmMessage("user", original)), "")
        assertTrue(CompactionSummary.isValid(fixed, original))
    }

    @Test fun originalAnteriorPrevaleceNaCompactacaoSeguinte() {
        val prevOriginal = "monte a landing page da air fryer com CTA único e prova social real do anúncio"
        val prior = "${CompactionSummary.ORIGINAL_MARK}\n> $prevOriginal\n\n$body"
        val msgs = listOf(LlmMessage("user", "agora ajuste só o rodapé e confira no browser"))
        val fixed = CompactionSummary.withOriginal(body, msgs, prior)
        assertTrue(CompactionSummary.isValid(fixed, CompactionSummary.priorOriginal(prior)))
    }

    @Test fun shellComExit0NaoViraErroPorPalavraNoDado() {
        val out = "13:| Rivio | Ricardo | não encontrado em fonte pública | https://x |\n[exit 0]"
        assertFalse(ToolFailureClassifier.markerError("shell", out))
        assertFalse(ToolFailureClassifier.isError("shell", out, "grep -n Rivio contato.md | cut -c1-400"))
        assertTrue(ToolFailureClassifier.markerError("market_quote", "MARKET_ERROR: símbolo inválido"))
    }

    @Test fun modoExercitoNaoBloqueiaLeituraComDevNull() {
        val proj = "/root/workspace/app"
        assertFalse(squadShellWritesProject("ls -la $proj 2>/dev/null; cat $proj/.fluwy/x.log 2>&1 | tail", proj))
        assertFalse(squadShellWritesProject("cd $proj && npx vite --port 5173 >/dev/null 2>&1", proj))
        assertTrue(squadShellWritesProject("cd $proj && echo x > src/a.js", proj))
        assertTrue(squadShellWritesProject("rm -rf $proj/src 2>/dev/null", proj))
    }
}
