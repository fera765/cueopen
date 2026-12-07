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
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.ui.appicon.AppIconArt
import dev.fluwy.app.ui.appicon.AppIconCatalog
import dev.fluwy.app.ui.theme.Fluwy
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Splash rápida (~650 ms): o ícone escolhido em Aparência (AppIconCatalog) entra com mola, animado
 * (respira/pisca), e o nome sobe; tudo some num fade com leve zoom. Sem bloqueio: o app já está carregando.
 */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val c = Fluwy.c
    val tiles = remember { Animatable(0f) }      // 0..1 montagem dos pixels
    val blob = remember { Animatable(0f) }       // escala da gota
    val word = remember { Animatable(0f) }       // nome
    val out = remember { Animatable(0f) }        // saída
    val spec = remember { AppIconCatalog.byId(FluwyApp.instance.store.state.value.settings.appIcon) }
    val accent = Color(spec.fill)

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
            // ícone ESCOLHIDO em Aparência (AppIconCatalog), animado; entra com mola e azulejo que se monta
            AppIconArt(spec, Modifier.size(128.dp).graphicsLayer {
                val k = blob.value; scaleX = k; scaleY = k; alpha = tiles.value.coerceIn(0f, 1f)
            }.clip(RoundedCornerShape(36.dp)))
            Spacer(Modifier.height(22.dp))
            Text("Fluwy", fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = c.ink,
                modifier = Modifier.graphicsLayer { alpha = word.value; translationY = (1f - word.value) * 18f })
            Text("seus agentes, no seu bolso", fontSize = 14.sp, color = c.ink3,
                modifier = Modifier.graphicsLayer { alpha = word.value * .9f; translationY = (1f - word.value) * 26f })
        }
    }
}
