package dev.fluwy.app.browser

import java.util.concurrent.ConcurrentHashMap

/**
 * Pool pequeno de WebViews físicas para as Web APIs + abas virtuais ilimitadas.
 * Cada API é uma "aba virtual" (URL + sessionStorage por origem; cookies e localStorage já são do perfil persistente):
 * quando uma WebView física troca de origem, o estado da origem anterior é guardado e restaurado ao voltar.
 * O tamanho do pool vem da memória do aparelho (memoryClass), não de um limite de abas.
 */
object WebApiPool {
    data class Slot(val key: String, val origin: String = "", val lastUsed: Long = 0, val busy: Boolean = false, val pinned: Boolean = false)

    /** WebViews físicas: 1 em aparelhos com pouca memória por app, até 3 nos grandes. */
    fun sizeFor(memoryClassMb: Int): Int = when { memoryClassMb <= 192 -> 1; memoryClassMb <= 384 -> 2; else -> 3 }

    fun keyAt(i: Int) = if (i == 0) WebApiRunner.KEY else "__webapi_${i}__"
    private val POOL_KEY = Regex("^__webapi_\\d+__$")
    fun isPoolKey(k: String) = k == WebApiRunner.KEY || POOL_KEY.matches(k)

    fun origin(url: String): String = runCatching { java.net.URI(url.trim()).let { "${it.scheme}://${it.host}" + if (it.port > 0) ":${it.port}" else "" } }.getOrDefault("").lowercase()

    /**
     * Escolhe a WebView: livre com a mesma origem > livre menos usada > ocupada com a mesma origem > menos usada.
     * Aba travada (verificação humana aberta na tela) nunca é escolhida, salvo pedido explícito por [forced]
     * (o Concluir refaz a chamada nela) ou quando todas estão travadas.
     */
    fun choose(slots: List<Slot>, origin: String, forced: String? = null): Int {
        if (forced != null) slots.indexOfFirst { it.key == forced }.takeIf { it >= 0 }?.let { return it }
        val free = slots.indices.filter { !slots[it].pinned }
        val idx = free.ifEmpty { slots.indices.toList() }
        return idx.firstOrNull { !slots[it].busy && slots[it].origin == origin && origin.isNotEmpty() }
            ?: idx.filter { !slots[it].busy }.minByOrNull { slots[it].lastUsed }
            ?: idx.firstOrNull { slots[it].origin == origin && origin.isNotEmpty() }
            ?: idx.minByOrNull { slots[it].lastUsed } ?: 0
    }

    /** Mesmo site (domínio registrável: duck.ai, mercadolivre.com.br): subdomínio/redirecionamento interno conta como chegou. */
    fun site(url: String): String {
        val h = runCatching { java.net.URI(url.trim()).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return ""
        val p = h.split('.')
        val n = if (p.size >= 3 && p.last().length == 2 && p[p.size - 2].length <= 3) 3 else 2
        return p.takeLast(n).joinToString(".")
    }
    fun sameOrigin(current: String, target: String): Boolean = site(target).isEmpty() || site(current) == site(target)

    // ---- abas virtuais: sessionStorage por origem (limite de BYTES, não de abas) ----
    private const val MAX_BYTES = 2_000_000
    private val tabs = ConcurrentHashMap<String, Pair<Long, String>>()
    fun virtualTabs(): Int = tabs.size

    fun saveState(origin: String, sessionStorageJson: String) {
        if (origin.isEmpty() || !sessionStorageJson.startsWith("{") || sessionStorageJson == "{}") return
        tabs[origin] = System.nanoTime() to sessionStorageJson
        var total = tabs.values.sumOf { it.second.length }
        while (total > MAX_BYTES && tabs.size > 1) {
            val old = tabs.minByOrNull { it.value.first }?.key ?: break
            total -= tabs.remove(old)?.second?.length ?: 0
        }
    }
    fun stateFor(origin: String): String? = tabs[origin]?.second

    const val SNAPSHOT_JS = "(function(){try{var o={};for(var i=0;i<sessionStorage.length;i++){var k=sessionStorage.key(i);o[k]=sessionStorage.getItem(k)}return JSON.stringify(o)}catch(e){return '{}'}})()"
    fun restoreJs(json: String) = "(function(s){try{if(sessionStorage.length)return 0;for(var k in s)sessionStorage.setItem(k,s[k]);return 1}catch(e){return 0}})($json)"
}
