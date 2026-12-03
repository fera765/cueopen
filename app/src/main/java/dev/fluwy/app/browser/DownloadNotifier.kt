package dev.fluwy.app.browser

import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.fluwy.app.FluwyApp

/** Notificação de progresso de um download do browser (atualiza no máximo a cada 700 ms). */
internal class DownloadNotifier(private val name: String) {
    private val id = ("dl" + name + System.nanoTime()).hashCode()
    private var last = 0L

    private fun builder() = NotificationCompat.Builder(FluwyApp.instance, FluwyApp.CH_TASKS)
        .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(name).setOnlyAlertOnce(true)

    @android.annotation.SuppressLint("MissingPermission")
    fun progress(done: Long, total: Long) {
        val now = System.currentTimeMillis()
        if (now - last < 700) return
        last = now
        runCatching {
            val pct = if (total > 0) ((done * 100) / total).toInt() else 0
            NotificationManagerCompat.from(FluwyApp.instance).notify(id, builder().setOngoing(true)
                .setContentText("Baixando… ${done / 1024} KB").setProgress(100, pct, total <= 0).build())
        }
    }

    fun finish(ok: Boolean, sessionId: String) {
        runCatching { NotificationManagerCompat.from(FluwyApp.instance).cancel(id) }
        runCatching {
            val nc = dev.fluwy.app.notify.NotificationCenter
            val P = dev.fluwy.app.notify.NotificationCenter.Priority; val C = dev.fluwy.app.notify.NotificationCenter.Category
            nc.post(if (ok) "Download concluído" else "Download falhou", name,
                if (ok) P.NORMAL else P.HIGH, if (ok) C.DONE else C.FAILURE, sessionId,
                dedupeKey = "download|$sessionId|$name|$ok")
        }
    }
}
