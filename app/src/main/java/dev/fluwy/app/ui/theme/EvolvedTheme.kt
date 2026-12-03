package dev.fluwy.app.ui.theme

import androidx.compose.ui.graphics.Color
import dev.fluwy.app.evolution.Evolution
import dev.fluwy.app.evolution.EvolutionGuard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Tokens de tema da camada evolutiva (ui/theme.json) sobrepostos à paleta Fluwy. Inválido ou desligado → paleta original. */
object EvolvedTheme {
    data class Tokens(val colors: Map<String, Long> = emptyMap(), val fontScale: Float = 1f)

    fun tokens(dark: Boolean): Tokens {
        if (!Evolution.enabled) return Tokens()
        val raw = Evolution.repo?.read("ui/theme.json") ?: return Tokens()
        if (!EvolutionGuard.check("ui/theme.json", raw).ok) return Tokens()
        return parse(raw, dark)
    }

    fun parse(raw: String, dark: Boolean): Tokens = runCatching {
        val o = Json.parseToJsonElement(raw) as JsonObject
        val cs = (o[if (dark) "dark" else "light"] as? JsonObject)?.mapValues { (_, v) -> 0xFF000000L or (v as JsonPrimitive).content.removePrefix("#").toLong(16) }.orEmpty()
        Tokens(cs, ((o["fontScale"] as? JsonPrimitive)?.doubleOrNull ?: 1.0).toFloat().coerceIn(0.85f, 1.3f))
    }.getOrDefault(Tokens())

    fun apply(c: FluwyColors, t: Tokens): FluwyColors {
        if (t.colors.isEmpty()) return c
        fun k(n: String, d: Color) = t.colors[n]?.let { Color(it) } ?: d
        return c.copy(bg = k("bg", c.bg), surface = k("surface", c.surface), surface2 = k("surface2", c.surface2), line = k("line", c.line),
            ink = k("ink", c.ink), ink2 = k("ink2", c.ink2), ink3 = k("ink3", c.ink3), accent = k("accent", c.accent), accentSoft = k("accentSoft", c.accentSoft),
            ok = k("ok", c.ok), warn = k("warn", c.warn), err = k("err", c.err), bubble = k("bubble", c.bubble))
    }
}
