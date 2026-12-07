package dev.fluwy.app.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.evolution.Canary
import dev.fluwy.app.evolution.EvoCommit
import dev.fluwy.app.evolution.EvoMetric
import dev.fluwy.app.evolution.Evolution
import dev.fluwy.app.evolution.EvolutionBoot
import dev.fluwy.app.evolution.EvolutionExport
import dev.fluwy.app.ui.FluwyCard
import dev.fluwy.app.ui.FluwyTopBar
import dev.fluwy.app.ui.SectionLabel
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Configurações > Evolução: camada evolutiva local (gráficos, mudanças com diff, reverter, reset, exportar ZIP). */
@Composable
fun EvolutionScreen(nav: NavController) {
    val c = Fluwy.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { EvolutionBoot.start(ctx.applicationContext) }
    val version by Evolution.version.collectAsState()
    var metrics by remember { mutableStateOf(emptyList<EvoMetric>()) }
    var commits by remember { mutableStateOf(emptyList<EvoCommit>()) }
    var disabled by remember { mutableStateOf(emptyMap<String, String>()) }
    var series by remember { mutableStateOf(EvoSeries.SUCESSO) }
    var open by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf<Pair<String, String>?>(null) }
    var askReset by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        withContext(Dispatchers.IO) { Evolution.repo?.let { metrics = it.metrics(); commits = it.history().reversed(); disabled = it.state().disabled } }
    }
    val fmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val r = Evolution.repo ?: return@rememberLauncherForActivityResult
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { EvolutionExport.write(r, it, dev.fluwy.app.BuildConfig.VERSION_NAME, EvolutionBoot.extras(ctx)) } }
                    .onFailure { dev.fluwy.app.diag.ErrorLog.log("evolution", it, "exportar zip") }.isSuccess
            }
            Toast.makeText(ctx, if (ok) "Melhorias exportadas" else "Falha ao exportar", Toast.LENGTH_SHORT).show()
        }
    }
    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar("Evolução", { nav.popBackStack() }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Evolução local", fontWeight = FontWeight.SemiBold)
                        Text("Cada instalação evolui sozinha: o agente ajusta políticas de runtime do núcleo (ordem/uso de ferramentas, tempo/tentativas, modelo, compactação) e o tema, medindo falhas, chamadas repetidas e tokens por tarefa. Cada mudança entra em canário e é revertida se as métricas piorarem. Nunca altera prompts, ferramentas, cofre, confirmações, envios ou permissões.",
                            fontSize = 12.sp, color = c.ink2)
                    }
                    Switch(Evolution.enabled, { on -> scope.launch(Dispatchers.IO) { Evolution.setEnabled(on) } })
                }
            }
            item { GrowthCard(remember(metrics, version) { dev.fluwy.app.evolution.Maturity.report(metrics, Evolution.experience.all()) }) }
            item { SectionLabel("Métricas (${metrics.size} tarefas)") }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    EvoSeries.entries.forEach { s -> TextButton({ series = s }) { Text(s.label, fontSize = 12.sp, color = if (s == series) c.accent else c.ink2) } }
                }
            }
            item {
                FluwyCard(Modifier.fillMaxWidth()) {
                    EvolutionChart(metrics, commits, series)
                    val st = Canary.stats(metrics.takeLast(Canary.WINDOW))
                    Text("Últimas ${st.tasks}: sucesso ${(st.successRate * 100).toInt()}% · ${st.avgTokens.toInt()} tokens · ${(st.avgMs / 1000).toInt()} s · ${"%.1f".format(st.toolFailsPerTask)} falhas/tarefa · ${"%.1f".format(st.callsPerTask)} chamadas · ${"%.1f".format(st.repeatsPerTask)} repetidas",
                        fontSize = 12.sp, color = c.ink2, modifier = Modifier.padding(top = 6.dp))
                    Text("Linhas: verde promovida · laranja canário · vermelha revertida", fontSize = 11.sp, color = c.ink3)
                }
            }
            if (disabled.isNotEmpty()) {
                item { SectionLabel("Módulos desativados por erro") }
                items(disabled.toList()) { (p, why) -> Text("$p — $why", fontSize = 12.sp, color = c.err) }
            }
            item { SectionLabel("Mudanças (${commits.size})") }
            if (commits.isEmpty()) item { Text("Nenhuma mudança ainda.", fontSize = 13.sp, color = c.ink3) }
            items(commits, key = { it.id }) { k ->
                FluwyCard(Modifier.fillMaxWidth(), onClick = { open = if (open == k.id) null else k.id }) {
                    Text("${k.goal}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("${fmt.format(Date(k.ts))} · ${k.path} · ${k.status}" + (if (k.status == EvoCommit.CANARIO) " ${k.seen}/${k.canaryTasks}" else "") +
                        k.note.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), fontSize = 12.sp, color = c.ink2)
                    if (open == k.id) {
                        if (k.evidence.isNotBlank()) Text("Evidência: ${k.evidence}", fontSize = 12.sp, color = c.ink2)
                        k.baseline?.let { b -> Text("Antes: ${(b.successRate * 100).toInt()}% (${b.tasks})" + (k.result?.let { r -> " · depois: ${(r.successRate * 100).toInt()}% (${r.tasks})" } ?: ""), fontSize = 12.sp, color = c.ink2) }
                        DiffView(k.diff)
                        Row {
                            TextButton({ scope.launch(Dispatchers.IO) { code = k.path to (Evolution.repo?.read(k.path) ?: "(módulo removido — comportamento original)") } }) { Text("Ver código atual") }
                            if (k.status != EvoCommit.REVERTIDA && k.revertOf == null)
                                TextButton({ scope.launch(Dispatchers.IO) { Evolution.revert(k.id) } }) { Text("Reverter", color = c.err) }
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({ export.launch("fluwy-melhorias.zip") }) { Text("Exportar melhorias (.zip)") }
                    TextButton({ askReset = true }) { Text("Reset geral (voltar ao original)", color = c.err) }
                }
            }
        }
    }
    code?.let { (p, txt) ->
        AlertDialog({ code = null }, confirmButton = { TextButton({ code = null }) { Text("Fechar") } }, title = { Text(p) },
            text = { Text(txt, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.horizontalScroll(rememberScrollState())) })
    }
    if (askReset) AlertDialog({ askReset = false },
        confirmButton = { TextButton({ askReset = false; scope.launch(Dispatchers.IO) { Evolution.reset() } }) { Text("Apagar camada", color = c.err) } },
        dismissButton = { TextButton({ askReset = false }) { Text("Cancelar") } },
        title = { Text("Reset geral?") }, text = { Text("Apaga todos os módulos, o histórico e as métricas da evolução local. O app volta ao comportamento original. Exporte antes se quiser guardar.") })
}

