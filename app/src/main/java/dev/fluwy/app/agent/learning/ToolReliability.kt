package dev.fluwy.app.agent.learning

import kotlinx.serialization.Serializable

/** Contagem de uma ferramenta (ou skill): acertos, falhas, tipos de erro e chaves de args que falharam. */
@Serializable
data class ToolStat(
    val ok: Int = 0,
    val fail: Int = 0,
    val kinds: Map<String, Int> = emptyMap(),
    /** Últimas assinaturas de args que falharam (só NOMES dos campos, nunca valores). */
    val badArgs: List<String> = emptyList(),
    val lastFailAt: Long = 0,
    val lastKind: String = "",
) {
    val total get() = ok + fail
    /** Taxa de sucesso suavizada (Laplace): poucas chamadas não viram 0% nem 100%. */
    val rate get() = (ok + 1.0) / (total + 2.0)
}

/**
 * Confiabilidade por ferramenta e por (tipo de tarefa, ferramenta). Puro: quem persiste é [AgentLearning].
 * Chave "tool" = geral; "tipo|tool" = no tipo de tarefa (ver FeedbackLessons.taskType).
 */
object ToolReliability {
    const val MAX_KEYS = 600

    /** Tipo de erro a partir do resultado bruto (para métricas e para a checagem de pré-condição). */
    fun kindOf(raw: String): String {
        val t = raw.take(600).lowercase()
        return when {
            Regex("não foi executada — faltou|não são um json válido|campos aceitos|argumento").containsMatchIn(t) -> "args"
            PRECONDITION.containsMatchIn(t) -> "precondicao"
            Regex("timeout|unable to resolve|sockettimeout|http 5\\d\\d|http 429|http 403|limitando|network").containsMatchIn(t) -> "rede"
            Regex("http 404|not found|não encontrad|no such file").containsMatchIn(t) -> "nao_encontrado"
            Regex("repetido|releitura|já leu|chamada idêntica").containsMatchIn(t) -> "repeticao"
            Regex("recusado|negado|bloqueado|sem permiss").containsMatchIn(t) -> "recusado"
            else -> "outro"
        }
    }

    /** Falta de login/conexão: o problema não está nos args, e repetir não adianta até o usuário agir. */
    val PRECONDITION = Regex("faça login|fazer login|não está (logado|conectado)|nao esta (logado|conectado)|desconectad|not logged|not connected|" +
        "escaneie o qr|qr code para entrar|sessão expirada|unauthorized|http 401|conecte (o|a) conta|não conectado")

    fun argKeys(argsJson: String): String =
        Regex("\"([A-Za-z_][A-Za-z0-9_]{0,40})\"\\s*:").findAll(argsJson.take(4_000)).map { it.groupValues[1] }.distinct().sorted().joinToString(",")

    private fun bump(s: ToolStat, ok: Boolean, kind: String, keys: String, now: Long) = if (ok) s.copy(ok = s.ok + 1) else s.copy(
        fail = s.fail + 1,
        kinds = s.kinds + (kind to (s.kinds[kind] ?: 0) + 1),
        badArgs = if (kind == "args" && keys.isNotBlank()) (s.badArgs - keys + keys).takeLast(3) else s.badArgs,
        lastFailAt = now, lastKind = kind,
    )

    fun record(stats: Map<String, ToolStat>, tool: String, type: String, ok: Boolean, raw: String, argsJson: String, now: Long): Map<String, ToolStat> {
        val kind = if (ok) "" else kindOf(raw)
        val keys = if (ok) "" else argKeys(argsJson)
        val out = LinkedHashMap(stats)
        for (k in listOf(tool, "$type|$tool")) out[k] = bump(out[k] ?: ToolStat(), ok, kind, keys, now)
        return if (out.size <= MAX_KEYS) out else out.entries.sortedByDescending { it.value.total }.take(MAX_KEYS).associate { it.key to it.value }
    }

    /** Ferramentas que já resolveram este tipo de tarefa (≥ 2 acertos, taxa ≥ 60%): entram no contexto do turno. */
    fun provenFor(stats: Map<String, ToolStat>, type: String): Set<String> = stats.filter { (k, s) ->
        k.startsWith("$type|") && !k.contains("|skill:") && s.ok >= 2 && s.rate >= 0.6
    }.keys.map { it.substringAfter('|') }.toSet()

    /** Ferramentas gerais com falha recorrente (≥ 5 chamadas e taxa < 35%), para o painel. */
    fun unreliable(stats: Map<String, ToolStat>): List<Pair<String, ToolStat>> =
        stats.filter { (k, s) -> '|' !in k && !k.startsWith("skill:") && s.total >= 5 && s.rate < 0.35 }.toList().sortedBy { it.second.rate }
}
