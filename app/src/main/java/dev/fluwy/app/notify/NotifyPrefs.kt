package dev.fluwy.app.notify

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Preferências de notificação (Configurações › Notificações), lidas por todo ponto que notifica. */
object NotifyPrefs {
    private const val FILE = "fluwy_notify_prefs"
    private val _state = MutableStateFlow(NotifyRules.Prefs())
    val state: StateFlow<NotifyRules.Prefs> = _state
    private var ctx: Context? = null

    fun init(c: Context) {
        ctx = c.applicationContext
        val sp = ctx!!.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _state.value = NotifyRules.Prefs(
            disabled = sp.getStringSet("disabled", emptySet()).orEmpty().toSet(),
            quietEnabled = sp.getBoolean("quiet", false),
            quietFrom = sp.getInt("quietFrom", 22), quietTo = sp.getInt("quietTo", 7),
            inAppBanner = sp.getBoolean("banner", true),
        )
    }

    fun update(f: (NotifyRules.Prefs) -> NotifyRules.Prefs) {
        val n = f(_state.value); _state.value = n
        ctx?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()
            ?.putStringSet("disabled", n.disabled)?.putBoolean("quiet", n.quietEnabled)
            ?.putInt("quietFrom", n.quietFrom)?.putInt("quietTo", n.quietTo)?.putBoolean("banner", n.inAppBanner)?.apply()
    }

    fun enabled(kind: NotifyRules.Kind): Boolean = kind.key !in _state.value.disabled
    fun setEnabled(kind: NotifyRules.Kind, on: Boolean) = update { it.copy(disabled = if (on) it.disabled - kind.key else it.disabled + kind.key) }

    private fun hour() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    fun allowSystem(kind: NotifyRules.Kind, critical: Boolean = false): Boolean = NotifyRules.allowSystem(_state.value, kind.key, critical, hour())
    fun allowSystem(kind: String, critical: Boolean): Boolean = NotifyRules.allowSystem(_state.value, kind, critical, hour())
}
