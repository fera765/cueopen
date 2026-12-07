package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.ui.theme.Fluwy

/** "Membros da sessão" (estilo info de grupo): seção no topo, coordenador e especialistas; tocar abre o chat do membro. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SectionMembersScreen(nav: NavController, sectionId: String) {
    val app = FluwyApp.instance
    val c = Fluwy.c
    val st by app.store.state.collectAsStateWithLifecycle()
    val sec = st.sections.firstOrNull { it.id == sectionId } ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    val chats = st.sessions.filter { it.sectionId == sec.id }
    val open: (String) -> Unit = { id ->
        nav.navigate("chat/$id") { popUpTo("members/$sectionId") { inclusive = true }; launchSingleTop = true }
    }
    Scaffold(containerColor = c.bg, topBar = {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg),
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar") } },
            title = { Text("Membros da sessão") },
        )
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item(key = "header") {
                Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(84.dp).clip(CircleShape).background(c.ink3.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Folder, null, Modifier.size(44.dp), tint = c.ink)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(sec.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = c.ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp))
                    Text(sectionMembersLabel(sec), style = MaterialTheme.typography.bodyMedium, color = c.ink3)
                    if (sec.description.isNotBlank()) Text(sec.description, style = MaterialTheme.typography.bodySmall, color = c.ink3,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
                }
                HorizontalDivider(color = c.ink3.copy(alpha = 0.2f))
                Text(sectionMembersLabel(sec), style = MaterialTheme.typography.labelLarge, color = c.ink3,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
            }
            item(key = "coord") {
                val coord = app.store.generalAgent()
                val main = chats.firstOrNull { it.id == sec.sessionId } ?: st.sessions.firstOrNull { it.id == sec.sessionId }
                MemberRow(
                    face = { AgentFace(Color(coord.color), coord.face, 44.dp) },
                    name = coord.name.ifBlank { "Coordenador" }, sub = "Coordena o time da sessão",
                    badge = "Coordenador", status = main?.status,
                ) { open(sec.sessionId) }
            }
            val ordered = SidebarOrder.apply(sec.agentIds, sec.memberOrder)
            items(ordered, key = { it }) { id ->
                val skill = dev.fluwy.app.data.GeneralAgent.skillOf(id) ?: id
                val chat = chats.firstOrNull { it.agentId == id && it.id != sec.sessionId }
                val desc = remember(skill) { runCatching { app.skills.find(skill)?.description }.getOrNull().orEmpty() }
                val av = remember(skill, sec.memberAvatars[skill]) {
                    dev.fluwy.app.agent.SkillAvatar.decode(sec.memberAvatars[skill]) ?: dev.fluwy.app.agent.SkillAvatar.preferred(skill, desc)
                }
                MemberRow(
                    face = { AgentFace(Color(av.color), av.face, 44.dp) },
                    name = skill, sub = desc.ifBlank { "Especialista" }, badge = null, status = chat?.status,
                ) { if (chat != null) open(chat.id) }
            }
        }
    }
}

@Composable
private fun MemberRow(face: @Composable () -> Unit, name: String, sub: String, badge: String?, status: SessionStatus?, onClick: () -> Unit) {
    val c = Fluwy.c
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        face()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (status == SessionStatus.RUNNING) "Trabalhando…" else sub, style = MaterialTheme.typography.bodySmall,
                color = if (status == SessionStatus.RUNNING) c.ok else c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (badge != null) {
            Text(badge, style = MaterialTheme.typography.labelSmall, color = c.ok,
                modifier = Modifier.padding(end = 8.dp).clip(CircleShape).background(c.ok.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 3.dp))
        }
        if (status == SessionStatus.RUNNING) PulsingDot(c.ok) else StatusDot(status ?: SessionStatus.IDLE)
    }
}
