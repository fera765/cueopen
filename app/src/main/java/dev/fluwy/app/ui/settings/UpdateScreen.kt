package dev.fluwy.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.ui.kit.KitButton
import dev.fluwy.app.ui.kit.KitGroup
import dev.fluwy.app.ui.kit.KitNote
import dev.fluwy.app.ui.SettingsPage
import dev.fluwy.app.update.AppUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configurações > Atualização. Envie um pacote .zip (formato fluwy-update/1) que atualiza prompts, skills, API Hub,
 * fluxos, conectores/MCP, agendamentos, ajustes e políticas da evolução — em runtime, sem APK e sem derrubar o
 * sandbox/terminal. O progresso aparece em tempo real e, no fim, o changelog do que mudou.
 */
@Composable
fun UpdateScreen(nav: NavController) = SettingsPage(nav, "Atualização") {
    val c = Fluwy.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val p by AppUpdate.progress.collectAsState()
    val running = p.phase == AppUpdate.Phase.EXTRACTING || p.phase == AppUpdate.Phase.APPLYING

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        AppUpdate.install(input, ctx.cacheDir)
                    } ?: error("não consegui abrir o arquivo")
                }
            }
        }
    }

    KitGroup {
        Text("Atualizar o aplicativo", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = c.ink)
        Spacer(Modifier.height(6.dp))
        Text("Envie um pacote .zip de atualização. Ele melhora as funcionalidades (prompts, skills, API Hub, fluxos, " +
            "conectores e MCP, agendamentos, ajustes e evolução) sem precisar baixar um APK novo — e sem perder o " +
            "sandbox nem a sessão do terminal.", fontSize = 13.sp, color = c.ink2)
        Spacer(Modifier.height(14.dp))
        KitButton(
            text = if (running) "Atualizando…" else "Selecionar pacote .zip",
            icon = Icons.Rounded.CloudUpload,
            modifier = Modifier.fillMaxWidth(),
        ) { if (!running) { AppUpdate.resetProgress(); pick.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) } }
    }

    if (p.phase != AppUpdate.Phase.IDLE) {
        Spacer(Modifier.height(16.dp))
        KitGroup {
            when (p.phase) {
                AppUpdate.Phase.DONE -> Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Icon(Icons.Rounded.CheckCircle, null, tint = c.ok)
                    Spacer(Modifier.width(8.dp))
                    Text("Atualizado com sucesso", fontWeight = FontWeight.SemiBold, color = c.ink)
                }
                AppUpdate.Phase.ERROR -> Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Icon(Icons.Rounded.ErrorOutline, null, tint = c.err)
                    Spacer(Modifier.width(8.dp))
                    Text("Falha na atualização", fontWeight = FontWeight.SemiBold, color = c.ink)
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(p.step.ifBlank { "Processando…" }, fontWeight = FontWeight.SemiBold, color = c.ink)
                }
            }
            p.manifest?.let { m ->
                Spacer(Modifier.height(4.dp))
                Text(listOfNotNull(m.name.ifBlank { null }, m.version.ifBlank { null }).joinToString(" · "), fontSize = 12.sp, color = c.ink3)
            }
            if (running && p.total > 0) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth(), color = c.accent)
                Spacer(Modifier.height(4.dp))
                Text("${p.done}/${p.total}", fontSize = 11.sp, color = c.ink3)
            }
            p.error?.let { Spacer(Modifier.height(6.dp)); Text(it, fontSize = 12.sp, color = c.err) }
        }

        if (p.log.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            KitGroup {
                Text("Andamento", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink)
                Spacer(Modifier.height(6.dp))
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    p.log.takeLast(200).forEach { Text(it, fontSize = 12.sp, color = c.ink2, fontFamily = FontFamily.Monospace) }
                }
            }
        }

        if (p.phase == AppUpdate.Phase.DONE) {
            Spacer(Modifier.height(12.dp))
            KitGroup {
                Text("O que mudou", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink)
                Spacer(Modifier.height(6.dp))
                if (p.changelog.isEmpty()) KitNote("O pacote não trouxe mudanças aplicáveis.")
                else p.changelog.forEach { Text("• $it", fontSize = 13.sp, color = c.ink2) }
            }
        }
    }
}
