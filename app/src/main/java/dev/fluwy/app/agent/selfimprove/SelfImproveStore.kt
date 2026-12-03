package dev.fluwy.app.agent.selfimprove

import android.content.Context
import dev.fluwy.app.uiconnector.CredentialVault
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Configuração (Configurações > Autoevolução) e registro das propostas. Token cifrado no CredentialVault; nunca vai ao modelo. */
class SelfImproveStore(private val ctx: Context) {
    @Serializable
    data class Record(val time: Long, val goal: String, val branch: String, val state: String, val prUrl: String = "", val prNumber: Int = 0, val files: Int = 0)

    private val prefs get() = ctx.getSharedPreferences("self_improve", Context.MODE_PRIVATE)
    private val vault by lazy { CredentialVault(ctx) }
    private val json = Json { ignoreUnknownKeys = true }

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }
    var owner: String
        get() = prefs.getString("owner", "").orEmpty()
        set(v) { prefs.edit().putString("owner", v.trim()).apply() }
    var repo: String
        get() = prefs.getString("repo", "").orEmpty()
        set(v) { prefs.edit().putString("repo", v.trim()).apply() }

    fun hasToken(): Boolean = vault.has(VAULT_ID)
    fun token(): String? = vault.load(VAULT_ID)?.get("token")?.takeIf { it.isNotBlank() }
    fun setToken(t: String) { if (t.isBlank()) vault.clear(VAULT_ID) else vault.save(VAULT_ID, mapOf("token" to t.trim())) }

    fun records(): List<Record> = runCatching { json.decodeFromString(ListSerializer(Record.serializer()), prefs.getString("records", "[]")!!) }.getOrDefault(emptyList())

    fun upsert(r: Record) {
        val list = (records().filterNot { it.branch == r.branch } + r).sortedByDescending { it.time }.take(50)
        prefs.edit().putString("records", json.encodeToString(ListSerializer(Record.serializer()), list)).apply()
    }

    /** PR aberto pela autoevolução (limite: 1 por vez). */
    fun openPr(): Record? = records().firstOrNull { it.state == STATE_OPEN }

    companion object {
        const val VAULT_ID = "self_improve_github"
        const val STATE_PROPOSED = "aguardando aprovação"
        const val STATE_OPEN = "PR aberto"
        const val STATE_CLOSED = "PR fechado"
        const val STATE_DENIED = "negada"
        const val STATE_REFUSED = "recusada (denylist)"
    }
}
