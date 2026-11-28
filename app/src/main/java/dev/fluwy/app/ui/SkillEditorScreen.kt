package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.skills.SkillDraft
import dev.fluwy.app.skills.SkillFiles
import dev.fluwy.app.skills.SkillPackage
import dev.fluwy.app.ui.code.CodeEditor
import dev.fluwy.app.ui.theme.Fluwy

/**
 * Editor de arquivo de skill. Com [name] nulo é "Nova skill": abre o SKILL.md modelo e, ao salvar, valida o
 * frontmatter e cria a pasta. Ao salvar o SKILL.md de uma skill existente, o nome precisa continuar igual ao da pasta.
 */
@Composable
fun SkillEditorScreen(nav: NavController, name: String?, path: String?) {
    val repo = FluwyApp.instance.skills
    val c = Fluwy.c
    var wrap by remember { mutableStateOf(true) }
    val isNew = name == null
    val file = if (isNew) SkillPackage.SKILL_MD else path.orEmpty()
    val pkg = name?.let { repo.find(it) }
    val loaded = remember(name, path) {
        if (isNew) Result.success(SkillDraft.TEMPLATE) else pkg?.let { SkillFiles.read(it.dir, file) } ?: Result.failure(IllegalStateException("Skill não encontrada."))
    }
    var text by remember(loaded) { mutableStateOf(loaded.getOrDefault("")) }
    var saved by remember(loaded) { mutableStateOf(loaded.getOrDefault("")) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmExit by remember { mutableStateOf(false) }
    val dirty = text != saved
    fun back() { if (dirty) confirmExit = true else nav.popBackStack() }

    fun save() {
        if (isNew) {
            when (val r = repo.createFromEditor(text)) {
                is SkillDraft.Result.Ok -> { nav.popBackStack(); nav.navigate("skill/${r.name}") }
                is SkillDraft.Result.Failed -> errors = r.errors
            }
            return
        }
        val p = pkg ?: return
        if (file == SkillPackage.SKILL_MD) SkillDraft.checkEdit(p.name, text).takeIf { it.isNotEmpty() }?.let { errors = it; return }
        SkillFiles.write(p.dir, file, text).onSuccess { saved = text; errors = emptyList(); repo.refresh() }
            .onFailure { errors = listOf(it.message ?: "Falha ao salvar.") }
    }

    Scaffold(containerColor = c.bg, topBar = {
        FluwyTopBar(if (isNew) "Nova skill" else (if (dirty) "• " else "") + file.substringAfterLast('/'), { back() }) {
            IconButton({ wrap = !wrap }) { Icon(Icons.AutoMirrored.Rounded.WrapText, if (wrap) "Desligar quebra de linha" else "Ligar quebra de linha", tint = if (wrap) c.accent else c.ink3) }
            IconButton({ save() }, enabled = isNew || dirty) { Icon(Icons.Rounded.Save, "Salvar", tint = if (isNew || dirty) c.accent else c.ink3) }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            loaded.exceptionOrNull()?.let { Text(it.message ?: "Erro ao abrir.", color = c.err, modifier = Modifier.padding(12.dp)) }
            if (isNew) Text("Escreva o SKILL.md. O 'name' vira o nome da pasta; ao salvar, o frontmatter é validado e a skill é criada com scripts/ e conhecimento/.",
                fontSize = 12.sp, color = c.ink2, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            errors.forEach { Text("• $it", fontSize = 12.sp, color = c.err, modifier = Modifier.padding(horizontal = 12.dp)) }
            if (loaded.isSuccess) CodeEditor(text, { text = it; errors = emptyList() }, file, Modifier.weight(1f).fillMaxWidth(), softWrap = wrap)
        }
    }
    if (confirmExit) AlertDialog(onDismissRequest = { confirmExit = false }, title = { Text("Descartar alterações?") },
        text = { Text("Há alterações não salvas neste arquivo.") },
        confirmButton = { TextButton({ confirmExit = false; nav.popBackStack() }) { Text("Descartar", color = c.err) } },
        dismissButton = { TextButton({ confirmExit = false }) { Text("Continuar editando") } })
    androidx.activity.compose.BackHandler(enabled = dirty) { confirmExit = true }
}
