package dev.fluwy.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.skills.SkillCatalog
import dev.fluwy.app.skills.SkillZipImporter
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Biblioteca de skills: ativar/desativar, apagar, importar .zip, criar pelo editor e abrir o gerenciador de arquivos. */
@Composable
fun SkillsScreen(nav: NavController) {
    val repo = FluwyApp.instance.skills
    val skills by repo.skills.collectAsStateWithLifecycle()
    val c = Fluwy.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    var aiDialog by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    // Conteúdo dos SKILL.md para a busca (lido fora da thread principal, recarregado quando a lista muda).
    val contents by produceState(emptyMap<String, String>(), skills) {
        value = withContext(Dispatchers.IO) { skills.associate { it.name to runCatching { it.skillMd.readText().take(40_000) }.getOrDefault("") } }
    }
    // Skills "de sessão" (criadas dentro de um chat) não aparecem aqui; só na opção "Skills" do menu do chat.
    val appSkills = remember(skills) { skills.filter { !it.sessionScoped } }
    val categories = remember(appSkills) { SkillCatalog.presentCategories(appSkills) }
    val sections = remember(appSkills, query, category, contents) { SkillCatalog.sections(appSkills, query, category) { contents[it.name] } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            report = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(64 * 1024); var n: Int
                        while (input.read(chunk).also { n = it } > 0) {
                            buf.write(chunk, 0, n)
                            if (buf.size() > SkillZipImporter.MAX_ZIP_BYTES) break
                        }
                        buf.toByteArray()
                    } ?: error("não consegui abrir o arquivo")
                    SkillZipImporter.report(repo.importZip(bytes))
                }.getOrElse { e ->
                    dev.fluwy.app.diag.ErrorLog.log("skill", "Importação de .zip falhou: ${e.message}")
                    "Não foi possível importar a skill: ${e.message}"
                }
            }
        }
    }
    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar("Skills", { nav.popBackStack() }) },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SmallFloatingActionButton(onClick = { pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) },
                    containerColor = c.surface2, contentColor = c.ink) { Icon(Icons.Rounded.FileUpload, "Importar .skill ou .zip") }
                ExtendedFloatingActionButton(onClick = { aiDialog = true }, containerColor = c.surface2, contentColor = c.ink, shape = CircleShape,
                    icon = { Icon(Icons.Rounded.AutoAwesome, null) }, text = { Text("Criar com IA") })
                ExtendedFloatingActionButton(onClick = { nav.navigate("skillnew") },
                    containerColor = c.ink, contentColor = c.bg, shape = CircleShape,
                    icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Nova skill") })
            }
        }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Cada skill é uma pasta com SKILL.md, referências e scripts. O agente vê só o nome e a descrição das ativas e carrega o resto quando precisa.",
                    fontSize = 13.sp, color = c.ink2)
            }
            item { FluwyField(query, { query = it }, "Buscar por nome, descrição ou conteúdo", Modifier.fillMaxWidth()) }
            if (categories.size > 1) item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(category == null, { category = null }, label = { Text("Todas", fontSize = 12.sp) })
                    categories.forEach { cat -> FilterChip(category == cat, { category = if (category == cat) null else cat }, label = { Text(cat, fontSize = 12.sp) }) }
                }
            }
            if (sections.isEmpty()) item { Text("Nenhuma skill encontrada.", fontSize = 13.sp, color = c.ink3) }
            sections.forEach { sec ->
            item(key = "__sec_" + sec.title) { SectionLabel("${sec.title} (${sec.items.size})") }
            items(sec.items, key = { it.name }) { s ->
                // Kit: linha compacta (azulejo + nome + estado + chave); ações raras no menu ⋮.
                var menu by remember(s.name) { mutableStateOf(false) }
                Box(Modifier.padding(bottom = 2.dp).clip(RoundedCornerShape(18.dp))) {
                    dev.fluwy.app.ui.kit.KitRow(
                        s.name + if (s.builtIn) " · nativa" else "", skillIcon(s.name), dev.fluwy.app.ui.kit.KitHue.of(SkillCatalog.category(s)),
                        if (s.valid) s.description else "Inválida: " + s.errors.first(), danger = !s.valid,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(s.enabled && s.valid, { repo.setEnabled(s.name, it) }, enabled = s.valid,
                                    colors = SwitchDefaults.colors(checkedTrackColor = c.ink, checkedThumbColor = c.bg))
                                Box {
                                    IconButton({ menu = true }, Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, "Opções", tint = c.ink3) }
                                    DropdownMenu(menu, { menu = false }) {
                                        DropdownMenuItem(text = { Text("Ver código") }, leadingIcon = { Icon(Icons.Rounded.Code, null) }, onClick = { menu = false; nav.navigate("skill/${s.name}") })
                                        DropdownMenuItem(text = { Text("Editar com IA") }, leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) }, onClick = {
                                            menu = false; dev.fluwy.app.skills.creator.SkillEditRunner.openChat(s.name)?.let { nav.navigate("chat/${android.net.Uri.encode(it)}") }
                                        })
                                        DropdownMenuItem(text = { Text("Apagar skill", color = c.err) }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = c.err) }, onClick = { menu = false; confirmDelete = s.name })
                                    }
                                }
                            }
                        },
                    ) { nav.navigate("skill/${s.name}") }
                }
            }
            }
            // Espaço para os botões flutuantes não cobrirem o último card.
            item { Spacer(Modifier.height(200.dp)) }
        }
    }
    confirmDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Apagar skill?") },
            text = { Text("A pasta da skill “$name” será apagada deste aparelho.") },
            confirmButton = { TextButton(onClick = { repo.delete(name); confirmDelete = null }) { Text("Apagar", color = c.err) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
        )
    }
    if (aiDialog) SkillCreatorDialog(onDismiss = { aiDialog = false }) { req ->
        aiDialog = false
        val app = FluwyApp.instance
        val sess = dev.fluwy.app.data.Session(title = "Skill: " + req.take(40))
        app.store.upsertSession(sess)
        app.store.addItem(sess.id, dev.fluwy.app.data.ChatItem.User(text = "@skill-creator $req"))
        // "Criar com IA" a partir da PÁGINA de Skills: o usuário quer uma skill do app, então
        // promovemos assim que instalar (remove a marca de sessão → aparece na página).
        dev.fluwy.app.skills.creator.SkillCreatorRunner.start(sess.id, req, onInstalled = { app.skills.promote(it) })
        nav.navigate("chat/${android.net.Uri.encode(sess.id)}")
    }
    report?.let { r ->
        AlertDialog(onDismissRequest = { report = null }, title = { Text("Importar skill") }, text = { Text(r) },
            confirmButton = { TextButton(onClick = { report = null }) { Text("OK") } })
    }
}
