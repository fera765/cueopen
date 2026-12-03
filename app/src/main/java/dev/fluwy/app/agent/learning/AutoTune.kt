package dev.fluwy.app.agent.learning

import kotlinx.serialization.Serializable

/** Um ajuste automático de parâmetro, com antes/depois, motivo e a métrica de base para a avaliação A/B. */
@Serializable
data class TuneAdjust(
    val id: String,
    val key: String,
    val before: String,
    val after: String,
    val reason: String,
    val at: Long,
    /** Métrica usada na avaliação (chave em stats) e a contagem dela no momento do ajuste. */
    val metric: String,
    val baseOk: Int,
    val baseFail: Int,
    /** ativo (em avaliação) · mantido · desligado (piorou, voltou ao antes) · revertido (usuário). */
    val status: String = ATIVO,
) {
    companion object { const val ATIVO = "ativo"; const val MANTIDO = "mantido"; const val DESLIGADO = "desligado"; const val REVERTIDO = "revertido" }
}

@Serializable
data class TuneState(val params: Map<String, String> = emptyMap(), val log: List<TuneAdjust> = emptyList())

/**
 * Autoajuste de PARÂMETROS (nunca código, prompts, confirmações, cofre, envio externo ou limites anti-spam), puro/JVM.
 * Regras por métrica, passo e teto fixos; um ajuste por chave em avaliação; avaliação A/B simples: depois de
 * [MIN_TRIALS] usos, se a taxa de sucesso cair mais que [WORSE] em relação à base, o ajuste se desliga sozinho.
 */
object AutoTune {
    const val MIN_TRIALS = 6
    const val WORSE = 0.10
    const val MAX_PER_RUN = 3
    const val MAX_LOG = 200
    private const val MIN_CALLS = 8

    /** Prefixos ajustáveis e seus limites. Qualquer outra chave é recusada. */
    val BOUNDS: Map<String, ClosedFloatingPointRange<Double>> = mapOf(
        "order" to -1.0..1.0, "skill" to -1.0..1.0, "timeout" to 1.0..2.5, "retries" to 0.0..2.0, "poll" to 1.0..8.0)
    private val FORBIDDEN = Regex("confirm|aprova|approval|vault|cofre|secret|segredo|senha|spam|send|envi|pix|pagamento|limite|limit|delete|apagar", RegexOption.IGNORE_CASE)

    fun safe(key: String): Boolean {
        val p = key.substringBefore(':')
        if (p != "model" && p !in BOUNDS) return false
        // order/skill/model podem citar ferramentas sensíveis só para reordenar; timeout/retries/poll nunca nelas.
        return p in setOf("order", "skill", "model") || !FORBIDDEN.containsMatchIn(key.substringAfter(':'))
    }

    fun num(st: TuneState, key: String, default: Double): Double = st.params[key]?.toDoubleOrNull() ?: default

    data class Input(
        val stats: Map<String, ToolStat>,
        /** Web APIs sensíveis (ação externa): nunca recebem retries/timeout extra. */
        val sensitiveApis: Set<String> = emptySet(),
        /** Modelos que o usuário configurou (principal primeiro). */
        val models: List<String> = emptyList(),
        val primaryModel: String = "",
    )

    private fun rate(ok: Int, fail: Int) = (ok + 1.0) / (ok + fail + 2.0)
    private fun fmt(d: Double) = if (d == Math.floor(d)) d.toInt().toString() else "%.2f".format(java.util.Locale.ROOT, d)

