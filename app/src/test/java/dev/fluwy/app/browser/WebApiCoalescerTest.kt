package dev.fluwy.app.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Test

/** Testes puros (JVM) do single-flight do API Hub: mesma key coalesce, keys distintas não, e key liberada após concluir. */
class WebApiCoalescerTest {

    @Test
    fun chamadasSimultaneasComMesmaKeyExecutamUmaVez() = runBlocking {
        val coalescer = WebApiCoalescer()
        val execCount = AtomicInteger(0)
        // started: a dona do voo avisa que começou; gate: segura o block até as concorrentes já estarem aguardando.
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val n = 20
        val jobs = (0 until n).map {
            async {
                coalescer.run("mesma") {
                    execCount.incrementAndGet()
                    started.complete(Unit)
                    gate.await() // suspende: força as concorrentes a alcançarem o mesmo Deferred em voo
                    "valor"
                }
            }
        }
        started.await() // só a 1ª assume o voo; as demais já aguardam o mesmo Deferred
        gate.complete(Unit)
        val results = jobs.awaitAll()
        assertEquals(1, execCount.get())
        assertEquals(List(n) { "valor" }, results)
    }

    @Test
    fun keysDiferentesExecutamSeparado() = runBlocking {
        val coalescer = WebApiCoalescer()
        val execCount = AtomicInteger(0)
        val a = async { coalescer.run("a") { execCount.incrementAndGet(); "A" } }
        val b = async { coalescer.run("b") { execCount.incrementAndGet(); "B" } }
        assertEquals("A", a.await())
        assertEquals("B", b.await())
        assertEquals(2, execCount.get())
    }

    @Test
    fun aposConcluirKeyLiberaParaNovaExecucao() = runBlocking {
        val coalescer = WebApiCoalescer()
        val execCount = AtomicInteger(0)
        val first = coalescer.run("k") { execCount.incrementAndGet(); "1" }
        val second = coalescer.run("k") { execCount.incrementAndGet(); "2" }
        assertEquals("1", first)
        assertEquals("2", second)
        assertEquals(2, execCount.get())
    }
}
