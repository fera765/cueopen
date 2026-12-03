package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/** Eventos de rede recebidos pelo WebMessageListener, persistidos por aba (browser + aba) até 400 por aba. Puro (JVM). */
object NetCaptureStore {
    private const val MAX = 400
    private val byTab = ConcurrentHashMap<String, ArrayDeque<JsonObject>>()
    private fun k(browser: String, tab: String) = "$browser|$tab"

    fun add(browser: String, tab: String, ev: JsonObject) {
        val q = byTab.getOrPut(k(browser, tab)) { ArrayDeque() }
        synchronized(q) { q.addLast(ev); while (q.size > MAX) q.removeFirst() }
    }
    fun events(browser: String, tab: String): List<JsonObject> = byTab[k(browser, tab)]?.let { synchronized(it) { it.toList() } }.orEmpty()
    fun exchanges(browser: String, tab: String): List<NetCapture.Exchange> = NetCapture.correlate(events(browser, tab))
    fun clear(browser: String) { byTab.keys.removeIf { it.startsWith("$browser|") } }
}
