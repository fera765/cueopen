package dev.fluwy.app.ui
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.ui.focus.focusRequester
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

/** Caixa de composição (anexo, voz, enviar) — usada na Home e no Chat. */
@Composable
fun Composer(
    value: String, onChange: (String) -> Unit, placeholder: String,
    running: Boolean = false, onStop: () -> Unit = {},
    nextCycleAt: Long? = null,
    onSend: (String, List<Uri>) -> Unit,
    replyText: String? = null,
    replyAuthor: String = "mensagem do agente",
    onClearReply: () -> Unit = {},
) {
    val c = Fluwy.c
    // Mantém cursor/seleção dentro do Composer; String isolada perde a posição do cursor
    // quando uma sugestão @ é substituída.
    var editor by remember { mutableStateOf(TextFieldValue(value, selection = TextRange(value.length))) }
    var mentionRange by remember { mutableStateOf<TextRange?>(null) }
    LaunchedEffect(value) {
        if (value != editor.text) {
            editor = TextFieldValue(value, selection = TextRange(value.length))
            mentionRange = null
        }
    }
    // Menções conhecidas (@CONECTOR:, @APIHUB:, @skill/@agent vindos de /skill e /agent) ficam em azul.
    val mentionTargets = remember(editor.text.count { it == '@' }) {
        runCatching { FluwyApp.instance.agent.mentionTargets() }.getOrDefault(emptyList())
    }
    val commandBlue = if (Fluwy.c.dark) Color(0xFF6EA8FF) else Color(0xFF1F5FD1)
    val mentionTransformation = remember(mentionRange, editor.text, mentionTargets, commandBlue) {
        VisualTransformation { source ->
            val annotated = buildAnnotatedString {
                append(source)
                dev.fluwy.app.agent.Mentions.find(source.text, mentionTargets).forEach { h ->
                    addStyle(SpanStyle(color = Color.White, background = Color(0xFF246BCE), fontWeight = FontWeight.SemiBold), h.start, h.end)
                }
                dev.fluwy.app.agent.CommandTokens.find(source.text).forEach { r ->
                    addStyle(SpanStyle(color = commandBlue, fontWeight = FontWeight.SemiBold), r.first, r.last + 1)
                }
            }
            TransformedText(annotated, OffsetMapping.Identity)
        }
    }
    var files by remember { mutableStateOf(listOf<Uri>()) }
    val composerCtx = androidx.compose.ui.platform.LocalContext.current
    var fileNames by remember { mutableStateOf<Map<Uri, String>>(emptyMap()) }
    val ctx = LocalContext.current
    LaunchedEffect(files) {
        val selected = files
        fileNames = withContext(Dispatchers.IO) {
            selected.associateWith { uri -> runCatching { queryName(ctx, uri) }.getOrDefault("arquivo") }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { files = files + it }
    // Ditado por voz (voice/dictation): reconhecimento contínuo; Pausa joga o texto no cursor, X descarta.
    var dictation by remember { mutableStateOf(dev.fluwy.app.voice.dictation.Dictation()) }
    var voiceMessage by remember { mutableStateOf<String?>(null) }
    var needsPermission by remember { mutableStateOf(false) }
    val levels = remember { androidx.compose.runtime.mutableStateListOf<Float>().apply { repeat(24) { add(0f) } } }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val dictPrefs = remember(ctx) { ctx.getSharedPreferences("dictation", android.content.Context.MODE_PRIVATE) }
    var dictLang by remember { mutableStateOf(dictPrefs.getString("lang", "pt-BR") ?: "pt-BR") }
    var engineStopped by remember { mutableStateOf<String?>(null) }
    val engine = remember(ctx) {
        dev.fluwy.app.voice.dictation.DictationEngine(ctx.applicationContext, object : dev.fluwy.app.voice.dictation.DictationEngine.Callbacks {
            override fun onPartial(text: String) { dictation = dictation.onPartial(text) }
            override fun onSegment(text: String) { dictation = dictation.onSegment(text) }
            override fun onLevel(level: Float) { levels.removeAt(0); levels.add(level) }
            override fun onStopped(message: String) { engineStopped = message }
        })
    }
    fun insertDictated(piece: String) {
        if (piece.isBlank()) return
        val sel = editor.selection
        val (text, cursor) = dev.fluwy.app.voice.dictation.DictationText.insertAt(editor.text, sel.min, sel.max, piece)
        editor = TextFieldValue(text, selection = TextRange(cursor))
        onChange(text)
    }
    fun pauseDictation(message: String? = null) {
        engine.cancel()
        val (next, piece) = dictation.pause()
        dictation = next; voiceMessage = message
        insertDictated(piece)
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        runCatching { focus.requestFocus() }
    }
    fun startDictation() {
        needsPermission = false; voiceMessage = null
        if (!engine.available) { dictation = dictation.record().pause().first; voiceMessage = "O reconhecimento de voz não está disponível neste aparelho."; return }
        keyboard?.hide()
        levels.indices.forEach { levels[it] = 0f }
        dictation = dictation.record()
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        engine.start(dictLang)
    }
    LaunchedEffect(engineStopped) { engineStopped?.let { engineStopped = null; pauseDictation(it) } }
    fun closeDictation() { engine.cancel(); dictation = dictation.close(); voiceMessage = null; needsPermission = false }
    val voicePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startDictation() else { needsPermission = false; dictation = dictation.close(); voiceMessage = null }
    }
    fun onMic() {
        when {
            dictation.state == dev.fluwy.app.voice.dictation.Dictation.State.RECORDING -> pauseDictation()
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startDictation()
            else -> { needsPermission = true; dictation = dictation.record().pause().first }
        }
    }
    // Sair da tela / app em segundo plano: pausa (texto vai para a textarea) e libera o microfone.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, engine) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP && dictation.state == dev.fluwy.app.voice.dictation.Dictation.State.RECORDING) pauseDictation()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); engine.cancel() }
    }
    // Sugestões: "/" (comandos agrupados), "/skill …"/"/agent …" (escolha), "@" (Conectores ou API Hub).
    val token = editor.text.substringAfterLast(' ').substringAfterLast('\n')
    val catalogFlow = remember {
        kotlinx.coroutines.flow.combine(FluwyApp.instance.skills.skills, FluwyApp.instance.store.state.map { it.agents }) { sk, ag -> sk to ag }.distinctUntilChanged()
    }
    val initialCatalog = remember {
        FluwyApp.instance.skills.skills.value to FluwyApp.instance.store.state.value.agents
    }
    val catalog by catalogFlow.collectAsStateWithLifecycle(initialCatalog)
    val suggestions: List<ComposerSuggestion> = remember(token, editor.text, catalog.first, catalog.second, mentionTargets) {
        composerSuggestions(editor.text, token, catalog.first, catalog.second, mentionTargets)
    }
    if (suggestions.isNotEmpty()) {
        ComposerSuggestionBox(suggestions) { sg ->
            if (sg.replaceAll) {
                editor = TextFieldValue(sg.insert, selection = TextRange(sg.insert.length))
                mentionRange = null
                onChange(sg.insert)
            } else {
                val prefix = editor.text.dropLast(token.length)
                val selected = sg.insert.trimEnd()
                val updated = prefix + sg.insert
                val start = prefix.length
                editor = TextFieldValue(updated, selection = TextRange(updated.length))
                mentionRange = TextRange(start, start + selected.length)
                onChange(updated)
            }
        }
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = if (imeVisible) 0.dp else 12.dp)
        .clip(RoundedCornerShape(26.dp)).background(c.surface).border(1.dp, dev.fluwy.app.ui.theme.FieldStyle.border(c), RoundedCornerShape(26.dp)).padding(12.dp)) {
        if (!replyText.isNullOrBlank()) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2).padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(34.dp).clip(RoundedCornerShape(2.dp)).background(c.accent))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Respondendo a $replyAuthor", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = c.ink2, maxLines = 1)
                    Text(replyText, fontSize = 12.sp, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onClearReply, modifier = Modifier.size(34.dp)) { Icon(Icons.Rounded.Close, "Cancelar resposta", Modifier.size(18.dp), tint = c.ink2) }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (files.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                files.forEach { u ->
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(c.surface2).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Description, null, Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                        Text(fileNames[u] ?: "Carregando…", fontSize = 12.sp, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.Close, "Remover", Modifier.size(14.dp).clickable { files = files - u })
                    }
                }
            }
        }
        if (dictation.state != dev.fluwy.app.voice.dictation.Dictation.State.CLOSED) {
            DictationBox(dictation, levels, dictLang, voiceMessage, needsPermission,
                onClose = { closeDictation() }, onPause = { pauseDictation() }, onResume = { onMic() },
                onSend = {
                    engine.cancel()
                    val (next, piece) = dictation.send()
                    dictation = next.close(); voiceMessage = null // enviar encerra o ditado e fecha a caixa
                    insertDictated(piece)
                    val msg = editor.text.trim()
                    // Limpa a textarea ao enviar o ditado. Sem isto o texto ficava na caixa (o value do pai podia
                    // seguir vazio, então o efeito de sincronização não disparava e o editor mantinha o texto ditado).
                    editor = TextFieldValue("")
                    onChange("")
                    if (msg.isNotEmpty() || files.isNotEmpty()) { onSend(msg.ifBlank { "Segue o conteúdo no arquivo anexado." }, files); files = emptyList() }
                },
                onLang = {
                    dictLang = DICTATION_LANGS[(DICTATION_LANGS.indexOf(dictLang) + 1) % DICTATION_LANGS.size]
                    dictPrefs.edit().putString("lang", dictLang).apply()
                    if (dictation.state == dev.fluwy.app.voice.dictation.Dictation.State.RECORDING) { pauseDictation(); startDictation() }
                },
                onGrant = { voicePermission.launch(Manifest.permission.RECORD_AUDIO) })
            Spacer(Modifier.height(8.dp))
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 28.dp, max = 160.dp).padding(horizontal = 4.dp)) {
            if (editor.text.isEmpty()) Text(placeholder, color = c.ink3, fontSize = 16.sp)
            BasicTextField(
                value = editor,
                onValueChange = { next0 ->
                    val oldRange = mentionRange
                    val oldText = editor.text
                    // Texto muito longo colado de uma vez vira um arquivo anexado (como no Claude): o campo fica leve
                    // e o agente recebe o conteúdo inteiro como arquivo, em vez de uma mensagem gigante.
                    var next = next0
                    if (next0.text.length - oldText.length >= PASTE_TO_FILE_CHARS) {
                        val pre = oldText.commonPrefixWith(next0.text).length
                        val suf = oldText.substring(pre).commonSuffixWith(next0.text.substring(pre)).length
                        val chunk = next0.text.substring(pre, next0.text.length - suf)
                        runCatching {
                            val dir = java.io.File(composerCtx.cacheDir, "pasted").apply { mkdirs() }
                            val f = java.io.File(dir, "texto-colado-" + java.text.SimpleDateFormat("HHmmss", java.util.Locale.ROOT).format(java.util.Date()) + ".txt")
                            f.writeText(chunk)
                            files = files + Uri.fromFile(f)
                            next = TextFieldValue(oldText, selection = TextRange(pre))
                        }
                    }
                    editor = next
                    if (oldRange != null && (oldRange.end > next.text.length ||
                            oldRange.end > oldText.length ||
                            next.text.substring(oldRange.start, oldRange.end) != oldText.substring(oldRange.start, oldRange.end))) {
                        // The selected token changed or was removed; stop styling a stale range.
                        mentionRange = null
                    }
                    onChange(next.text)
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                visualTransformation = mentionTransformation,
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Icons.Rounded.Add, "Anexar") { pick.launch("*/*") }
            Spacer(Modifier.width(6.dp))
            val recordingNow = dictation.state == dev.fluwy.app.voice.dictation.Dictation.State.RECORDING
            RoundIcon(if (recordingNow) Icons.Rounded.MicOff else Icons.Rounded.Mic, if (recordingNow) "Pausar ditado" else "Ditar por voz") { onMic() }
            Spacer(Modifier.weight(1f))
            // Com o agente ativo e sem texto digitado → botão PARAR. Ao digitar → botão ENVIAR.
            if (running && value.isBlank()) {
                // alinhado à direita: o botão PARAR fica sempre no mesmo lugar do botão ENVIAR
                Column(horizontalAlignment = Alignment.End) {
                    // Balão de cronômetro real: conta o tempo exato até o próximo ciclo agendado.
                    if (nextCycleAt != null) {
                        var now by remember(nextCycleAt) { mutableStateOf(System.currentTimeMillis()) }
                        LaunchedEffect(nextCycleAt) {
                            while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
                        }
                        val remaining = (nextCycleAt - now).coerceAtLeast(0L)
                        val mm = (remaining / 60_000L).toInt()
                        val ss = ((remaining % 60_000L) / 1000L).toInt()
                        Row(
                            Modifier.clip(RoundedCornerShape(14.dp)).background(c.ink).padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Schedule, null, Modifier.size(15.dp), tint = c.bg)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (remaining == 0L) "iniciando ciclo…" else "Próximo ciclo em " + dev.fluwy.app.scheduler.ScheduleText.countdown(remaining),
                                color = c.bg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    Box(Modifier.size(40.dp).clip(CircleShape).background(c.ink).clickable(onClick = onStop), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(c.bg))
                    }
                }
            } else {
                val enabled = value.isNotBlank() || files.isNotEmpty()
                Box(Modifier.size(40.dp).clip(CircleShape).background(if (enabled) c.ink else c.surface2)
                    .clickable(enabled) { onSend(value.trim().ifBlank { "Segue o conteúdo no arquivo anexado." }, files); files = emptyList() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.ArrowUpward, "Enviar", tint = if (enabled) c.bg else c.ink3)
                }
            }
        }
    }
}

@Composable
fun RoundIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    val c = Fluwy.c
    Box(Modifier.size(36.dp).clip(CircleShape).border(1.dp, c.line, CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, Modifier.size(20.dp), tint = c.ink2)
    }
}

/** Envolve uma tela (ex.: o chat) com a mesma sidebar da Home; `content` recebe a ação que abre a sidebar. */
@Composable
fun WithSessionDrawer(nav: NavController, content: @Composable (openDrawer: () -> Unit) -> Unit) {
    val app = FluwyApp.instance
    val st by app.store.state.collectAsStateWithLifecycle()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    androidx.activity.compose.BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Fluwy.c.bg, modifier = Modifier.width(310.dp)) {
                if (drawer.isOpen || drawer.isAnimationRunning) SessionDrawer(nav, st.sessions, st.agents, st.connectors.count { it.connectedAt != null }, drawer.isOpen,
                    onClose = { scope.launch { drawer.close() } },
                    onNew = { scope.launch { drawer.close() }; nav.navigate("home") { popUpTo(0) { inclusive = true }; launchSingleTop = true } })
            }
        },
    ) { content { scope.launch { drawer.open() } } }
}
