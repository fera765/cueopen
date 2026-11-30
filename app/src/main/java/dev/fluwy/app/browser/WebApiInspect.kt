package dev.fluwy.app.browser

import android.content.Context
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * Modo de inspeção das Web APIs: roda um script de LEITURA na página da API já carregada, sem recarregar quando a
 * URL é a mesma (antes cada webapi_test recarregava 5–7 s e o agente usava o teste como REPL). Não conta como teste.
 */
object WebApiInspect {
    const val MAX_OUT = 6_000

    /** URL igual (ignorando só o fragmento) = reaproveita a aba. Pura, testada na JVM. */
    fun sameUrl(current: String, wanted: String): Boolean {
        fun n(u: String) = u.substringBefore('#').trimEnd('/')
        return current.isNotBlank() && n(current) == n(wanted)
    }

    /** Corta a saída de forma compacta (espaços colapsados) com aviso de corte. Pura. */
    fun compact(raw: String, max: Int = MAX_OUT): String {
        val t = raw.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
        return if (t.length <= max) t else t.take(max) + "\n…[cortado: ${t.length - max} caracteres a mais; filtre no script]"
    }

    data class Result(val url: String, val reloaded: Boolean, val output: String, val dismissed: List<String>)

    /** [urlTemplate] vazio = página atual da aba das APIs. */
    suspend fun run(ctx: Context, urlTemplate: String, args: JsonObject, code: String, desktop: Boolean): Result = WebApiRunner.lock.withLock {
        val h = WebApiRunner.host()
        val helpers = WebApiRunner.helpers(ctx)
        h.busyCalls.incrementAndGet()
        try {
            kotlinx.coroutines.withTimeoutOrNull(60_000) {
                if (h.ui.value.desktop != desktop) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { runCatching { h.setDesktop(desktop) } }
                val here = h.currentUrl()
                val url = when {
                    urlTemplate.isBlank() -> here
                    !urlTemplate.contains("\${") -> urlTemplate.trim()
                    else -> {
                        if (h.runJsQuiet("1").startsWith("ERROR")) h.navigate("about:blank")
                        h.runJsQuiet("(function(){$helpers;const args=$args;return `$urlTemplate`})()").trim()
                    }
                }
                if (!url.startsWith("http")) return@withTimeoutOrNull Result(url, false, "ERRO: sem página carregada; informe url_template.", emptyList())
                var reloaded = false
                var dismissed = emptyList<String>()
                if (!sameUrl(here, url)) {
                    val nav = h.navigate(url)
                    if (nav.startsWith("ERROR")) return@withTimeoutOrNull Result(url, true, nav.lineSequence().first().take(300), emptyList())
                    reloaded = true
                    dismissed = InterstitialDismiss.run(h)
                }
                val r = h.runJsQuiet("(async()=>{$helpers;const args=$args;try{const r=await (async function(args,api){\n$code\n})(args,api);" +
                    "return typeof r==='string'?r:JSON.stringify(r===undefined?null:r)}catch(e){return 'ERRO no script: '+String(e&&e.message||e)}})()", promiseTimeoutMs = 40_000)
                Result(url, reloaded, compact(r), dismissed)
            } ?: Result(urlTemplate, false, "ERRO: inspeção passou de 60 s", emptyList())
        } finally { h.busyCalls.decrementAndGet(); h.touchActive() }
    }
}
