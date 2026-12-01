package dev.fluwy.app.agent.memfiles

/**
 * Detecta/remove dados sensíveis antes de gravar em memória ou mandar ao modelo: cartão (Luhn), CPF/CNPJ, senhas,
 * códigos 2FA, chaves de API/tokens, e-mails e telefones. Puro e conservador.
 */
object SensitiveText {
    private val CARD = Regex("(?<!\\d)(?:\\d[ -]?){13,19}(?!\\d)")
    private val CPF = Regex("(?<!\\d)\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2}(?!\\d)")
    private val CNPJ = Regex("(?<!\\d)\\d{2}\\.?\\d{3}\\.?\\d{3}/?\\d{4}-?\\d{2}(?!\\d)")
    private val SECRET_KV = Regex("(?i)\\b(senha|password|passwd|pwd|pin|cvv|cvc|token|api[_ -]?key|secret|segredo|2fa|otp)\\b\\s*(?:[:=]|\\s(?:é|eh|is)\\s)\\s*(?!\\[removido\\])\\S+")
    private val OTP = Regex("(?i)c[oó]digo[^\\d\\n]{0,25}\\b\\d{4,8}\\b")
    private val API_KEY = Regex("\\b(sk|pk|rk|ghp|gho|xox[abp]|AKIA|AIza)[-_A-Za-z0-9]{12,}\\b")
    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val PHONE = Regex("(?<![\\w])\\+?\\d{2}[\\s-]?\\(?\\d{2}\\)?[\\s-]?9?\\d{4}[\\s-]?\\d{4}(?![\\w])")

    private fun luhn(digits: String): Boolean {
        var sum = 0
        digits.reversed().forEachIndexed { i, ch ->
            var d = ch - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }

    /** Motivo (curto) se o texto tiver segredo que não pode ser guardado; null se ok. E-mail/telefone não bloqueiam (são mascarados). */
    fun blockReason(text: String): String? = when {
        CARD.findAll(text).any { m -> m.value.filter { it.isDigit() }.let { it.length in 13..19 && luhn(it) } } -> "número de cartão"
        SECRET_KV.containsMatchIn(text) || OTP.containsMatchIn(text) -> "senha/token/código"
        API_KEY.containsMatchIn(text) -> "chave de API"
        CPF.containsMatchIn(text) || CNPJ.containsMatchIn(text) -> "documento (CPF/CNPJ)"
        else -> null
    }

    /** Remove/mascara tudo que é sensível (para feedback e textos livres que vão ao modelo). */
    fun scrub(text: String): String = text
        .replace(SECRET_KV) { m -> m.groupValues[1] + ": [removido]" }
        .replace(OTP, "código [removido]")
        .replace(API_KEY, "[chave removida]")
        .replace(CARD) { m -> if (m.value.filter { it.isDigit() }.let { it.length in 13..19 && luhn(it) }) "[cartão removido]" else m.value }
        .replace(CNPJ, "[documento removido]").replace(CPF, "[documento removido]")
        .replace(EMAIL, "[e-mail]").replace(PHONE, "[telefone]")
}
