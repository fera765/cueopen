package dev.fluwy.app.browser

import android.content.Context

/** Preferência do tamanho máximo dos downloads do browser (MB). */
object BrowserDownloadPrefs {
    const val DEFAULT_MB = 2048
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("browser_downloads", Context.MODE_PRIVATE)
    fun maxMb(ctx: Context): Int = prefs(ctx).getInt("max_mb", DEFAULT_MB).coerceIn(1, DEFAULT_MB)
    fun setMaxMb(ctx: Context, mb: Int) = prefs(ctx).edit().putInt("max_mb", mb.coerceIn(1, DEFAULT_MB)).apply()
}
