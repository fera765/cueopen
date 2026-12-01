package dev.fluwy.app.agent.cards

import dev.fluwy.app.data.CardEntry
import dev.fluwy.app.data.ChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.path.createTempDirectory

class CardsFromSourceTest {
    private fun ws() = createTempDirectory("cards").toFile()

    @Test fun gera300CardsDeJsonComMapeamento() {
        val dir = ws()
        val rows = (1..300).joinToString(",") { """{"name":"Produto $it","price":${it * 1.5},"link":"https://loja.x/p/$it","store":"Loja ${it % 3}"}""" }
        java.io.File(dir, ".fluwy/out").mkdirs()
        java.io.File(dir, ".fluwy/out/res.json").writeText("""{"data":{"results":[$rows]}}""")
        val args = Json.parseToJsonElement("""{"source":".fluwy/out/res.json","items_path":"data.results",
            "mapping":{"title":"{{ ${'$'}json.name }}","price":"R$ {{ ${'$'}json.price.toFixed(2) }}","url":"{{ ${'$'}json.link }}","source":"${'$'}json.store"},
            "items":[{"title":"Produto 1","price":"R$ 1.50"}]}""") as JsonObject
        val b = CardsFromSource.build("product", "Ofertas", args, dir).getOrThrow()
        assertEquals(300, b.cards.items.size)
        assertEquals("Produto 2", b.cards.items[1].title)
        assertEquals("R$ 3.00", b.cards.items[1].price)
        assertEquals("https://loja.x/p/2", b.cards.items[1].url)
        assertEquals("Loja 2", b.cards.items[1].source)
        assertTrue(b.report.startsWith("300 card"))
    }

    @Test fun csvSemMapeamentoCopiaCamposDeMesmoNome() {
        val dir = ws()
        java.io.File(dir, "lista.csv").writeText("title;price;url\n\"A; b\";10;https://a.com\nB;20;ftp://x\n;30;\n")
        val b = CardsFromSource.build("search", "", Json.parseToJsonElement("""{"source":"lista.csv"}""") as JsonObject, dir).getOrThrow()
        assertEquals(listOf("A; b", "B"), b.cards.items.map { it.title })
        assertEquals("", b.cards.items[1].url) // só http(s)
        assertTrue(b.report.contains("1 linha(s) ignorada"))
    }

    @Test fun errosCurtos() {
        val dir = ws()
        val fora = CardsFromSource.build("product", "", Json.parseToJsonElement("""{"source":"../../etc/passwd","mapping":{"title":"{{ ${'$'}json.a }}"}}""") as JsonObject, dir)
        assertTrue(fora.exceptionOrNull()!!.message!!.contains("fora do workspace"))
        val ruim = CardsFromSource.build("product", "", Json.parseToJsonElement("""{"source":"x.json","mapping":{"titulo":"a","title":"{{ ${'$'}json.a.foo( }}"}}""") as JsonObject, dir)
        val msg = ruim.exceptionOrNull()!!.message!!
        assertTrue(msg, msg.contains("campo desconhecido 'titulo'") && msg.contains("title:"))
        assertTrue(CardMapping.problems(mapOf("price" to "1"), null).contains("falta mapear 'title'"))
    }

    @Test fun jsonlEObjetoComListaImplicita() {
        assertEquals(2, CardSourceLoader.parseText("{\"title\":\"a\"}\n{\"title\":\"b\"}").getOrThrow().size)
        assertEquals(1, CardSourceLoader.parseText("""{"meta":1,"items":[{"title":"a"}]}""").getOrThrow().size)
    }

    @Test fun exibicaoAdaptativaBuscaEFiltro() {
        val items = (1..50).map { CardEntry("Tênis número $it", source = if (it % 2 == 0) "Loja A" else "Loja B") }
        val inl = CardsView.inline(items)
        assertEquals(CardsView.INLINE_MAX, inl.shown.size); assertEquals(42, inl.hidden)
        assertEquals(0, CardsView.inline(items.take(3)).hidden)
        assertEquals(listOf("Loja B", "Loja A"), CardsView.sources(items))
        val r = CardsView.filter(items, "tenis 1", "Loja A")
        assertTrue(r.all { it.value.source == "Loja A" && it.value.title.contains("1") })
        assertEquals(9, r.first().index) // índice original preservado (item 10)
        assertTrue(CardsView.selectable(ChatItem.Cards(kind = "product", items = items)))
    }

    @Test fun selecaoGeraMensagemEChip() {
        val c = ChatItem.Cards(kind = "product", title = "Tênis", items = listOf(CardEntry("Nike Air", price = "R$ 300")))
        val m = CardSelection.message(c, 0, c.items[0])
        assertEquals("Nike Air", CardSelection.chosenTitle(m))
        assertNull(CardSelection.chosenTitle("oi"))
    }
}
