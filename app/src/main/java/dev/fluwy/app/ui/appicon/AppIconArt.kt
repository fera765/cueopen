package dev.fluwy.app.ui.appicon

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser

private val shapePaths = HashMap<IconShape, Path>()
private fun shapePath(s: IconShape): Path = shapePaths.getOrPut(s) { PathParser().parsePathString(s.path).toPath() }

/**
 * Desenha o ícone do catálogo (fundo + rosto, mesmo viewport 108 dos vetores do launcher).
 * [animated]: respira, balança de leve e pisca (uma transição infinita barata, só em draw).
 * [withBackground]=false desenha só o rosto (útil na splash, sobre o fundo do app).
 */
@Composable
fun AppIconArt(spec: AppIconSpec, modifier: Modifier = Modifier, animated: Boolean = true, withBackground: Boolean = true) {
    val t = rememberInfiniteTransition(label = "appIcon")
    val breatheA by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b")
    val swayA by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "s")
    // piscar: ciclo de 3,2 s, olho fechado só perto do fim
    val blinkA by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "k")
    Canvas(modifier) {
        val k = size.minDimension / 108f
        if (withBackground) {
            if (spec.gradient) drawRect(Brush.verticalGradient(listOf(Color(spec.bgTop), Color(spec.bgBottom))))
            else drawRect(Color(spec.bgTop))
        }
        val breathe = if (animated) breatheA else 0f
        val sway = if (animated) swayA else 0f
        val blinkPhase = if (animated) blinkA else 0f
        val blink = if (blinkPhase > .92f && blinkPhase < .98f) .15f else 1f
        withTransform({
            translate((size.width - 108f * k) / 2, (size.height - 108f * k) / 2)
            scale(k, k, Offset.Zero)
            rotate(sway * 3f, Offset(54f, 70f))
            val s = 1f + breathe * .04f
            scale(s, 2f - s, Offset(54f, 84f))
        }) { drawFace(spec, blink) }
    }
}

private fun DrawScope.drawFace(spec: AppIconSpec, blink: Float) {
    val ink = Color(spec.ink)
    val p = shapePath(spec.shape)
    if (spec.ink.isNeon()) drawPath(p, ink.copy(alpha = .35f), style = Stroke(10f, join = StrokeJoin.Round))
    drawPath(p, Color(spec.fill))
    drawPath(p, ink, style = Stroke(4f, join = StrokeJoin.Round))
    val line = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val chevron = Path().apply { moveTo(40f, 46f); lineTo(48f, 53f); lineTo(40f, 60f) }
    when (spec.face) {
        IconFace.PROMPT -> {
            drawPath(chevron, ink, style = line)
            if (blink == 1f) drawLine(ink, Offset(54f, 62f), Offset(68f, 62f), 5f, StrokeCap.Round)
        }
        IconFace.CURSOR -> {
            drawPath(chevron, ink, style = line)
            if (blink == 1f) drawRect(ink, Offset(54f, 48f), androidx.compose.ui.geometry.Size(10f, 14f))
        }
        IconFace.EYES -> {
            for (x in listOf(44f, 64f)) drawOval(ink, Offset(x - 4f, 50f - 4f * blink), androidx.compose.ui.geometry.Size(8f, 8f * blink))
            drawPath(Path().apply { moveTo(46f, 62f); quadraticTo(54f, 68f, 62f, 62f) }, ink, style = line)
        }
    }
}

/** Cores muito saturadas e claras no traço indicam estilo neon: ganha um brilho atrás do contorno. */
private fun Long.isNeon(): Boolean {
    val r = (this shr 16 and 0xFF).toInt(); val g = (this shr 8 and 0xFF).toInt(); val b = (this and 0xFF).toInt()
    return maxOf(r, g, b) > 200 && maxOf(r, g, b) - minOf(r, g, b) > 150
}
