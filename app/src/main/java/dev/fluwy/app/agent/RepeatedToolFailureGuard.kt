package dev.fluwy.app.agent

/**
 * OpenBot 0.71: o agente repetindo exatamente a mesma chamada que falha (mesma ferramenta, mesmos argumentos, mesmo
 * erro) gasta tokens e bateria sem chance de dar certo. Na 3ª vez avisa para mudar de abordagem; na 5ª para o turno.
 */
internal class RepeatedToolFailureGuard(private val warnAt: Int = 3, private val stopAt: Int = 5) {
    enum class Verdict { OK, WARN, STOP }
    private val counts = HashMap<String, Int>()
    /** Último erro de cada chamada exata (ferramenta + argumentos), para não executá-la de novo às cegas. */
    private val lastError = HashMap<String, String>()

    @Synchronized
    fun record(tool: String, normalizedArgs: String, output: String): Verdict {
        val key = "$tool|$normalizedArgs"
        if (output.startsWith(BLOCKED_PREFIX)) {
            val sig = "$key|blocked"; val n = (counts[sig] ?: 0) + 1; counts[sig] = n
            return if (n >= stopAt) Verdict.STOP else Verdict.OK
        }
        if (!isFailure(output)) { counts.keys.removeAll { it.startsWith("$key|") }; lastError.remove(key); return Verdict.OK }
        lastError[key] = output.take(600)
        val sig = key + "|" + output.take(160)
        val n = (counts[sig] ?: 0) + 1
        counts[sig] = n
        return when { n >= stopAt -> Verdict.STOP; n == warnAt -> Verdict.WARN; else -> Verdict.OK }
    }

    /**
     * A mesma chamada exata já falhou: devolve a resposta a dar SEM executar de novo (o resultado seria o mesmo).
     * Inclui o erro original e o que mudar, para o modelo corrigir os argumentos em vez de repetir.
     */
    @Synchronized
    fun blockRepeat(tool: String, normalizedArgs: String, stateful: Boolean): String? {
        val err = lastError["$tool|$normalizedArgs"] ?: return null
        // Ferramentas de ambiente (shell, browser…) podem dar certo ao repetir depois de outra ação; só bloqueia
        // quando o erro foi dos próprios argumentos, que não mudam sozinhos.
        if (stateful && !ARG_ERROR.containsMatchIn(err)) return null
        return "$BLOCKED_PREFIX você repetiu exatamente a mesma chamada de $tool (mesmos argumentos) que já falhou com:\n$err\n\n" +
            "Repetir dá o mesmo resultado. Leia o erro acima, mude os argumentos que ele indica (ou use outra ferramenta) e só então chame de novo. " +
            "Se não souber como corrigir, explique o bloqueio ao usuário."
    }

    private fun isFailure(o: String): Boolean {
        val t = o.trimStart()
        return t.startsWith("ERRO", true) || t.startsWith("ERROR", true) || t.startsWith("Erro:") || t.startsWith("❌") || t.startsWith("Falha")
    }

    companion object {
        const val BLOCKED_PREFIX = "NÃO EXECUTADO:"
        /** Erros de argumento: repetir a mesma chamada nunca resolve. */
        val ARG_ERROR = Regex("(?i)(informe |faltou|obrigat|argumento|precisa ser|desconhecid|inválid|não foi executada|não encontrado na área)")
        const val WARN_NOTE = "[Sistema] Esta mesma chamada já falhou 3 vezes do mesmo jeito. Não repita: mude os argumentos, use outra ferramenta ou explique ao usuário o bloqueio."
    }
}
