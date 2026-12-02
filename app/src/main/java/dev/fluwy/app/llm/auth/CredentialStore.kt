package dev.fluwy.app.llm.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * Cofre de credenciais de provedores. Leitura do segredo é `internal` (só o núcleo de auth e o transporte usam);
 * a UI só consulta [status]. Também guarda dados não secretos da instalação (host id, client_id emitido).
 */
abstract class CredentialStore {
    protected abstract fun readRaw(key: String): String?
    protected abstract fun writeRaw(key: String, value: String?)

    internal fun read(providerId: String): Credential? = readRaw("cred_$providerId")?.let { CredentialCodec.decode(it) }

    /** Gravação síncrona (commit) — a rotação do refresh token precisa estar no disco antes de soltar o lock. */
    internal fun write(providerId: String, c: Credential?) = writeRaw("cred_$providerId", c?.let { CredentialCodec.encode(it) })

    fun status(providerId: String, now: Long = System.currentTimeMillis()): CredentialStatus = CredentialStatus.of(read(providerId), now)

    fun meta(key: String): String? = readRaw("meta_$key")
    fun setMeta(key: String, value: String?) = writeRaw("meta_$key", value)
}

class InMemoryCredentialStore : CredentialStore() {
    private val map = ConcurrentHashMap<String, String>()
    override fun readRaw(key: String) = map[key]
    override fun writeRaw(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
}

internal object CredentialCodec {
    fun encode(c: Credential): String = when (c) {
        is Credential.ApiKey -> buildJsonObject { put("t", "key"); put("key", c.key) }
        is Credential.OAuth -> buildJsonObject {
            put("t", "oauth"); put("client_id", c.clientId); put("access", c.access); put("refresh", c.refresh)
            put("exp", c.expiresAt); put("scopes", JsonArray(c.scopes.map { JsonPrimitive(it) })); put("id_token", c.idToken); put("relogin", c.needsLogin)
        }
    }.toString()

    fun decode(s: String): Credential? = runCatching {
        val o = Json.parseToJsonElement(s) as JsonObject
        fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        when (str("t")) {
            "key" -> Credential.ApiKey(str("key"))
            "oauth" -> Credential.OAuth(str("client_id"), str("access"), str("refresh"), str("exp").toLongOrNull() ?: 0L,
                (o["scopes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty(),
                str("id_token"), str("relogin") == "true")
            else -> null
        }
    }.getOrNull()
}
