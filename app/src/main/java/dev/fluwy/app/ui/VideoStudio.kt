package dev.fluwy.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.fluwy.app.ui.theme.Fluwy

/**
 * Hero do estúdio mostrado NA HOME quando o atalho de vídeo é aberto (antes de existir sessão). Deixa claro, já de
 * cara, que é o Fluwy Video — a página de vídeo aparece na hora, sem depender da 1ª mensagem. Tocar num exemplo
 * preenche o campo de mensagem (onPick); a sessão de vídeo nasce quando o usuário envia.
 */
@Composable
fun VideoHomeHero(onPick: (String) -> Unit) {
    val c = Fluwy.c
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Box(
            Modifier.size(96.dp).clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFFE11D48), Color(0xFF7C3AED)))),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Movie, null, tint = Color.White, modifier = Modifier.size(48.dp)) }
        Spacer(Modifier.height(16.dp))
        Text("Fluwy Video", fontWeight = FontWeight.Bold, fontSize = 26.sp, color = c.ink)
        Spacer(Modifier.height(6.dp))
        Text(
            "Descreva o vídeo — eu componho em HTML/GSAP e renderizo pelo browser.",
            fontSize = 13.sp, color = c.ink2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VIDEO_EXAMPLES.forEach { ex ->
                AssistChip(
                    onClick = { onPick(ex.prompt) },
                    label = { Text(ex.label, fontSize = 12.sp) },
                    colors = AssistChipDefaults.assistChipColors(labelColor = c.ink, containerColor = c.surface),
                )
            }
        }
    }
}

/** Exemplos aceitos no estúdio (rótulo curto + prompt enviado ao tocar). */
private data class VideoExample(val label: String, val prompt: String)

private val VIDEO_EXAMPLES = listOf(
    VideoExample("Site → vídeo 20s", "Transforme este site em um vídeo de 20 segundos: "),
    VideoExample("Título animado", "Crie um cartão de título animado com tipografia em movimento para: "),
    VideoExample("Legendas na locução", "Adicione legendas sincronizadas a esta locução: "),
    VideoExample("Reels 15s vertical", "Faça um vídeo vertical 9:16 de 15s para Reels a partir deste texto: "),
    VideoExample("Motion do logo", "Crie uma animação de motion graphics com o meu logo: "),
    VideoExample("Vídeo de produto", "Monte um vídeo promo de 30s do meu produto com estes dados: "),
)

/**
 * Splash animada e rápida do estúdio HyperFrames (overlay via Dialog). O chamador controla a duração: mostra ao abrir
 * o chat de vídeo e some sozinho após ~1,4s. Pulso suave no ícone + barra de progresso.
 */
@Composable
fun VideoStudioSplash(onDone: () -> Unit) {
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true)) {
        val t = rememberInfiniteTransition(label = "hf-splash")
        val pulse by t.animateFloat(0.92f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
        Box(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0B0B12), Color(0xFF1A1030)))),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(88.dp).scale(pulse).clip(RoundedCornerShape(26.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFFE11D48), Color(0xFF7C3AED)))),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Movie, null, tint = Color.White, modifier = Modifier.size(44.dp)) }
                Spacer(Modifier.height(18.dp))
                Text("Fluwy Video", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                Spacer(Modifier.height(4.dp))
                Text("Estúdio de vídeo", color = Color(0xCCFFFFFF), fontSize = 13.sp)
                Spacer(Modifier.height(22.dp))
                LinearProgressIndicator(Modifier.width(150.dp), color = Color(0xFFE11D48), trackColor = Color(0x33FFFFFF))
            }
        }
    }
}

/**
 * Cabeçalho do estúdio (painel que mistura o chat com o criador de vídeo): identidade + exemplos aceitos clicáveis.
 * Tocar num exemplo manda o prompt pronto pro agente, que então coleta o resto do briefing com ask_question.
 */
@Composable
fun VideoStudioHeader(sessionId: String, onExample: (String) -> Unit) {
    val c = Fluwy.c
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(width = 56.dp, height = 40.dp).clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFFE11D48), Color(0xFF7C3AED)))),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Movie, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Fluwy Video — estúdio HyperFrames", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Descreva o vídeo — eu componho em HTML/GSAP e renderizo.", fontSize = 12.sp, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VIDEO_EXAMPLES.forEach { ex ->
                AssistChip(
                    onClick = { onExample(ex.prompt) },
                    label = { Text(ex.label, fontSize = 12.sp) },
                    colors = AssistChipDefaults.assistChipColors(labelColor = c.ink, containerColor = c.surface),
                )
            }
        }
    }
}
