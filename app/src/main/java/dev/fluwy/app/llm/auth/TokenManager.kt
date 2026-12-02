package dev.fluwy.app.llm.auth

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class NeedsLoginException(val providerId: String) : IOException("Entre de novo no provedor ($providerId) em Configurações › Provedores.")

/**
 * Entrega o segredo atual de uma conta, renovando OAuth ~5 min antes de expirar. Um Mutex por conta evita refresh
 * duplo; a credencial rotacionada é gravada (commit) antes de soltar o lock. Erros de rede nunca apagam credencial.
 */
class TokenManager(
    private val store: CredentialStore,
    private val strategy: (String) -> AuthStrategy?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** [failedAccess]: token que acabou de levar 401 — força renovação, a menos que outro pedido já tenha renovado. */
    suspend fun secret(providerId: String, failedAccess: String? = null): String = locks.computeIfAbsent(providerId) { Mutex() }.withLock {
        val c = store.read(providerId) ?: throw NeedsLoginException(providerId)
        if (c is Credential.ApiKey) return@withLock c.key
        c as Credential.OAuth
        if (c.needsLogin) throw NeedsLoginException(providerId)
        val now = clock()
        val forced = failedAccess != null && failedAccess == c.access
        if (failedAccess != null && !forced && c.access.isNotBlank()) return@withLock c.access
        val fresh = c.expiresAt == 0L || c.expiresAt - now > MARGIN_MS
        if (!forced && fresh && c.access.isNotBlank()) return@withLock c.access
        if (c.refresh.isBlank()) { store.write(providerId, c.copy(needsLogin = true)); throw NeedsLoginException(providerId) }
        val s = strategy(providerId) ?: throw IOException("Sem estratégia de renovação para $providerId")
        when (val r = s.refresh(c)) {
            is RefreshOutcome.Refreshed -> { store.write(providerId, r.credential); r.credential.access }
            RefreshOutcome.NeedsLogin -> {
                store.write(providerId, c.copy(access = "", refresh = "", needsLogin = true))
                throw NeedsLoginException(providerId)
            }
            RefreshOutcome.DiscardClient -> {
                store.write(providerId, null); store.setMeta(clientKey(providerId), null)
                throw NeedsLoginException(providerId)
            }
            is RefreshOutcome.Transient ->
                if (!forced && c.access.isNotBlank() && (c.expiresAt == 0L || c.expiresAt > now)) c.access
                else throw IOException("Não foi possível renovar o login agora (${r.reason}). Tente de novo.")
        }
    }

    /** Desconectar: apaga localmente primeiro, depois revoga no servidor (best effort). Mantém o registro do cliente. */
    suspend fun disconnect(providerId: String) {
        val c = locks.computeIfAbsent(providerId) { Mutex() }.withLock { store.read(providerId).also { store.write(providerId, null) } }
        if (c != null) runCatching { strategy(providerId)?.revoke(c) }
    }

    fun authenticator(providerId: String): Authenticator = object : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            if (response.priorResponse != null) return null // um único retry
            val used = response.request.header("Authorization")?.removePrefix("Bearer ")?.trim() ?: return null
            val next = runCatching { runBlocking { secret(providerId, failedAccess = used) } }.getOrNull() ?: return null
            if (next == used) return null
            return response.request.newBuilder().header("Authorization", "Bearer $next").build()
        }
    }

    companion object {
        const val MARGIN_MS = 5 * 60_000L
        fun clientKey(providerId: String) = "client_$providerId"
    }
}
