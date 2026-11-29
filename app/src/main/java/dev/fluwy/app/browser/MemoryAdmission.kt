package dev.fluwy.app.browser

import android.app.ActivityManager
import android.content.Context
import dev.fluwy.app.FluwyApp
import kotlinx.coroutines.delay

/**
 * Aplica [MemoryAdmissionPolicy] e [WhatsAppPausePolicy] no app: mede a memória, guarda o último onTrimMemory e as
 * quedas do renderer, concede a vez de site pesado e decide quando estacionar/reidratar o WhatsApp Web.
 */
object MemoryAdmission {
    val lease = MemoryAdmissionPolicy.HeavyLease()
    val waPause = WhatsAppPausePolicy()
    @Volatile private var lastTrimLevel = 0
    @Volatile private var lastTrimAt = 0L
    private val deaths = ArrayDeque<Long>()

    fun onTrim(level: Int) { lastTrimLevel = level; lastTrimAt = System.currentTimeMillis() }

    /** Evento de queda do renderer (já agrupado pela frota). */
    fun onRendererDeathEvent(now: Long = System.currentTimeMillis()) {
        synchronized(deaths) { deaths.addLast(now); while (deaths.isNotEmpty() && now - deaths.first() > 10 * 60_000L) deaths.removeFirst() }
        if (waPause.onRendererDeath(now)) runCatching {
            dev.fluwy.app.diag.ErrorLog.log("browser", "Quedas repetidas do renderer: WhatsApp Web estacionado por ${waPause.secondsLeft(now)} s para liberar memória. " +
                "O webhook volta sozinho e recupera as mensagens não lidas do período.")
        }
    }

    fun sample(ctx: Context = FluwyApp.instance, now: Long = System.currentTimeMillis()): MemoryAdmissionPolicy.MemorySample {
        val mi = ActivityManager.MemoryInfo()
        runCatching { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(mi) }
        return MemoryAdmissionPolicy.MemorySample(
            availMb = mi.availMem / MB, totalMb = mi.totalMem / MB, lowMemory = mi.lowMemory,
            lastTrimLevel = lastTrimLevel, lastTrimAgoMs = if (lastTrimAt == 0L) Long.MAX_VALUE else now - lastTrimAt,
            recentDeaths = synchronized(deaths) { deaths.count { now - it <= 10 * 60_000L } },
        )
    }

    /** Memória boa para reidratar o WhatsApp: mesmos critérios de um site pesado, sem contar a vez. */
    fun memoryOk(): Boolean = MemoryAdmissionPolicy.decide(sample(), heavy = true) == MemoryAdmissionPolicy.Decision.Admit

    /**
     * Antes de navegar: site pesado espera a vez (até [waitMs]) e passa pela medição de memória.
     * Devolve null se pode abrir, ou a mensagem de erro para o agente/Web API.
     */
    suspend fun admit(host: BrowserHost, url: String, waitMs: Long = 90_000): String? {
        val owner = host.sessionId
        if (!MemoryAdmissionPolicy.isHeavy(url)) { lease.release(owner); return null }
        val t0 = System.currentTimeMillis()
        var notified = false
        while (true) {
            val now = System.currentTimeMillis()
            val holder = lease.holder?.owner
            val holderBusy = holder != null && holder != owner && isBusy(holder)
            when (val r = lease.tryAcquire(owner, now, holderBusy)) {
                is MemoryAdmissionPolicy.HeavyLease.Result.Busy -> {
                    if (!notified) { notified = true; runCatching { dev.fluwy.app.diag.ErrorLog.log("browser", "Site pesado na fila: ${owner.take(12)} espera ${r.owner.take(12)} liberar (um site pesado por vez).") } }
                    if (now - t0 > waitMs) return "ERROR: outro site pesado está aberto agora (${label(r.owner)}); para não estourar a memória, só um por vez. Tente de novo em 60 s ou use uma fonte mais leve."
                    delay(1_000); continue
                }
                is MemoryAdmissionPolicy.HeavyLease.Result.GrantedEvicting -> parkOwner(r.evicted)
                MemoryAdmissionPolicy.HeavyLease.Result.Granted -> Unit
            }
            break
        }
        val d = MemoryAdmissionPolicy.decide(sample(), heavy = true)
        if (d is MemoryAdmissionPolicy.Decision.Deny) {
            lease.release(owner)
            runCatching { dev.fluwy.app.diag.ErrorLog.log("browser", "Admissão de memória negou $url: ${d.reason}") }
            return MemoryAdmissionPolicy.denyMessage(d)
        }
        return null
    }

    fun touch(owner: String) = lease.touch(owner, System.currentTimeMillis())

    private fun label(owner: String) = when (owner) { WebApiRunner.KEY -> "uma Web API"; WebApiRunner.WA_KEY -> "WhatsApp"; else -> "outro chat" }

    private fun isBusy(owner: String): Boolean = runCatching {
        val h = FluwyApp.instance.openBrowsers()[owner] ?: return false
        h.busyCalls.get() > 0
    }.getOrDefault(false)

    /** Estaciona as abas vivas do dono que perdeu a vez (o histórico fica salvo). */
    private suspend fun parkOwner(owner: String) {
        val h = runCatching { FluwyApp.instance.openBrowsers()[owner] }.getOrNull() ?: return
        h.onMain { h.fleetStates(running = false, pinned = false).filter { it.live && !it.visible }.forEach { h.parkById(it.tabId) } }
        runCatching { dev.fluwy.app.diag.ErrorLog.log("browser", "Site pesado: aba ociosa de ${label(owner)} estacionada para dar a vez a outro.") }
    }

    private const val MB = 1024L * 1024L
}
