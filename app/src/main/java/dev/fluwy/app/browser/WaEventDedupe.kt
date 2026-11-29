package dev.fluwy.app.browser

/** Ids de mensagens já entregues (ao vivo ou pelo catch-up), para não disparar fluxos duas vezes. */
class WaEventDedupe(private val capacity: Int = 2000) {
    private val seen = LinkedHashSet<String>()

    /** true se o id é novo (e passa a ser lembrado). Sem id: sempre novo. */
    @Synchronized
    fun firstTime(id: String?): Boolean {
        if (id.isNullOrBlank()) return true
        if (!seen.add(id)) return false
        if (seen.size > capacity) seen.iterator().let { it.next(); it.remove() }
        return true
    }
}
