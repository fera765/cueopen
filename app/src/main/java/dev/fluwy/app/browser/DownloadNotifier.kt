package dev.fluwy.app.browser

import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.notify.NotificationCenter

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
        if (!dev.fluwy.app.notify.NotifyPrefs.allowSystem(dev.fluwy.app.notify.NotifyRules.Kind.DOWNLOAD)) return
        runCatching {
            val pct = if (total > 0) ((done * 100) / total).toInt() else 0
            NotificationManagerCompat.from(FluwyApp.instance).notify(id, builder().setOngoing(true)
                .setContentText("Baixando… ${done / 1024} KB").setProgress(100, pct, total <= 0).build())
        }
    }

    fun finish(ok: Boolean, sessionId: String) {
        runCatching { NotificationManagerCompat.from(FluwyApp.instance).cancel(id) }
        runCatching {
            NotificationCenter.post(if (ok) "Download concluído" else "Download falhou", name,
                if (ok) NotificationCenter.Priority.NORMAL else NotificationCenter.Priority.HIGH, if (ok) NotificationCenter.Category.DONE else NotificationCenter.Category.FAILURE, sessionId,
                dedupeKey = "download|$sessionId|$name|$ok")
        }
    }
}
