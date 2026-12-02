package dev.fluwy.app.llm.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.diag.ErrorLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Fachada do núcleo de autorização no app. Provedores com login guardam a credencial no [KeystoreCredentialStore];
 * em Settings fica só o marcador "oauth:<id>" (não é segredo) — o token é resolvido na hora do pedido.
 */
object ProviderAuth {
    const val SENTINEL = "oauth:"
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    private val poster = FormPoster { url, form ->
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").post(body).build()).execute().use { it.code to it.body?.string().orEmpty() }
    }

    private fun get(url: String): String = http.newCall(Request.Builder().url(url).get().build()).execute().use {
        if (!it.isSuccessful) throw java.io.IOException("HTTP ${it.code}"); it.body?.string().orEmpty()
    }

    val chatgpt by lazy { OidcPkceStrategy(Siwc.config, poster, IdTokenVerifier { get(Siwc.config.jwksUrl!!) }) }

    val store: CredentialStore by lazy { KeystoreCredentialStore(FluwyApp.instance) }
    val tokens by lazy { TokenManager(store, { id -> if (id == "chatgpt") chatgpt else null }) }

    fun sentinel(providerId: String) = SENTINEL + providerId
    fun sentinelId(key: String): String? = key.trim().takeIf { it.startsWith(SENTINEL) }?.removePrefix(SENTINEL)?.takeIf { it.isNotBlank() }

    /** Chave pronta para o header: resolve o marcador OAuth (renovando se preciso); chave comum passa direto. */
    suspend fun bearer(rawKey: String): String = sentinelId(rawKey)?.let { tokens.secret(it) } ?: rawKey

    fun status(providerId: String): CredentialStatus = runCatching { store.status(providerId) }.getOrDefault(CredentialStatus.MISSING)

    /** ext_agent_host_id estável por instalação (não secreto). */
    fun hostId(): String = store.meta("host_id") ?: ("urn:uuid:" + UUID.randomUUID()).also { store.setMeta("host_id", it) }

    /** Fluxo completo do Sign in with ChatGPT. Devolve o marcador para gravar em Settings. */
    suspend fun signInChatGpt(context: Context): String = withContext(Dispatchers.IO) {
        val key = TokenManager.clientKey("chatgpt")
        LoopbackListener().use { listener ->
            val issued = store.meta(key)
            val pending = chatgpt.pending(listener.redirectUri, issued)
            val hint = (store.read("chatgpt") as? Credential.OAuth)?.idToken
            val url = chatgpt.authorizeUrl(pending, hostId(), hint)
            withContext(Dispatchers.Main) {
                val tab = CustomTabsIntent.Builder().build()
                tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { tab.launchUrl(context, Uri.parse(url)) }.getOrElse {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            val params = runCatching { listener.await(pending.attempt.state) }.getOrElse { error("O login não voltou em 5 minutos. Tente de novo.") }
            when (val cb = chatgpt.parseCallback(params, pending)) {
                OidcPkceStrategy.Callback.Denied -> error("Login cancelado no ChatGPT.")
                is OidcPkceStrategy.Callback.Invalid -> error("Retorno do login inválido (${cb.reason}).")
                is OidcPkceStrategy.Callback.Code -> {
                    // Grava o client_id emitido ANTES da troca: uma nova tentativa reaproveita o registro.
                    store.setMeta(key, cb.clientId)
                    val cred = try { chatgpt.exchange(cb.code, cb.clientId, pending, System.currentTimeMillis()) } catch (e: OAuthError) {
                        if (e.code == "invalid_client") store.setMeta(key, null)
                        ErrorLog.log("auth", "SIWC troca recusada: ${e.code}")
                        error(when {
                            e.code == "invalid_grant" -> "O código expirou. Tente entrar de novo."
                            e.code.startsWith("scope_missing") -> "A conta não liberou o uso do plano do ChatGPT neste app."
                            else -> "O ChatGPT recusou o login (${e.code})."
                        })
                    }
                    store.write("chatgpt", cred)
                    sentinel("chatgpt")
                }
            }
        }
    }

    suspend fun disconnect(providerId: String) = withContext(Dispatchers.IO) { tokens.disconnect(providerId) }
}
