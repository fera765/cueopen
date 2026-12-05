package dev.fluwy.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Splash rápida (~650 ms): os pixels do azulejo se montam do centro para fora, a gota do ícone entra com mola,
 * o ">_" pisca uma vez e o nome sobe; tudo some num fade com leve zoom. Sem bloqueio: o app já está carregando.
 */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val c = Fluwy.c
    val tiles = remember { Animatable(0f) }      // 0..1 montagem dos pixels
    val blob = remember { Animatable(0f) }       // escala da gota
    val word = remember { Animatable(0f) }       // nome
    val out = remember { Animatable(0f) }        // saída
    val accent = Color(0xFFFF6B3D)

    LaunchedEffect(Unit) {
        launch { tiles.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }
        launch { delay(90); blob.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 520f)) }
        launch { delay(200); word.animateTo(1f, tween(240, easing = LinearOutSlowInEasing)) }
        delay(520)
        out.animateTo(1f, tween(160, easing = FastOutLinearInEasing))
        onDone()
    }

    Box(Modifier.fillMaxSize().background(c.bg).graphicsLayer { alpha = 1f - out.value; val s = 1f + out.value * 0.06f; scaleX = s; scaleY = s },
        contentAlignment = Alignment.Center) {
        // brilho suave atrás do ícone
        Canvas(Modifier.size(320.dp)) {
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .22f * blob.value), Color.Transparent)), size.minDimension / 2)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(128.dp)) {
                val w = size.width
                val r = w * .30f
                // azulejo em pixels: cada célula aparece conforme a distância do centro
                val n = 12; val cell = w / n
                val ink = if (c.dark) Color(0xFF242322) else Color(0xFF151515)
                for (x in 0 until n) for (y in 0 until n) {
                    val cx = (x + .5f) * cell; val cy = (y + .5f) * cell
                    val inCorner = (cx < r || cx > w - r) && (cy < r || cy > w - r) &&
                        listOf(r to r, w - r to r, r to w - r, w - r to w - r).minOf { (ox, oy) -> (cx - ox) * (cx - ox) + (cy - oy) * (cy - oy) } > r * r
                    if (inCorner) continue
                    val d = kotlin.math.hypot((cx - w / 2).toDouble(), (cy - w / 2).toDouble()).toFloat() / (w * .72f)
                    val t = ((tiles.value - d * .7f) / .3f).coerceIn(0f, 1f)
                    if (t <= 0f) continue
                    val edge = minOf(x, y, n - 1 - x, n - 1 - y) <= 1 && (x + y) % 2 == 0
                    val col = if (edge) ink.copy(alpha = .78f) else ink
                    val s = cell * (.55f + .45f * t)
                    drawRect(col.copy(alpha = col.alpha * t), Offset(cx - s / 2, cy - s / 2), Size(s + .6f, s + .6f))
                }
                drawRoundRect(Color.Transparent, cornerRadius = CornerRadius(r, r))
                // gota do ícone com o prompt ">_"
                val k = blob.value
                if (k > 0f) {
                    val bw = w * .56f * k; val bh = w * .58f * k
                    val ox = w / 2; val oy = w / 2
                    val p = Path().apply {
                        moveTo(ox, oy - bh / 2)
                        cubicTo(ox + bw * .5f, oy - bh / 2, ox + bw / 2, oy - bh * .1f, ox + bw / 2, oy + bh * .05f)
                        cubicTo(ox + bw / 2, oy + bh * .38f, ox + bw * .28f, oy + bh / 2, ox, oy + bh / 2)
                        cubicTo(ox - bw * .28f, oy + bh / 2, ox - bw / 2, oy + bh * .38f, ox - bw / 2, oy + bh * .05f)
                        cubicTo(ox - bw / 2, oy - bh * .1f, ox - bw * .5f, oy - bh / 2, ox, oy - bh / 2)
                        close()
                    }
                    drawPath(p, accent)
                    val sw = w * .045f * k
                    val face = Color(0xFF151515)
                    drawPath(Path().apply {
                        moveTo(ox - bw * .26f, oy - bh * .10f); lineTo(ox - bw * .10f, oy + bh * .02f); lineTo(ox - bw * .26f, oy + bh * .14f)
                    }, face, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    val cursorOn = word.value < .5f || word.value >= 1f
                    if (cursorOn) drawLine(face, Offset(ox + bw * .0f, oy + bh * .20f), Offset(ox + bw * .24f, oy + bh * .20f), sw, StrokeCap.Round)
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("Fluwy", fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = c.ink,
                modifier = Modifier.graphicsLayer { alpha = word.value; translationY = (1f - word.value) * 18f })
            Text("seus agentes, no seu bolso", fontSize = 14.sp, color = c.ink3,
                modifier = Modifier.graphicsLayer { alpha = word.value * .9f; translationY = (1f - word.value) * 26f })
        }
    }
}
