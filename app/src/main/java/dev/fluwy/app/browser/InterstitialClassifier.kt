package dev.fluwy.app.browser

import java.text.Normalizer

/**
 * Classificador PURO de botões de páginas intersticiais (banner "use o app", consentimento de cookies, login
 * opcional). Decide qual botão é seguro clicar para seguir na Web, sempre pela escolha mais restritiva.
 *
 * Regras (pt/en/es), em ordem de segurança:
 *  1. Nunca clica em compra/assinatura/pagamento, login/cadastro, "aceitar termos/todos", instalar/abrir app,
 *     permitir notificações/localização (concedem algo ou levam para fora).
 *  2. Prefere, num mesmo grupo: rejeitar/recusar cookies → só necessários → continuar na web → "não, obrigado"/fechar.
 *  3. "Fechar" (×) só conta se o botão estiver dentro de um diálogo/banner (overlay), nunca solto na página.
 */
object InterstitialClassifier {
    enum class Kind { REJECT_COOKIES, ESSENTIAL_ONLY, CONTINUE_WEB, DECLINE_OPTIONAL, CLOSE_OVERLAY }

    /** Botão visível coletado da página: texto, aria-label/title, e se está dentro de diálogo/banner fixo. */
    data class Candidate(val index: Int, val text: String, val aria: String = "", val inOverlay: Boolean = false)

    data class Pick(val index: Int, val kind: Kind, val label: String)

    fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .lowercase().replace(Regex("\\s+"), " ").trim()

    // Nunca clicar: concede algo, compra, entra, instala ou sai para o app.
    private val FORBIDDEN = Regex(
        "compr|buy|purchase|comprar|pagar|\\bpay\\b|checkout|assin|subscri|suscrib|trial|teste gratis|prueba" +
            "|\\bentrar\\b|\\blog ?in\\b|sign ?(in|up)|iniciar sesion|inicia sesion|cadastr|registr|criar conta|create account|crear cuenta" +
            "|aceit|accept|acept|agree|concord|de acuerdo|permit|allow|autoriz|ativar notific|enable|activar" +
            "|instal|download|baixar|descargar|abrir (o |el )?app|open (the )?app|usar (o |el )?app|use (the )?app|get (the )?app|obter (o )?app" +
            "|abrir no app|open in app|abrir en la app|ir para o app|continuar no app|continue in app|continuar en la app" +
            "|enviar|send|delete|excluir|apagar|eliminar|confirmar|confirm")

    private val REJECT = Regex("rejeitar|recusar|reject|decline all|refuse|rechazar|negar|deny|nao aceito|do not accept|no acepto")
    private val ESSENTIAL = Regex("(somente|apenas|so|only|solo|unicamente) (os |as |las |los )?(cookies )?(necessari|essenci|essential|necessary|required|estrictamente)" +
        "|necessary only|essential only|strictly necessary|usar somente necessari|only required")
    private val CONTINUE_WEB = Regex("(continuar|continue|seguir|keep using|keep|stay|permanecer|ficar|usar|use|ir) (usando |using |en |on |no |na |in )?(a |o |the |el |la )?(web|navegador|browser|site|sitio|versao web|version web|mobile web|web mobile)" +
        "|not now|agora nao|ahora no|maybe later|talvez depois|mais tarde|quizas mas tarde")
    private val DECLINE = Regex("nao,? obrigad|no,? thanks|no,? gracias|no thank you|dispensar|dismiss|pular|skip|omitir|saltar|ignorar|depois|later")
    private val CLOSE = Regex("^(x|×|✕|fechar|close|cerrar|ok entendi|got it|entendi|entendido)$|^(fechar|close|cerrar) (o |el |the )?(banner|aviso|dialog|dialogo|popup|anuncio|notice)")

    /** Classifica um botão; null = não é seguro/útil clicar. */
    fun classify(c: Candidate): Kind? {
        val t = norm(c.text)
        val a = norm(c.aria)
        val label = if (t.isNotBlank()) t else a
        if (label.isBlank() || label.length > 60) return null
        // Recusar/rejeitar ganha mesmo que mencione "aceitar" ("não aceito")? Só se o rótulo for claramente negativo.
        val negative = REJECT.containsMatchIn(label)
        if (!negative && (FORBIDDEN.containsMatchIn(t) || (t.isBlank() && FORBIDDEN.containsMatchIn(a)))) return null
        if (negative && Regex("compr|buy|pagar|assin|subscri|instal").containsMatchIn(label)) return null
        return when {
            negative -> Kind.REJECT_COOKIES
            ESSENTIAL.containsMatchIn(label) -> Kind.ESSENTIAL_ONLY
            CONTINUE_WEB.containsMatchIn(label) -> Kind.CONTINUE_WEB
            DECLINE.containsMatchIn(label) && c.inOverlay -> Kind.DECLINE_OPTIONAL
            c.inOverlay && (CLOSE.containsMatchIn(label) || CLOSE.containsMatchIn(a)) -> Kind.CLOSE_OVERLAY
            else -> null
        }
    }

    /** Melhor botão a clicar (o mais restritivo); null = nada seguro para fechar. */
    fun pick(cands: List<Candidate>): Pick? = cands.mapNotNull { c -> classify(c)?.let { Pick(c.index, it, (c.text.ifBlank { c.aria }).trim().take(60)) } }
        .minByOrNull { it.kind.ordinal }
}