/** Diff unificado colorido (verde +, vermelho −). */
@Composable
private fun DiffView(diff: String) {
    val c = Fluwy.c
    Column(Modifier.fillMaxWidth().background(c.surface2).padding(6.dp).horizontalScroll(rememberScrollState())) {
        diff.lines().take(200).forEach { l ->
            val col = when { l.startsWith("+++") || l.startsWith("---") -> c.ink3; l.startsWith("+") -> c.ok; l.startsWith("-") -> c.err; l.startsWith("@@") -> c.accent; else -> c.ink2 }
            Text(l, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = col)
        }
    }
}

/** Crescimento do agente: fase (de recém-nascido a adulto), nota de maturidade, curva de erros e autoavaliação. */
@Composable
private fun GrowthCard(r: dev.fluwy.app.evolution.Maturity.Report) {
    val c = Fluwy.c
    FluwyCard(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(r.stage.emoji, fontSize = 34.sp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(r.stage.label, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text(r.stage.hint, fontSize = 12.sp, color = c.ink2)
            }
            Text("${r.score}", fontWeight = FontWeight.Bold, fontSize = 22.sp, color = c.accent)
        }
        // Linha do tempo das fases: mostra onde ele está e quanto falta.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            dev.fluwy.app.evolution.Maturity.Stage.entries.forEach { st ->
                val reached = st.ordinal <= r.stage.ordinal
                Text(st.emoji, fontSize = 18.sp, color = if (reached) c.ink else c.ink3,
                    modifier = Modifier.then(if (reached) Modifier else Modifier.alpha(0.3f)))
            }
        }
        androidx.compose.material3.LinearProgressIndicator(progress = { r.score / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        Text("${r.tasks} tarefas vividas · ${r.learned} correções aprendidas" + (if (r.recallWins > 0) " · ${r.recallWins} erros evitados" else ""),
            fontSize = 12.sp, color = c.ink2)
        if (r.errorCurve.size >= 2) {
            Text("Erros por tarefa ao longo do tempo", fontSize = 12.sp, color = c.ink3, modifier = Modifier.padding(top = 8.dp))
            val maxV = (r.errorCurve.maxOrNull() ?: 1.0).coerceAtLeast(0.5)
            val line = c.accent
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(56.dp).padding(vertical = 4.dp)) {
                val step = size.width / (r.errorCurve.size - 1)
                val pts = r.errorCurve.mapIndexed { i, v -> androidx.compose.ui.geometry.Offset(i * step, size.height - (v / maxV).toFloat() * size.height) }
                pts.zipWithNext { a, b -> drawLine(line, a, b, strokeWidth = 4f) }
                pts.forEach { drawCircle(line, 5f, it) }
            }
        }
        Text("O que ele pensa de si", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        r.selfModel.forEach { Text("• $it", fontSize = 12.sp, color = c.ink2) }
        val diary = remember(r) { Evolution.experience.diary().takeLast(8).reversed() }
        if (diary.isNotEmpty()) {
            val df = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
            Text("Diário de aprendizado", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            diary.forEach { Text("${df.format(Date(it.ts))} · ${it.text}", fontSize = 12.sp, color = c.ink2) }
        }
    }
}

