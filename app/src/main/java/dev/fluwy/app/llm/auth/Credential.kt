package dev.fluwy.app.llm.auth

/** Credencial de um provedor. Nunca é exposta à UI — ela só enxerga [CredentialStatus]. */
sealed class Credential {
    data class ApiKey(val key: String) : Credential() {
        override fun toString() = "ApiKey(${Redact.secret(key)})"
    }

    data class OAuth(
        val clientId: String,
        val access: String,
        val refresh: String,
        val expiresAt: Long,
        val scopes: Set<String>,
        val idToken: String = "",
        /** Marcado quando o refresh falhou de vez (invalid_grant): a credencial fica, mas exige novo login. */
        val needsLogin: Boolean = false,
    ) : Credential() {
        override fun toString() = "OAuth(client=$clientId, access=${Redact.secret(access)}, refresh=${Redact.secret(refresh)}, expiresAt=$expiresAt, scopes=$scopes)"
    }
}

enum class CredentialStatus(val label: String) {
    MISSING("Não conectado"),
    SAVED("Conectado"),
    EXPIRED("Sessão expirada · renova sozinha"),
    NEEDS_LOGIN("Entre de novo");

    companion object {
        fun of(c: Credential?, now: Long): CredentialStatus = when (c) {
            null -> MISSING
            is Credential.ApiKey -> if (c.key.isBlank()) MISSING else SAVED
            is Credential.OAuth -> when {
                c.needsLogin -> NEEDS_LOGIN
                c.access.isBlank() && c.refresh.isBlank() -> NEEDS_LOGIN
                c.expiresAt in 1..now -> if (c.refresh.isBlank()) NEEDS_LOGIN else EXPIRED
                else -> SAVED
            }
        }
    }
}

/** Mascara segredos para logs: só os 4 primeiros caracteres e o tamanho. */
object Redact {
    fun secret(s: String?): String = when {
        s.isNullOrEmpty() -> "∅"
        s.length <= 8 -> "***"
        else -> s.take(4) + "…(" + s.length + ")"
    }

    private val patterns = listOf(
        Regex("(?i)(\"?(?:access_token|refresh_token|id_token|code|code_verifier|api[_-]?key|key)\"?\\s*[:=]\\s*\"?)([^\"&\\s,\\}]+)"),
        Regex("(?i)(Bearer\\s+)(\\S+)"),
    )

    /** Remove tokens/chaves de um texto livre (corpo de erro, URL) antes de ir para o ErrorLog. */
    fun text(s: String): String = patterns.fold(s) { acc, r -> r.replace(acc) { m -> m.groupValues[1] + secret(m.groupValues[2]) } }
}
