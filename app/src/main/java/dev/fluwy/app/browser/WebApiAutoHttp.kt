package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Migração automática browser → http: API que já tem especificação http (descoberta pelo criador) mas roda no browser
 * é comparada em segundo plano depois de um sucesso; se os dados batem ([WebApiPromotion]), passa a mode=http
 * (sem WebView: memória ~0). Tenta no máximo 1× por dia por API; leitura só (idempotente, não sensível).
 */
object WebApiAutoHttp {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tried = ConcurrentHashMap<String, Long>()

    fun eligible(a: WebApi, browserOut: String, now: Long = System.currentTimeMillis()): Boolean =
        (a.http != null || a.code.isNotBlank()) && a.mode != "http" && !a.sensitive && !a.slug.startsWith("whatsapp_") &&
            WebApiRetryPolicy.idempotent(a.slug, a.sensitive) && browserOut.contains("\"ok\":true") && !browserOut.contains("\"empty\":true") &&
            (tried[a.slug]?.let { now - it > 86_400_000 } ?: true)

    fun maybeMigrate(ctx: android.content.Context, a: WebApi, args: JsonObject, browserOut: String) {
        if (!eligible(a, browserOut)) return
        tried[a.slug] = System.currentTimeMillis()
        scope.launch {
            runCatching {
                // Sem especificação: gera a partir do tráfego fetch/XHR real da página (inspetor de rede).
                val spec = a.http ?: WebApiSpecDiscovery.discover(a, args, browserOut, WebApiRunner.network()) { WebApiHub.execute(ctx, it, args) }
                    ?: return@runCatching
                val httpOut = WebApiHub.execute(ctx, a.copy(mode = "http", http = spec), args)
                val v = WebApiPromotion.compare(browserOut, httpOut)
                if (!v.ok) return@runCatching
                val store = dev.fluwy.app.FluwyApp.instance.store
                val base = store.state.value.webApis.firstOrNull { it.slug == a.slug } ?: a
                // O code do browser é mantido: vira o plano B se o http falhar por motivo estrutural.
                store.upsertWebApi(base.copy(builtin = false, mode = "http", http = spec))
                dev.fluwy.app.diag.ActivityLog.write("webapi", "${a.slug}: migrada automaticamente para modo http (${v.reason})")
            }.onFailure { dev.fluwy.app.diag.ErrorLog.log("webapi", it, "migração automática para http de ${a.slug}") }
        }
    }
}