    /** Novos ajustes propostos (já limitados). Não repete chave em avaliação nem com ajuste há menos de 1 h. */
    fun propose(st: TuneState, inp: Input, now: Long): List<TuneAdjust> {
        val busy = st.log.filter { it.status == TuneAdjust.ATIVO || now - it.at < 3_600_000L }.map { it.key }.toSet()
        val out = mutableListOf<TuneAdjust>()
        fun add(key: String, after: Double, reason: String, metric: String) {
            if (out.size >= MAX_PER_RUN || key in busy || out.any { it.key == key } || !safe(key)) return
            val b = BOUNDS[key.substringBefore(':')] ?: return
            val before = num(st, key, default(key))
            val a = after.coerceIn(b.start, b.endInclusive)
            if (a == before) return
            val m = inp.stats[metric] ?: ToolStat()
            out += TuneAdjust("t" + now.toString(36) + out.size, key, fmt(before), fmt(a), reason, now, metric, m.ok, m.fail)
        }
        inp.stats.filterKeys { '|' !in it }.entries.sortedByDescending { it.value.total }.forEach { (k, s) ->
            if (s.total < MIN_CALLS) return@forEach
            val cur = { key: String, d: Double -> num(st, key, d) }
            when {
                k.startsWith("poll:") -> if (s.rate < 0.5) add(k, cur(k, 1.0) * 2, "verificação falhou em ${s.fail}/${s.total}: espaçar o intervalo", k)
                k.startsWith("skill:") -> {
                    if (s.rate >= 0.85) add(k, cur(k, 0.0) + 0.25, "skill resolveu ${s.ok}/${s.total}: sobe no ranking", k)
                    else if (s.rate <= 0.35) add(k, cur(k, 0.0) - 0.25, "skill falhou ${s.fail}/${s.total}: desce no ranking", k)
                }
                k.startsWith("webapi:") -> {
                    val slug = k.removePrefix("webapi:")
                    if (slug in inp.sensitiveApis) return@forEach
                    val net = s.kinds["rede"] ?: 0
                    if (net >= 3 && s.lastKind == "rede") {
                        add("timeout:$k", cur("timeout:$k", 1.0) * 1.25, "$net falhas de rede/tempo: mais tempo por chamada", k)
                        add("retries:$k", cur("retries:$k", 0.0) + 1, "$net falhas de rede/tempo: +1 nova tentativa (só leitura)", k)
                    }
                }
                k.startsWith("model:") -> Unit
                else -> {
                    if (s.rate >= 0.85) add("order:$k", cur("order:$k", 0.0) + 0.25, "funcionou ${s.ok}/${s.total}: sobe na lista da mesma fonte", k)
                    else if (s.rate <= 0.35) add("order:$k", cur("order:$k", 0.0) - 0.25, "falhou ${s.fail}/${s.total}: desce na lista da mesma fonte", k)
                }
            }
        }
        // Modelo preferido por tipo de tarefa, só entre os modelos configurados pelo usuário.
        inp.stats.keys.filter { it.startsWith("model:") && '|' in it }.map { it.removePrefix("model:").substringBefore('|') }.distinct().forEach { type ->
            val key = "model:$type"
            if (out.size >= MAX_PER_RUN || key in busy) return@forEach
            val cand = inp.models.mapNotNull { m -> inp.stats["model:$type|$m"]?.takeIf { it.total >= 5 }?.let { m to it } }
            val best = cand.maxByOrNull { it.second.rate } ?: return@forEach
            val curModel = st.params[key] ?: inp.primaryModel
            val curStat = inp.stats["model:$type|$curModel"]
            if (best.first == curModel || (curStat != null && best.second.rate - curStat.rate < 0.15)) return@forEach
            out += TuneAdjust("t" + now.toString(36) + out.size, key, curModel, best.first,
                "em \"$type\" ${best.first} concluiu ${best.second.ok}/${best.second.total}", now, "model:$type|${best.first}", best.second.ok, best.second.fail)
        }
        return out
    }

    /** Aplica os ajustes: grava o novo valor e o registro. */
    fun apply(st: TuneState, adj: List<TuneAdjust>): TuneState =
        if (adj.isEmpty()) st else st.copy(params = st.params + adj.associate { it.key to it.after }, log = (st.log + adj).takeLast(MAX_LOG))

    /**
     * Avaliação A/B: compara a taxa da métrica antes (base) e depois do ajuste. Piorou → desliga e volta ao "antes";
     * bom → mantido. Ainda sem [MIN_TRIALS] usos → segue ativo.
     */
    fun evaluate(st: TuneState, stats: Map<String, ToolStat>): TuneState {
        var params = st.params
        val log = st.log.map { a ->
            if (a.status != TuneAdjust.ATIVO) return@map a
            val m = stats[a.metric] ?: return@map a
            val ok = m.ok - a.baseOk; val fail = m.fail - a.baseFail
            if (ok < 0 || fail < 0) return@map a.copy(status = TuneAdjust.MANTIDO)  // métricas zeradas
            if (ok + fail < MIN_TRIALS) return@map a
            if (rate(ok, fail) < rate(a.baseOk, a.baseFail) - WORSE) { params = restore(params, a); a.copy(status = TuneAdjust.DESLIGADO) } else a.copy(status = TuneAdjust.MANTIDO)
        }
        return st.copy(params = params, log = log)
    }

    /** Reverter pelo painel: volta ao valor de antes (só se ainda é o valor vigente). */
    fun revert(st: TuneState, id: String): TuneState {
        val a = st.log.firstOrNull { it.id == id } ?: return st
        if (a.status == TuneAdjust.REVERTIDO || a.status == TuneAdjust.DESLIGADO) return st
        return st.copy(params = restore(st.params, a), log = st.log.map { if (it.id == id) it.copy(status = TuneAdjust.REVERTIDO) else it })
    }

    private fun restore(p: Map<String, String>, a: TuneAdjust): Map<String, String> =
        if (p[a.key] != a.after) p else if (a.key.startsWith("model:")) p + (a.key to a.before)
        else if (a.before.toDoubleOrNull() == default(a.key)) p - a.key else p + (a.key to a.before)

    fun default(key: String): Double = if (key.startsWith("timeout") || key.startsWith("poll")) 1.0 else 0.0
}
