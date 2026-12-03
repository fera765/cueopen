package dev.fluwy.app.ui.settings

import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.learning.SkillRanker
import dev.fluwy.app.agent.learning.TaskLesson
import dev.fluwy.app.agent.learning.ToolReliability
import dev.fluwy.app.agent.learning.ToolStat
import dev.fluwy.app.ui.FluwyCard
import dev.fluwy.app.ui.FluwyTopBar
import dev.fluwy.app.ui.SectionLabel
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Configurações > Agente > Aprendizado: lições aprendidas (ver/apagar) e métricas de ferramentas e skills. */
@Composable
fun AgentLearningScreen(nav: NavController) {
    val c = Fluwy.c
    val learning = remember { FluwyApp.instance.agent.learning }
    var reload by remember { mutableIntStateOf(0) }
    var lessons by remember { mutableStateOf(emptyList<TaskLesson>()) }
    var stats by remember { mutableStateOf(emptyMap<String, ToolStat>()) }
    var tunes by remember { mutableStateOf(emptyList<dev.fluwy.app.agent.learning.TuneAdjust>()) }
    LaunchedEffect(reload) { withContext(Dispatchers.IO) { lessons = learning.allLessons(); stats = learning.stats(); tunes = learning.tuneLog().reversed() } }
    val tools = stats.filter { (k, _) -> '|' !in k && !k.startsWith("skill:") }.toList().sortedByDescending { it.second.total }.take(15)
    val skills = stats.filter { (k, _) -> k.startsWith("skill:") }.toList().sortedByDescending { it.second.total }
    val weak = ToolReliability.unreliable(stats)
    fun pct(s: ToolStat) = "${(s.ok * 100) / s.total.coerceAtLeast(1)}%"
    fun kinds(s: ToolStat) = s.kinds.entries.sortedByDescending { it.value }.take(3).joinToString { "${it.key} ${it.value}" }
    Scaffold(containerColor = c.bg, topBar = {
        FluwyTopBar("Aprendizado do agente", { nav.popBackStack() }) {
            TextButton({ learning.resetMetrics(); reload++ }) { Text("Zerar métricas") }
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("O agente reflete ao fim de cada tarefa e guarda lições curtas em /memories/lições. Até 3 lições parecidas entram no início de novas tarefas; 👍/👎 sobe ou derruba as lições usadas. Lições nunca relaxam confirmações, cofre ou ações externas.",
                    fontSize = 12.sp, color = c.ink2, modifier = Modifier.padding(top = 8.dp))
            }
            item { dev.fluwy.app.ui.SettingsLink(androidx.compose.material.icons.Icons.Rounded.AutoGraph, "Evolução local", "Gráficos, mudanças, reverter, reset e exportar") { nav.navigate("settings/evolution") } }
            item { SectionLabel("Ajustes automáticos (${tunes.size})") }
            item { Text("Parâmetros (ordem de ferramentas, ranking de skills, tempo e tentativas de Web APIs de leitura, modelo por tipo de tarefa entre os seus, intervalo de webhooks). Cada ajuste é avaliado: se a taxa de sucesso piorar, desliga sozinho. Nunca muda confirmações, cofre, envios ou limites anti-spam.", fontSize = 12.sp, color = c.ink2) }
            items(tunes, key = { "a" + it.id }) { a ->
                FluwyCard(Modifier.fillMaxWidth()) {
                    Text("${a.key} · ${a.status}", fontSize = 11.sp, color = if (a.status == "desligado") c.warn else c.ink2)
                    Text("${a.before} → ${a.after}", fontSize = 13.sp, color = c.ink, fontWeight = FontWeight.Medium)
                    Text("Motivo: ${a.reason}", fontSize = 12.sp, color = c.ink2)
                    if (a.status == "ativo" || a.status == "mantido") Row { TextButton({ learning.revertTune(a.id); reload++ }) { Text("Reverter") } }
                }
            }
            item { SectionLabel("Lições aprendidas (${lessons.size})") }
            if (lessons.isEmpty()) item { Text("Nenhuma lição ainda.", color = c.ink2, fontSize = 13.sp) }
            items(lessons, key = { it.type + it.fix }) { l ->
                FluwyCard(Modifier.fillMaxWidth()) {
                    Text("${l.type} · usada ${l.hits}× · saldo ${if (l.score >= 0) "+" else ""}${l.score}", fontSize = 11.sp, color = c.ink2)
                    Text(l.fix, fontSize = 13.sp, color = c.ink, fontWeight = FontWeight.Medium)
                    if (l.failed.isNotBlank()) Text("Falhou: ${l.failed}", fontSize = 12.sp, color = c.ink2)
                    if (l.worked.isNotBlank()) Text("Funcionou: ${l.worked}", fontSize = 12.sp, color = c.ink2)
                    Row { TextButton({ learning.deleteLesson(l); reload++ }) { Text("Apagar") } }
                }
            }
            if (weak.isNotEmpty()) {
                item { SectionLabel("Ferramentas com falha recorrente") }
                items(weak, key = { "w" + it.first }) { (name, s) ->
                    FluwyCard(Modifier.fillMaxWidth()) {
                        Text("$name · ${pct(s)} de ${s.total}", fontSize = 13.sp, color = c.warn, fontWeight = FontWeight.Medium)
                        Text("Erros: ${kinds(s)}" + if (s.badArgs.isNotEmpty()) " · args que falharam: ${s.badArgs.joinToString(" / ")}" else "", fontSize = 12.sp, color = c.ink2)
                    }
                }
            }
            item { SectionLabel("Ferramentas mais usadas") }
            if (tools.isEmpty()) item { Text("Sem chamadas registradas.", color = c.ink2, fontSize = 13.sp) }
            items(tools, key = { "t" + it.first }) { (name, s) ->
                Text("$name · ${pct(s)} ok de ${s.total}" + if (s.fail > 0) " · ${kinds(s)}" else "", fontSize = 12.sp, color = c.ink)
            }
            if (skills.isNotEmpty()) {
                item { SectionLabel("Skills") }
                items(skills, key = { it.first }) { (name, s) ->
                    val review = SkillRanker.needsReview(s)
                    Text(name.removePrefix("skill:") + " · ${pct(s)} de ${s.total}" + if (review) " · revisar (falha repetida)" else "",
                        fontSize = 12.sp, color = if (review) c.warn else c.ink)
                }
            }
        }
    }
}
