package dev.fluwy.app.agent

import dev.fluwy.app.agent.cards.CardSourceLoader
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** diag14: show_cards "JSON inválido" e .fluwy/out gravado cortado (JSON quebrado no char 4000). */
class Diag14FixesTest {
    @Test fun ponteiroDeSaidaCortadaEReconhecido() {
        val cut = "{\"a\":\"" + "x".repeat(3994) + "\n…[258 caracteres omitidos — saída completa em /root/workspace/.fluwy/out/o9e709091_8258.txt (no shell use esse caminho absoluto)]…\n" + "y".repeat(4000)
        assertEquals(".fluwy/out/o9e709091_8258.txt", ContextManager.archivedPointer(cut))
        assertNull(ContextManager.archivedPointer("{\"ok\":true}"))
    }

    @Test fun fonteToleraCercasPrefixoEVirgulaFinal() {
        val r = CardSourceLoader.parseText("```json\n{\"results\":[{\"title\":\"A\"},{\"title\":\"B\"},]}\n```").getOrThrow()
        assertEquals(2, r.size)
        val w = CardSourceLoader.parseText("<untrusted_data source=\"webapi\">\n[{\"title\":\"A\"}]\n</untrusted_data>\n[exit 0]").getOrThrow()
        assertEquals(1, w.size)
    }

    @Test fun errosDaFonteExplicamACausa() {
        val path = CardSourceLoader.parseText("{\"data\":{\"items\":[{\"title\":\"A\"}]}}", "data.results").exceptionOrNull()!!.message!!
        assertTrue(path, path.contains("items_path 'data.results' não existe") && path.contains("data"))
        val cut = CardSourceLoader.parseText("{\"results\":[{\"title\":\"A\n…[9 caracteres omitidos — saída completa em x]").exceptionOrNull()!!.message!!
        assertTrue(cut, cut.startsWith("JSON inválido na fonte (") && cut.contains("CORTADA"))
    }

    @Test fun itemsComoStringOuObjeto() {
        assertEquals(1, ResultCardsParser.parse("product", "", JsonPrimitive("```json\n[{\"title\":\"A\",}]\n```")).getOrThrow().items.size)
        assertEquals(1, ResultCardsParser.parse("product", "", JsonPrimitive("{\"title\":\"A\"}")).getOrThrow().items.size)
    }
}
