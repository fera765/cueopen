package dev.fluwy.app.ui
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.AgentProfile
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Seção na sidebar: tocar abre o chat da seção e expande o time; segurar mostra limpar/reiniciar/excluir. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SectionRow(
    sec: dev.fluwy.app.data.Section, sessions: List<Session>, agents: List<AgentProfile>,
    onOpen: (String) -> Unit,
    /** null = fora do modo de seleção; true/false = marcada ou não. */
    selected: Boolean? = null,
    onToggleSelect: () -> Unit = {},
    onStartSelect: () -> Unit = {},
) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(sec.id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) } // "delete" | "restart" | "clear"
    var addAgent by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    if (addAgent) AddSkillToSectionDialog(sec) { addAgent = false }
    val chats = sessions.filter { it.sectionId == sec.id }
    val busy = chats.any { it.status == SessionStatus.RUNNING }
    val waiting = chats.any { it.status == SessionStatus.WAITING_USER }
    // Itens de LazyColumn empilham filhos como um Box: a linha e a lista do time precisam de uma Column.
    Column {
    Box {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable(
            onClick = { if (selected != null) onToggleSelect() else { expanded = true; onOpen(sec.sessionId) } },
            onLongClick = { if (selected != null) onToggleSelect() else menu = true },
        ).padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected != null) { SelectMark(selected); Spacer(Modifier.width(8.dp)) }
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Folder, null, Modifier.size(15.dp), tint = c.accent)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(sec.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(if (sec.archived) "Arquivada · ${sec.agentIds.size} skills" else if (!sec.configured) "Aguardando ativação" else "${sec.agentIds.size} skills · coordenador",
                    fontSize = 12.sp, color = c.ink3, maxLines = 1)
            }
            if (busy) PulsingDot(c.ok) else StatusDot(if (waiting) SessionStatus.WAITING_USER else SessionStatus.IDLE)
            if (selected == null) IconButton({ expanded = !expanded }, Modifier.size(32.dp)) {
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (expanded) "Recolher" else "Expandir", tint = c.ink3)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Abrir") }, leadingIcon = { Icon(Icons.Rounded.ChatBubbleOutline, null) }, onClick = { menu = false; onOpen(sec.sessionId) })
            DropdownMenuItem(text = { Text("Selecionar") }, leadingIcon = { Icon(Icons.Rounded.CheckCircleOutline, null) }, onClick = { menu = false; onStartSelect() })
            DropdownMenuItem(text = { Text("Limpar contexto") }, leadingIcon = { Icon(Icons.Rounded.CleaningServices, null) }, onClick = { menu = false; confirm = "clear" })
            DropdownMenuItem(text = { Text("Reiniciar") }, leadingIcon = { Icon(Icons.Rounded.RestartAlt, null) }, onClick = { menu = false; confirm = "restart" })
            DropdownMenuItem(text = { Text("Adicionar skill") }, leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) }, onClick = { menu = false; addAgent = true })
            if (sec.archived) DropdownMenuItem(text = { Text("Restaurar") }, leadingIcon = { Icon(Icons.Rounded.Unarchive, null) }, onClick = { menu = false; app.agent.restoreSection(sec.id) })
            else DropdownMenuItem(text = { Text("Arquivar") }, leadingIcon = { Icon(Icons.Rounded.Archive, null) }, onClick = { menu = false; app.agent.archiveSection(sec.id) })
            DropdownMenuItem(text = { Text("Duplicar") }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = { menu = false; app.agent.duplicateSection(sec.id) })
            DropdownMenuItem(text = { Text("Excluir seção", color = c.err) }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = c.err) }, onClick = { menu = false; confirm = "delete" })
        }
    }
    androidx.compose.animation.AnimatedVisibility(expanded && selected == null) {
        Column(Modifier.padding(start = 22.dp)) {
            app.store.generalAgent().let { coord ->
                val main = chats.firstOrNull { it.id == sec.sessionId }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpen(sec.sessionId) }
                    .padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    AgentFace(Color(coord.color), coord.face, 20.dp); Spacer(Modifier.width(8.dp))
                    Text("Coordenador", fontSize = 14.sp, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    if (main?.status == SessionStatus.RUNNING) PulsingDot(c.ok) else StatusDot(main?.status ?: SessionStatus.IDLE)
                }
            }
            val ordered = SidebarOrder.apply(sec.agentIds, sec.memberOrder)
            ReorderableColumn(ordered, onMove = { from, to ->
                // Só a ordem visual muda (memberOrder).
                app.store.upsertSection(sec.copy(memberOrder = SidebarOrder.move(ordered, from, to)))
            }) { id ->
                val skill = dev.fluwy.app.data.GeneralAgent.skillOf(id) ?: id
                val chat = chats.firstOrNull { it.agentId == id && it.id != sec.sessionId }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { if (chat != null) onOpen(chat.id) }
                    .padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    val av = dev.fluwy.app.agent.SkillAvatar.decode(sec.memberAvatars[skill]) ?: dev.fluwy.app.agent.SkillAvatar.preferred(skill)
                    AgentFace(Color(av.color), av.face, 20.dp); Spacer(Modifier.width(8.dp))
                    Text(skill, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (chat?.status == SessionStatus.RUNNING) PulsingDot(c.ok) else StatusDot(chat?.status ?: SessionStatus.IDLE)
                    IconButton({ removing = id }, Modifier.size(28.dp)) { Icon(Icons.Rounded.Close, "Remover $skill", Modifier.size(16.dp), tint = c.ink3) }
                }
            }
        }
    }
    }
    removing?.let { id ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Tirar a skill ${dev.fluwy.app.data.GeneralAgent.skillOf(id) ?: id} da seção?") },
            text = { Text("A skill continua na sua biblioteca; só deixa de fazer parte deste time.") },
            confirmButton = { TextButton({ app.agent.removeSkillFromSection(sec.id, id); removing = null }) { Text("Tirar da seção") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancelar") } })
    }
    confirm?.let { kind ->
        val (title, body, action) = when (kind) {
            "clear" -> Triple("Limpar contexto?", "Apaga TUDO da seção: conversa de todos os agentes, histórico, arquivos do workspace, terminais e dados seguros. O time fica parado esperando um novo pedido.", "Limpar")
            "restart" -> Triple("Reiniciar a seção?", "Apaga TUDO (conversa, histórico, workspace, terminais, dados seguros) e o coordenador recomeça do zero pelo pedido original. Skills e permissões continuam.", "Reiniciar")
            else -> Triple("Excluir a seção “${sec.name}”?", "Remove a seção e os chats dela. As skills continuam na sua biblioteca.", "Excluir")
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) }, text = { Text(body) },
            confirmButton = { TextButton({
                when (kind) {
                    "clear" -> app.agent.clearSectionContext(sec.id)
                    "restart" -> app.agent.restartSection(sec.id)
                    else -> {
                        app.deleteSection(sec.id)
                    }
                }
                confirm = null
            }) { Text(action, color = if (kind == "delete") c.err else c.accent) } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancelar") } },
        )
    }
}

