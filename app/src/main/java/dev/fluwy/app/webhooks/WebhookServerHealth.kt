package dev.fluwy.app.webhooks

import android.content.Context
import dev.fluwy.app.browser.WaLocalServer

/**
 * Servidor webhook global único (WaLocalServer, 127.0.0.1:8787…): todas as rotas (/hook/<slug>/<token>,
 * /whatsapp/<token>, /webapi/<token>). Sobe ao abrir o app e é verificado a cada 30 s: se o socket fechou ou não
 * aceita conexão, é reiniciado.
 */
object WebhookServerHealth {
    private fun accepts(port: Int) = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 1_500); true } }.getOrDefault(false)

    fun ensure(ctx: Context) {
        if (WaLocalServer.running() && accepts(WaLocalServer.port)) return
        WebhookAudit.log("servidor local fora do ar; reiniciando")
        WaLocalServer.stop(); WaLocalServer.start(ctx)
        WebhookAudit.log(if (WaLocalServer.running()) "servidor local no ar em 127.0.0.1:${WaLocalServer.port}" else "servidor local não subiu (portas 8787–8797 ocupadas?)")
    }
}
