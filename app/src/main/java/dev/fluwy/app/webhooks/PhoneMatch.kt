package dev.fluwy.app.webhooks

/**
 * Comparação de telefones/JIDs do WhatsApp: ignora +, espaços, parênteses, hífens e o sufixo @c.us/@s.whatsapp.net;
 * compara os 8 últimos dígitos (tolera DDI/DDD ausentes e o 9º dígito brasileiro). Puro (JVM).
 */
object PhoneMatch {
    fun digits(s: String): String = s.substringBefore('@').filter { it.isDigit() }

    fun same(a: String, b: String): Boolean {
        val x = digits(a); val y = digits(b)
        if (x.length < 8 || y.length < 8) return false
        // Só trata como telefone texto que é essencialmente número (evita casar ids/hashes longos por acaso).
        if (b.count { it.isLetter() } > 0 && !b.contains('@')) return false
        return x.takeLast(8) == y.takeLast(8)
    }
}
