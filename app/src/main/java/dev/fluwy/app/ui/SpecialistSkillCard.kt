package dev.fluwy.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.fluwy.app.agent.SkillAvatar
import dev.fluwy.app.agent.SpecialistScope
import dev.fluwy.app.ui.theme.Fluwy

/**
 * Cartão fixo no topo do chat de um especialista do exército: "Skill carregada: <nome>" com avatar, descrição e os
 * arquivos da skill (SKILL.md, conhecimento/, assets/, scripts/). Tocar abre a skill na tela Skills.
 */
@Composable
fun SpecialistSkillCard(skill: String, onOpen: () -> Unit) {
    val c = Fluwy.c
    val pkg = remember(skill) { runCatching { dev.fluwy.app.FluwyApp.instance.skills.find(skill) }.getOrNull() }
    val files = remember(pkg) { pkg?.let { SpecialistScope.orderedFiles(it.files()) }.orEmpty() }
    val av = remember(skill, pkg) { SkillAvatar.preferred(skill, pkg?.description.orEmpty()) }
    FluwyCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedAgentFace(Color(av.color), av.face, 28.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Skill carregada: $skill", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, color = c.ink)
                Text(pkg?.description ?: "Skill indisponível", maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = c.ink2)
            }
        }
        if (files.isNotEmpty()) Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            files.take(8).forEach { Text("• $it", style = MaterialTheme.typography.labelSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (files.size > 8) Text("+${files.size - 8} arquivo(s)", style = MaterialTheme.typography.labelSmall, color = c.ink3)
        }
    }
}
