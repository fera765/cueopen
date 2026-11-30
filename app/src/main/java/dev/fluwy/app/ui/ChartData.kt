package dev.fluwy.app.ui

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/** Formatação de valores dos widgets (pt-BR): separador de milhar ".", decimal ",", unidade/sufixo. Puro (JVM). */
object ValueFormat {
    private fun plain(v: Double, decimals: Int): String {
        val bd = BigDecimal(v).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros()
        val s = if (bd.scale() < 0) bd.setScale(0).toPlainString() else bd.toPlainString()
        val neg = s.startsWith("-")
        val body = s.removePrefix("-")
        val int = body.substringBefore('.')
        val frac = body.substringAfter('.', "")
        val grouped = int.reversed().chunked(3).joinToString(".").reversed()
        return (if (neg) "-" else "") + grouped + (if (frac.isNotEmpty()) ",$frac" else "")
    }

    /** Valor completo: 1234.5 → "1.234,5"; com unidade: "%" e sufixos colam ("12,5%"), prefixos monetários vêm antes ("R$ 10"). */
    fun format(v: Double, unit: String = "", decimals: Int = 2): String = withUnit(plain(v, decimals), unit)

    /** Valor compacto para rótulos em barras: 1.250.000 → "1,3 mi"; 12.400 → "12,4 mil". */
    fun compact(v: Double, unit: String = ""): String {
        val a = abs(v)
        val txt = when {
            a >= 1e9 -> plain(v / 1e9, 1) + " bi"
            a >= 1e6 -> plain(v / 1e6, 1) + " mi"
            a >= 1e4 -> plain(v / 1e3, 1) + " mil"
            a >= 100 -> plain(v, 0)
            else -> plain(v, 1)
        }
        return withUnit(txt, unit)
    }

    private val prefixUnits = setOf("R$", "US$", "$", "€", "£")
    private fun withUnit(n: String, unit: String): String {
        val u = unit.trim()
        return when {
            u.isEmpty() -> n
            u in prefixUnits -> "$u $n"
            u == "%" || u == "x" || u == "°" -> n + u
            else -> "$n $u"
        }
    }

    /** Rótulo de categoria legível no celular: corta com reticências. */
    fun ellipsize(s: String, max: Int = 12): String = s.trim().let { if (it.length <= max) it else it.take(max - 1).trimEnd() + "…" }
}

/** Validação/normalização dos dados de gráfico. Erros voltam ao modelo como mensagem clara. */
object ChartValidation {
    val STYLES = setOf("bar", "hbar", "line", "pie")

    data class Result(val labels: List<String>, val series: List<FluwyWidget.Ser>, val style: String, val error: String)

    fun normalize(style0: String, labels0: List<String>, series0: List<FluwyWidget.Ser>): Result {
        val style = when (style0.lowercase()) { "column", "columns", "barras" -> "bar"; "horizontal", "barh" -> "hbar"; "linha", "area" -> "line"; "donut", "pizza", "rosca" -> "pie"; else -> style0.lowercase() }
            .let { if (it in STYLES) it else "bar" }
        val series = series0.filter { it.values.isNotEmpty() }
        if (series.isEmpty()) return Result(labels0, emptyList(), style, "")
        val n = series.maxOf { it.values.size }
        if (series.any { s -> s.values.any { !it.isFinite() } }) return Result(labels0, series, style, "valores não numéricos/infinitos em values")
        val bad = series.filter { it.values.size != n }
        if (bad.isNotEmpty()) return Result(labels0, series, style,
            "as séries têm quantidades diferentes de valores (${series.joinToString { "${it.name.ifBlank { "série" }}=${it.values.size}" }}); envie um valor por categoria em todas")
        if (labels0.isNotEmpty() && labels0.size != n) return Result(labels0, series, style,
            "labels tem ${labels0.size} itens mas cada série tem $n valores; envie um label por valor")
        if (style == "pie" && series.size > 1) return Result(labels0, series, style, "pie aceita 1 série só (use bar para várias)")
        if (style == "pie" && series[0].values.any { it < 0 }) return Result(labels0, series, style, "pie não aceita valores negativos")
        val labels = (0 until n).map { i -> labels0.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } ?: "Item ${i + 1}" }
        val named = series.mapIndexed { i, s -> if (s.name.isBlank() && series.size > 1) s.copy(name = "Série ${i + 1}") else s }
        return Result(labels, named, style, "")
    }

    /** Texto para leitores de tela: título + cada categoria com seus valores formatados. */
    fun describe(w: FluwyWidget.Chart): String = buildString {
        append("Gráfico"); if (w.title.isNotBlank()) append(": ").append(w.title)
        if (w.series.isEmpty()) { append(". Sem dados."); return@buildString }
        w.labels.forEachIndexed { i, l ->
            append(". ").append(l).append(": ")
            append(w.series.joinToString("; ") { s -> (if (s.name.isNotBlank() && w.series.size > 1) s.name + " " else "") + (s.values.getOrNull(i)?.let { ValueFormat.format(it, w.unit) } ?: "—") })
        }
        if (w.source.isNotBlank()) append(". Fonte: ").append(w.source)
    }
}
