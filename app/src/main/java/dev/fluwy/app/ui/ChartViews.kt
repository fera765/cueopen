package dev.fluwy.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy
import kotlin.math.abs
import kotlin.math.min

/** Cor de cada série: a cor pedida (#RRGGBB) ou a da paleta — a MESMA usada na legenda. */
@Composable
internal fun seriesColors(series: List<FluwyWidget.Ser>): List<Color> {
    val c = Fluwy.c
    val palette = listOf(c.accent, c.ok, c.warn, c.err, Color(0xFF5B8DEF), Color(0xFF9B6BDF), c.ink2)
    return series.mapIndexed { i, s ->
        s.color.takeIf { it.isNotBlank() }?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: palette[i % palette.size]
    }
}

/** Gráfico completo: título/subtítulo, rótulos, valores, unidade, legenda com as cores das séries, fonte e estado vazio. */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal fun ChartView(w: FluwyWidget.Chart) {
    val c = Fluwy.c
    Column(Modifier.fillMaxWidth().semantics { contentDescription = ChartValidation.describe(w) }) {
        if (w.title.isNotBlank()) Text(w.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink)
        if (w.subtitle.isNotBlank()) Text(w.subtitle, fontSize = 12.sp, color = c.ink3)
        Spacer(Modifier.height(8.dp))
        when {
            w.error.isNotBlank() -> Text("Não foi possível desenhar o gráfico: ${w.error}.", fontSize = 13.sp, color = c.warn)
            w.series.isEmpty() -> Text("Sem dados para exibir.", fontSize = 13.sp, color = c.ink3)
            else -> {
                val colors = seriesColors(w.series)
                when {
                    w.style == "pie" -> PieChart(w, colors)
                    w.style == "line" -> LineChart(w, colors)
                    w.style == "hbar" || w.labels.size > 6 -> HBarChart(w, colors)
                    else -> VBarChart(w, colors)
                }
                if (w.series.size > 1 || (w.series[0].name.isNotBlank() && w.style != "pie")) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        w.series.forEachIndexed { i, s ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(colors[i])); Spacer(Modifier.width(4.dp))
                                Text(s.name, fontSize = 12.sp, color = c.ink2)
                            }
                        }
                    }
                }
            }
        }
        if (w.source.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text("Fonte: ${w.source}", fontSize = 11.sp, color = c.ink3) }
    }
}

private fun range(w: FluwyWidget.Chart): Pair<Double, Double> {
    val all = w.series.flatMap { it.values }
    val maxV = (all.maxOrNull() ?: 1.0).coerceAtLeast(0.0)
    val minV = min(0.0, all.minOrNull() ?: 0.0)
    return minV to (if (maxV == minV) minV + 1.0 else maxV)
}