/** Adicionar skill à seção: lista das skills ativas; um toque adiciona (o membro é o agente geral com a skill). */
@Composable
internal fun AddSkillToSectionDialog(sec: dev.fluwy.app.data.Section, onDone: () -> Unit) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    var query by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var aiDialog by remember { mutableStateOf(false) }
    val all by app.skills.skills.collectAsState()
    val shown = remember(all, sec, query) {
        all.filter { it.enabled && it.valid && dev.fluwy.app.data.GeneralAgent.memberId(it.name) !in sec.agentIds }
            .filter { query.isBlank() || it.name.contains(query, true) || it.description.contains(query, true) }
    }
    AlertDialog(onDismissRequest = onDone, title = { Text("Adicionar skill · ${sec.name}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                notice?.let { Text(it, fontSize = 12.sp, color = c.ok, modifier = Modifier.padding(bottom = 6.dp)) }
                OutlinedTextField(query, { query = it }, placeholder = { Text("Buscar skills") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    items(shown, key = { it.name }) { sk ->
                        AddAgentRow(sk.name, sk.description, { Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(22.dp), tint = c.accent) }) {
                            notice = app.agent.addSkillToSection(sec.id, sk.name)
                        }
                    }
                    if (shown.isEmpty()) item { Text("Nenhuma skill disponível.", fontSize = 13.sp, color = c.ink3) }
                }
            }
        },
        // Skill que não existe: o skill-creator cria no chat da seção e, se passar nos testes, ela entra no time.
        confirmButton = { TextButton({ aiDialog = true }) { Text("Criar com IA") } },
        dismissButton = { TextButton(onDone) { Text("Fechar") } })
    if (aiDialog) SkillCreatorDialog(initial = query, onDismiss = { aiDialog = false }) { req ->
        aiDialog = false
        val started = dev.fluwy.app.skills.creator.SkillCreatorRunner.start(sec.sessionId, req) { name -> app.agent.addSkillToSection(sec.id, name) }
        notice = if (started) "Criando a skill no chat da seção; ao passar nos testes ela entra no time." else "Já há um skill-creator em andamento nesta seção."
    }
}

@Composable
internal fun AddAgentRow(name: String, sub: String, face: @Composable () -> Unit, onAdd: () -> Unit) {
    val c = Fluwy.c
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onAdd).padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        face(); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.PersonAdd, "Adicionar", Modifier.size(18.dp), tint = c.accent)
    }
}
