package dev.fluwy.app.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyPoolTest {
    @Test fun parseiaFormatos() {
        val l = ProxyPool.parseList("""
            1.2.3.4:8080
            socks5://5.6.7.8:1080
            https://h.example.com:3128
            # comentario
            lixo
            9.9.9.9:70000
        """.trimIndent())
        assertEquals(3, l.size)
        assertEquals(ProxyScheme.HTTP, l[0].scheme); assertEquals(8080, l[0].port)
        assertEquals(ProxyScheme.SOCKS, l[1].scheme)
        assertEquals(ProxyScheme.HTTPS, l[2].scheme)
    }

    @Test fun rankingVivosPrimeiroMenorLatencia() {
        val items = listOf(
            PoolProxy("a", 1, latencyMs = 200, alive = true),
            PoolProxy("b", 1, latencyMs = -1, alive = false),
            PoolProxy("c", 1, latencyMs = 50, alive = true),
        )
        val r = ProxyPool.ranked(items)
        assertEquals("c", r[0].host) // vivo, menor latencia
        assertEquals("a", r[1].host)
        assertEquals("b", r[2].host) // morto por ultimo
    }

    @Test fun selecaoEstaticaERotativa() {
        val alive = listOf(PoolProxy("a", 1, alive = true), PoolProxy("b", 1, alive = true), PoolProxy("c", 1, alive = true))
        // estatico: devolve o fixado
        assertEquals("b", ProxyPool.pick(alive, "static", 5, "http://b:1", 0)?.host)
        // rotativo a cada 2: counters 0,1 -> idx0; 2,3 -> idx1
        assertEquals("a", ProxyPool.pick(alive, "random", 2, "", 0)?.host)
        assertEquals("a", ProxyPool.pick(alive, "random", 2, "", 1)?.host)
        assertEquals("b", ProxyPool.pick(alive, "random", 2, "", 2)?.host)
        // vazio -> null
        assertNull(ProxyPool.pick(emptyList(), "random", 2, "", 0))
    }

    @Test fun naoRecomendadoResidencialMarcado() {
        val l = ProxyPool.parseList("1.1.1.1:80", residential = true)
        assertTrue(l.single().residential)
    }
}