/** Barras horizontais: legíveis no celular com muitas categorias; rótulo à esquerda, valor à direita de cada barra. */
@Composable
private fun HBarChart(w: FluwyWidget.Chart, colors: List<Color>) {
    val c = Fluwy.c
    val (minV, maxV) = range(w)
    val span = maxV - minV
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        w.labels.forEachIndexed { i, label ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.width(96.dp), fontSize = 12.sp, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    w.series.forEachIndexed { si, s ->
                        val v = s.values.getOrNull(i) ?: 0.0
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val frac = (abs(v) / span).toFloat().coerceIn(0.01f, 1f)
                            Box(Modifier.weight(1f)) {
                                Box(Modifier.fillMaxWidth(frac).height(14.dp).clip(RoundedCornerShape(3.dp)).background(colors[si]))
                            }
                            Text(ValueFormat.compact(v, w.unit), Modifier.widthIn(min = 52.dp).padding(start = 6.dp), fontSize = 11.sp,
                                color = c.ink, fontWeight = FontWeight.Medium, textAlign = TextAlign.End, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** Barras verticais (até 6 categorias): valor acima de cada barra, rótulo da categoria abaixo (com reticências). */
@Composable
private fun VBarChart(w: FluwyWidget.Chart, colors: List<Color>) {
    val c = Fluwy.c
    val (minV, maxV) = range(w)
    val span = maxV - minV
    Row(Modifier.fillMaxWidth().height(170.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        w.labels.forEachIndexed { i, label ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.Bottom) {
                    w.series.forEachIndexed { si, s ->
                        val v = s.values.getOrNull(i) ?: 0.0
                        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                            Text(ValueFormat.compact(v, w.unit), fontSize = 10.sp, color = c.ink, maxLines = 1, softWrap = false)
                            Box(Modifier.fillMaxWidth().fillMaxHeight(((abs(v) / span).toFloat() * 0.85f).coerceIn(0.01f, 0.85f))
                                .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(colors[si]))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(ValueFormat.ellipsize(label, 10), fontSize = 11.sp, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Linha com pontos; tocar mostra os valores daquele ponto (tooltip). Rótulos do eixo X: primeiro, meio e último. */
@Composable
private fun LineChart(w: FluwyWidget.Chart, colors: List<Color>) {
    val c = Fluwy.c
    val (minV, maxV) = range(w)
    val n = w.labels.size
    var sel by remember(w) { mutableStateOf(n - 1) }
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.height(150.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(ValueFormat.compact(maxV, w.unit), fontSize = 10.sp, color = c.ink3)
            Text(ValueFormat.compact(minV, w.unit), fontSize = 10.sp, color = c.ink3)
        }
        Spacer(Modifier.width(6.dp))
        Canvas(Modifier.weight(1f).height(150.dp).pointerInput(w) {
            detectTapGestures { p -> if (n > 1) sel = ((p.x / size.width) * (n - 1) + 0.5f).toInt().coerceIn(0, n - 1) }
        }) {
            val pad = 8f
            val dx = if (n <= 1) 0f else (size.width - 2 * pad) / (n - 1)
            fun y(v: Double) = (size.height - pad - ((v - minV) / (maxV - minV) * (size.height - 2 * pad)).toFloat())
            drawLine(c.line, Offset(pad + dx * sel, 0f), Offset(pad + dx * sel, size.height), strokeWidth = 2f)
            w.series.forEachIndexed { si, s ->
                val path = Path()
                s.values.forEachIndexed { i, v -> val px = pad + dx * i; if (i == 0) path.moveTo(px, y(v)) else path.lineTo(px, y(v)) }
                drawPath(path, colors[si], style = Stroke(width = 4f))
                s.values.forEachIndexed { i, v -> drawCircle(colors[si], radius = if (i == sel) 8f else 4f, center = Offset(pad + dx * i, y(v))) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 40.dp)) {
        Text(ValueFormat.ellipsize(w.labels.firstOrNull().orEmpty()), Modifier.weight(1f), fontSize = 10.sp, color = c.ink3, maxLines = 1)
        if (n > 2) Text(ValueFormat.ellipsize(w.labels[n / 2]), Modifier.weight(1f), fontSize = 10.sp, color = c.ink3, textAlign = TextAlign.Center, maxLines = 1)
        if (n > 1) Text(ValueFormat.ellipsize(w.labels.last()), Modifier.weight(1f), fontSize = 10.sp, color = c.ink3, textAlign = TextAlign.End, maxLines = 1)
    }
    if (sel in 0 until n) Row(Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(c.surface2).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(w.labels[sel] + ": ", fontSize = 12.sp, color = c.ink2, fontWeight = FontWeight.Medium)
        Text(w.series.mapIndexed { si, s -> (if (w.series.size > 1) s.name + " " else "") + (s.values.getOrNull(sel)?.let { ValueFormat.format(it, w.unit) } ?: "—") }.joinToString(" · "),
            fontSize = 12.sp, color = c.ink)
    }
}

/** Pizza (rosca) com legenda: cor + rótulo + valor + percentual. */
@Composable
private fun PieChart(w: FluwyWidget.Chart, colors0: List<Color>) {
    val c = Fluwy.c
    val values = w.series[0].values
    val total = values.sum().takeIf { it > 0 } ?: 1.0
    val palette = listOf(c.accent, c.ok, c.warn, c.err, Color(0xFF5B8DEF), Color(0xFF9B6BDF), c.ink2, Color(0xFF3FB6A8))
    val colors = values.indices.map { if (it == 0 && w.series[0].color.isNotBlank()) colors0[0] else palette[it % palette.size] }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(120.dp)) {
            var start = -90f
            values.forEachIndexed { i, v ->
                val sweep = (v / total * 360).toFloat()
                drawArc(colors[i], start, sweep, useCenter = false, style = Stroke(width = 34f), topLeft = Offset(17f, 17f), size = Size(size.width - 34f, size.height - 34f))
                start += sweep
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            w.labels.forEachIndexed { i, l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(colors[i])); Spacer(Modifier.width(6.dp))
                    Text(ValueFormat.ellipsize(l, 14), fontSize = 12.sp, color = c.ink2, maxLines = 1)
                    Spacer(Modifier.width(6.dp))
                    Text(ValueFormat.compact(values[i], w.unit) + " (" + ValueFormat.format(values[i] / total * 100, "%", 1) + ")", fontSize = 12.sp, color = c.ink, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
