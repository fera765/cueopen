package dev.fluwy.app.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import dev.fluwy.app.evolution.Evolution
import dev.fluwy.app.evolution.EvolutionGuard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Formas/espaçamentos da camada evolutiva: `radius`/`spacing` de ui/theme.json e variantes por componente de
 * ui/components.json (`card`, `chip`, `input`, `button` com `radius`/`padding`/`height`). Valores em dp; null = padrão
 * do app (chip/botão em cápsula). Inválido ou desligado → padrão. Puro na leitura (parse testável na JVM).
 */
data class EvolvedShapes(
    val cardRadius: Float = 20f, val cardPadding: Float = 16f,
    val chipRadius: Float? = null, val chipPaddingH: Float = 14f, val chipPaddingV: Float = 8f,
    val inputRadius: Float = 16f,
    val buttonRadius: Float? = null, val buttonHeight: Float = 48f,
) {
    companion object {
        fun load(): EvolvedShapes {
            if (!Evolution.enabled) return EvolvedShapes()
            val r = Evolution.repo ?: return EvolvedShapes()
            val theme = r.read("ui/theme.json")?.takeIf { EvolutionGuard.check("ui/theme.json", it).ok }
            val comps = r.read("ui/components.json")?.takeIf { EvolutionGuard.check("ui/components.json", it).ok }
            return parse(theme, comps)
        }

        fun parse(theme: String?, components: String?): EvolvedShapes = runCatching {
            fun obj(s: String?) = s?.let { Json.parseToJsonElement(it) as? JsonObject }
            fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull?.toFloat()
            val t = obj(theme); val c = obj(components)
            val radius = t?.n("radius"); val spacing = t?.n("spacing")
            fun comp(name: String) = c?.get(name) as? JsonObject
            val d = EvolvedShapes()
            EvolvedShapes(
                cardRadius = comp("card")?.n("radius") ?: radius ?: d.cardRadius,
                cardPadding = comp("card")?.n("padding") ?: spacing ?: d.cardPadding,
                chipRadius = comp("chip")?.n("radius"),
                chipPaddingH = comp("chip")?.n("padding") ?: spacing?.let { it * 14f / 16f } ?: d.chipPaddingH,
                chipPaddingV = (comp("chip")?.n("padding") ?: spacing)?.let { it / 2f } ?: d.chipPaddingV,
                inputRadius = comp("input")?.n("radius") ?: radius?.let { it * 0.8f } ?: d.inputRadius,
                buttonRadius = comp("button")?.n("radius"),
                buttonHeight = comp("button")?.n("height") ?: d.buttonHeight,
            )
        }.getOrDefault(EvolvedShapes())
    }
}

val LocalEvolvedShapes = staticCompositionLocalOf { EvolvedShapes() }
