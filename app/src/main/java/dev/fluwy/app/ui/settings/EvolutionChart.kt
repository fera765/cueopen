package dev.fluwy.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.fluwy.app.evolution.EvoCommit
import dev.fluwy.app.evolution.EvoMetric
import dev.fluwy.app.ui.theme.Fluwy

/** Métricas da série de tarefas plotadas nos gráficos da página Evolução. */
enum class EvoSeries(val label: String) { SUCESSO("Taxa de sucesso"), FALHAS("Falhas de ferramenta/tarefa"), TOKENS("Tokens/tarefa"), TEMPO("Tempo/tarefa (s)") }

/** Valores (média móvel de 5 tarefas) da série escolhida. */
fun evoValues(m: List<EvoMetric>, s: EvoSeries): List<Double> {
    val raw = m.map {
        when (s) {
            EvoSeries.SUCESSO -> if (it.success) 1.0 else 0.0
            EvoSeries.FALHAS -> it.toolFails.values.sum().toDouble()
            EvoSeries.TOKENS -> it.tokens.toDouble()
            EvoSeries.TEMPO -> it.ms / 1000.0
        }
    }
    return raw.indices.map { i -> raw.subList((i - 4).coerceAtLeast(0), i + 1).average() }
}

/** Linha da métrica + marcadores verticais nas mudanças (verde promovida, laranja canário, vermelho revertida). */
@Composable
fun EvolutionChart(metrics: List<EvoMetric>, commits: List<EvoCommit>, series: EvoSeries) {
    val c = Fluwy.c
    val vals = evoValues(metrics, series)
    Canvas(Modifier.fillMaxWidth().height(140.dp)) {
        drawRect(c.line, style = Stroke(1f))
        if (metrics.size < 2) return@Canvas
        val t0 = metrics.first().ts; val t1 = metrics.last().ts.coerceAtLeast(t0 + 1)
        val max = (vals.maxOrNull() ?: 1.0).coerceAtLeast(if (series == EvoSeries.SUCESSO) 1.0 else 1e-9)
        fun x(ts: Long) = ((ts - t0).toFloat() / (t1 - t0)) * size.width
        fun y(v: Double) = size.height - (v / max).toFloat() * (size.height - 8f) - 4f
        commits.filter { it.ts in t0..t1 && it.revertOf == null }.forEach { k ->
            val col = when (k.status) { EvoCommit.PROMOVIDA -> c.ok; EvoCommit.REVERTIDA -> c.err; else -> c.accent }
            drawLine(col, Offset(x(k.ts), 0f), Offset(x(k.ts), size.height), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        val p = Path()
        metrics.forEachIndexed { i, m -> if (i == 0) p.moveTo(x(m.ts), y(vals[i])) else p.lineTo(x(m.ts), y(vals[i])) }
        drawPath(p, c.ink, style = Stroke(3f))
    }
}
