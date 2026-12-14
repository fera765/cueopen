package dev.fluwy.app.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coalescência (single-flight) de chamadas idênticas simultâneas do API Hub: quando o agente/loop dispara a MESMA
 * leitura idempotente várias vezes quase ao mesmo tempo, apenas a 1ª vai à rede; as concorrentes aguardam e reusam
 * o MESMO resultado (sucesso ou erro). Puro e testável (sem dependência de Android). Economiza round-trips redundantes.
 *
 * Só deve envolver chamadas cacheáveis/idempotentes: se a 1ª falhar, as demais recebem o mesmo erro daquela tentativa,
 * o que é aceitável para reads (a próxima rodada de tentativas cria um novo voo, pois a key sai do mapa no finally).
 */
class WebApiCoalescer {
    private val mutex = Mutex()
    // O valor é sempre String na prática; guardamos como CompletableDeferred<Any?> para permitir run<T> genérico.
    private val inFlight = HashMap<String, CompletableDeferred<Any?>>()

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> run(key: String, block: suspend () -> T): T {
        // Sob o mutex só decidimos quem é o dono do voo; o block roda FORA do lock (não serializa chamadas distintas).
        val existing: CompletableDeferred<Any?>?
        val mine: CompletableDeferred<Any?>?
        mutex.withLock {
            val d = inFlight[key]
            if (d != null) { existing = d; mine = null }
            else { val nd = CompletableDeferred<Any?>(); inFlight[key] = nd; existing = null; mine = nd }
        }
        if (existing != null) return existing.await() as T
        val owned = mine!!
        try {
            val result = block()
            owned.complete(result)
            return result
        } catch (t: Throwable) {
            owned.completeExceptionally(t)
            throw t
        } finally {
            // Sem vazamento: a key sai do mapa ao terminar (sucesso ou erro), liberando o próximo voo.
            mutex.withLock { if (inFlight[key] === owned) inFlight.remove(key) }
        }
    }
}
