package dev.fluwy.app.llm.auth

import android.content.Context
import dev.fluwy.app.llm.OpenRouterOAuth

/**
 * OAuth PKCE que termina numa chave de API da conta do usuário (OpenRouter: /api/v1/auth/keys). A chave não expira,
 * então não há refresh; revogar a chave é feito pelo usuário no site (o OpenRouter não publica RFC 7009).
 */
object KeyExchangePkceStrategy : AuthStrategy {
    override val kind = AuthKind.KEY_EXCHANGE_PKCE
    suspend fun begin(context: Context): Credential.ApiKey = Credential.ApiKey(OpenRouterOAuth.login(context))
}
