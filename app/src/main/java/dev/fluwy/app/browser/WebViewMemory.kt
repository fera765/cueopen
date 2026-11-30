package dev.fluwy.app.browser

import android.content.Context

/**
 * Medição de memória para o diagnóstico (log de atividade, linha "memoria").
 * O renderer do WebView roda num processo isolado do Chromium (um por app): o app não consegue medir o PSS dele,
 * só o do próprio processo; o número de WebViews/abas é registrado para correlacionar.
 */
object WebViewMemory {
    @Volatile private var calls = 0
    @Volatile private var lastPssMb = 0

    fun snapshot(ctx: Context): String {
        val mi = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }
        val pss = mi.totalPss / 1024
        val rt = Runtime.getRuntime()
        val heap = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val sys = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val hosts = runCatching { dev.fluwy.app.FluwyApp.instance.openBrowsers().size }.getOrDefault(0)
        val mp = runCatching { androidx.webkit.WebViewCompat.isMultiProcessEnabled() }.getOrDefault(false)
        val wv = runCatching { androidx.webkit.WebViewCompat.getCurrentWebViewPackage(ctx)?.versionName }.getOrNull() ?: "?"
        lastPssMb = pss
        return "app_pss=${pss}MB heap=${heap}MB native=${android.os.Debug.getNativeHeapAllocatedSize() / (1024 * 1024)}MB " +
            "livre_sistema=${sys.availMem / (1024 * 1024)}MB low=${sys.lowMemory} memoryClass=${am.memoryClass}MB " +
            "browsers=$hosts pool=${WebApiRunner.poolSize()} abas_virtuais=${WebApiPool.virtualTabs()} renderer_multiprocesso=$mp webview=$wv"
    }

    /** Registra a cada 10 chamadas de Web API (ou na 1ª) — barato o bastante para ficar sempre ligado. */
    fun maybeLog(ctx: Context) {
        if (calls++ % 10 != 0) return
        runCatching { dev.fluwy.app.diag.ActivityLog.write("memoria", snapshot(ctx)) }
    }
}
