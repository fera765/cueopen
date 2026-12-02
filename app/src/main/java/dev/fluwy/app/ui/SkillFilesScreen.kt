package dev.fluwy.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.skills.SkillFiles
import dev.fluwy.app.skills.creator.SkillEditRunner
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Gerenciador de arquivos de uma skill: árvore, criar arquivo/pasta, renomear, apagar (com confirmação), editar e exportar. */
@Composable
fun SkillFilesScreen(nav: NavController, name: String) {
    val repo = FluwyApp.instance.skills
    val skills by repo.skills.collectAsState()
    val pkg = skills.firstOrNull { it.name == name }
    val c = Fluwy.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val nodes = remember(pkg, tick) { pkg?.let { SkillFiles.tree(it.dir) }.orEmpty() }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    var dialog by remember { mutableStateOf<Pair<String, String>?>(null) } // (tipo, caminho): newFile | newFolder | rename
    var deleting by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && pkg != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(SkillFiles.zip(pkg.dir)) }; "Skill exportada." }
                    .getOrElse { e -> dev.fluwy.app.diag.ErrorLog.log("skill", "Exportar .zip falhou: ${e.message}"); "Falha ao exportar: ${e.message}" }
            }
        }
    }
    fun after(r: Result<*>) { r.exceptionOrNull()?.let { message = it.message }; repo.refresh(); tick++ }

    Scaffold(containerColor = c.bg, topBar = {
        FluwyTopBar(name, { nav.popBackStack() }) {
            IconButton({ SkillEditRunner.openChat(name)?.let { nav.navigate("chat/${android.net.Uri.encode(it)}") } }) {
                Icon(Icons.Rounded.AutoAwesome, "Editar com IA", tint = c.ink2)
            }
            IconButton({ export.launch("$name.skill") }) { Icon(Icons.Rounded.IosShare, "Exportar .skill", tint = c.ink2) }
        }
    }) { pad ->
        if (pkg == null) { Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text("Skill não encontrada.", color = c.ink3) }; return@Scaffold }
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp)) {
            item {
                Text(if (pkg.valid) pkg.description else "Inválida: " + pkg.errors.joinToString(" "), fontSize = 13.sp,
                    color = if (pkg.valid) c.ink2 else c.err, modifier = Modifier.padding(4.dp))
                Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ dialog = "newFile" to "" }) { Icon(Icons.Rounded.NoteAdd, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Arquivo") }
                    OutlinedButton({ dialog = "newFolder" to "" }) { Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Pasta") }
                }
            }
            val visible = nodes.filter { n -> collapsed.none { n.path.startsWith("$it/") } }
            items(visible, key = { it.path }) { n ->
                var menu by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clickable {
                    if (n.isDir) collapsed = if (n.path in collapsed) collapsed - n.path else collapsed + n.path
                    else nav.navigate("skilledit/$name?path=" + android.net.Uri.encode(n.path))
                }.padding(start = (8 + n.depth * 18).dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (n.isDir) (if (n.path in collapsed) Icons.Rounded.Folder else Icons.Rounded.FolderOpen) else Icons.Rounded.Description, null,
                        Modifier.size(18.dp), tint = if (n.isDir) c.accent else c.ink2)
                    Spacer(Modifier.width(8.dp))
                    Text(n.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    if (!n.isDir) Text(sizeLabel(n.size), fontSize = 11.sp, color = c.ink3)
                    Box {
                        IconButton({ menu = true }, Modifier.size(32.dp)) { Icon(Icons.Rounded.MoreVert, "Ações", Modifier.size(18.dp), tint = c.ink3) }
                        DropdownMenu(menu, { menu = false }) {
                            if (n.isDir) {
                                DropdownMenuItem({ Text("Novo arquivo aqui") }, { menu = false; dialog = "newFile" to n.path })
                                DropdownMenuItem({ Text("Nova pasta aqui") }, { menu = false; dialog = "newFolder" to n.path })
                            }
                            DropdownMenuItem({ Text("Renomear") }, { menu = false; dialog = "rename" to n.path })
                            DropdownMenuItem({ Text("Apagar", color = c.err) }, { menu = false; deleting = n.path })
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(40.dp)) }
        }
    }
    dialog?.let { (kind, path) ->
        var value by remember(kind, path) { mutableStateOf(if (kind == "rename") path.substringAfterLast('/') else "") }
        AlertDialog(onDismissRequest = { dialog = null },
            title = { Text(when (kind) { "newFile" -> "Novo arquivo"; "newFolder" -> "Nova pasta"; else -> "Renomear" }) },
            text = { OutlinedTextField(value, { value = it }, singleLine = true, placeholder = { Text(if (kind == "newFolder") "conhecimento" else "script.py") }) },
            confirmButton = { TextButton({
                val dir = pkg?.dir ?: return@TextButton
                after(when (kind) {
                    "newFile" -> SkillFiles.createFile(dir, path, value)
                    "newFolder" -> SkillFiles.createFolder(dir, path, value)
                    else -> SkillFiles.rename(dir, path, value)
                })
                dialog = null
            }) { Text("OK") } },
            dismissButton = { TextButton({ dialog = null }) { Text("Cancelar") } })
    }
    deleting?.let { path ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Apagar $path?") },
            text = { Text("O item será apagado da skill. Pastas são apagadas com todo o conteúdo.") },
            confirmButton = { TextButton({ pkg?.let { after(SkillFiles.delete(it.dir, path)) }; deleting = null }) { Text("Apagar", color = c.err) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancelar") } })
    }
    message?.let { m ->
        AlertDialog(onDismissRequest = { message = null }, text = { Text(m) }, confirmButton = { TextButton({ message = null }) { Text("OK") } })
    }
}

private fun sizeLabel(b: Long) = when { b < 1024 -> "$b B"; b < 1024 * 1024 -> "${b / 1024} KB"; else -> "${b / (1024 * 1024)} MB" }
