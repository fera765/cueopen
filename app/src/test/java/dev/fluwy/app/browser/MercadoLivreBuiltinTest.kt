package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** mercadolivre_busca como builtin validada: contrato (args de exemplo → schema de saída) e atualização de instalações. */
class MercadoLivreBuiltinTest {
    private val all = Json { ignoreUnknownKeys = true }.decodeFromString<List<WebApi>>(
        listOf("src/main/assets/webapi/builtins.json", "app/src/main/assets/webapi/builtins.json").map(::File).first { it.isFile }.readText())
    private val ml = all.single { it.slug == "mercadolivre_busca" }

    @Test fun builtinIsActiveWithContract() {
        assertEquals(WebApiLifecycle.ACTIVE, WebApiLifecycle.state(ml))
        val c = ml.contract!!
        assertEquals("notebook", (c.args["query"] as JsonPrimitive).content)
        assertTrue(ml.code.contains("results.push"))
        // Campos do contrato/schema saem do código da API.
        (c.fields + ml.outputSchema.keys).forEach { assertTrue(it, Regex("\\b$it\\s*[:,]").containsMatchIn(ml.code)) }
        val sample = """{"ok":true,"url":"https://lista.mercadolivre.com.br/notebook_NoIndex_True","results":[{"title":"Notebook X","url":"https://produto.mercadolivre.com.br/MLB-1","price":2999}]}"""
        assertTrue(c.verify(sample).isEmpty())
        assertTrue(WebApiExecutor.outputProblem(ml, sample) == null)
        assertTrue(WebApiExecutor.hostProblem(ml, sample) == null)
        assertTrue(WebApiSchema.check(ml, c.args).second == null)
    }

    @Test fun newerBuiltinReplacesUploadedCopyButNotUserEdits() {
        val b = ml.copy(builtin = true)
        assertTrue(WebApiHub.supersedes(b, ml.copy(builtin = false, source = "upload", version = 1)))
        assertFalse(WebApiHub.supersedes(b, ml.copy(builtin = false, source = "ia", version = 2)))
        assertFalse(WebApiHub.supersedes(b, ml.copy(builtin = true)))
    }
}
