package dev.fluwy.app.sandbox

import dev.fluwy.app.agent.ShellOutput
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Terminais reais, iguais aos do Termux: cada tarefa tem um TerminalSession (PTY nativo via JNI,
 * libtermux.so) rodando `sh init-sandbox.sh` → proot → Alpine → bash interativo.
 *
 * - Sem WebView: a renderização e o teclado são da TerminalView do Termux.
 * - O serviço foreground tenta manter sessões vivas em background. Se o processo Android for
 *   encerrado, o PTY não sobrevive; o workspace, o cwd conhecido e o transcript são recuperados.
 * - O agente executa TUDO dentro desta mesma sessão: escreve o comando no PTY (o usuário vê em
 *   tempo real) e espera um marcador de fim com o código de saída.
 */
class TerminalManager(private val ctx: Context, private val sandbox: Sandbox) {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scriptsLock = Mutex()

    inner class Session(val key: String, private val cwd: String) {
        private val snapshotFile = File(sandbox.publicFor(key), ".fluwy/terminal_snapshot.txt")
        private val savedTranscript = runCatching { snapshotFile.takeIf { it.isFile }?.readText().orEmpty() }
            .getOrDefault("").let { TerminalRecoveryPolicy.boundedTranscript(it) }
        private var transcriptReplayPending = savedTranscript.isNotBlank()
        private val restoreFile = File(sandbox.publicFor(key), ".fluwy/terminal_restore.txt")
        private var snapshotJob: Job? = null
        private val snapshotLock = Any()
        private val snapshotVersion = AtomicLong(0)
        @Volatile var view: TerminalView? = null
        val agentLock = Mutex()
        private val _alive = MutableStateFlow(false)
        val alive: StateFlow<Boolean> = _alive
        lateinit var term: TerminalSession; private set

        private val client = object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) {
                view?.onScreenUpdated()
                queueTranscriptSnapshot(changedSession)
            }
            override fun onTitleChanged(changedSession: TerminalSession) {}
            override fun onSessionFinished(finishedSession: TerminalSession) {
                _alive.value = false
                view?.onScreenUpdated()
                persistTranscriptNow(finishedSession)
            }
            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("terminal", text ?: ""))
            }
            override fun onPasteTextFromClipboard(session: TerminalSession?) {
                val t = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
                if (!t.isNullOrEmpty()) session?.emulator?.paste(t)
            }
            override fun onBell(session: TerminalSession) {}
            override fun onColorsChanged(session: TerminalSession) { view?.onScreenUpdated() }
            override fun onTerminalCursorStateChange(state: Boolean) {}
            override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
            override fun getTerminalCursorStyle(): Int? = null
            override fun logError(tag: String?, message: String?) { android.util.Log.e(tag, message ?: "") }
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { android.util.Log.e(tag, message, e) }
            override fun logStackTrace(tag: String?, e: Exception?) { android.util.Log.e(tag, "erro", e) }
        }

        /** Prepara arquivos em IO e cria a sessão nativa na Main. Sem view, inicia com 100x36 para o agente. */
        fun start() {
            check(Looper.myLooper() == Looper.getMainLooper())
            if (_alive.value || startJob?.isActive == true) return
            val replayTranscript = transcriptReplayPending
            val result = kotlinx.coroutines.CompletableDeferred<Boolean>()
            startResult = result
            promptReady = kotlinx.coroutines.CompletableDeferred()
            selfSignal = false
            startJob = startupScope.launch {
                val prepared = runCatching {
                    scriptsLock.withLock { sandbox.prepareScripts() }
                    // Reuses the installed Alpine base; this only prepares the per-session workspace.
                    if (!sandbox.ensureEnvironment(key)) false else {
                        File(sandbox.publicFor(key), cwd.removePrefix("/root/")).mkdirs()
                        envToken = currentEnvToken(create = true)
                        installShellHook(key)
                        if (replayTranscript) runCatching { stageTranscriptForReplay() }
                            .onFailure { android.util.Log.e("FluwyTerminal", "Falha ao preparar o histórico visual.", it) }
                        true
                    }
                }.getOrElse {
                    android.util.Log.e("FluwyTerminal", "Falha ao preparar o ambiente Linux do chat.", it)
                    false
                }
                if (!prepared) {
                    android.util.Log.e("FluwyTerminal", "Ambiente Linux do chat não foi criado; consulte o log do Sandbox nas Configurações.")
                    result.complete(false)
                    return@launch
                }
                try {
                    val launchCwd = savedWorkingDirectory()
                    withContext(Dispatchers.Main) {
                        if (!_alive.value) {
                            val replay = if (replayTranscript) "if [ -s /root/.fluwy/terminal_restore.txt ]; then cat /root/.fluwy/terminal_restore.txt; rm -f /root/.fluwy/terminal_restore.txt; fi; " else ""
                            val shell = "cd ${shQuote(launchCwd)} 2>/dev/null || cd ${shQuote(cwd)} 2>/dev/null; $replay if command -v bash >/dev/null 2>&1; then exec bash --rcfile /root/.bashrc -i; else exec sh -i; fi"
                            term = TerminalSession(
                                "/system/bin/sh", sandbox.prefix.absolutePath,
                                arrayOf("sh", File(sandbox.prefix, "init-sandbox.sh").absolutePath, "/bin/sh", "-c", shell),
                                sandbox.envArray(key), 5000, client,
                            )
                            transcriptReplayPending = false
                            _alive.value = true
                            val v = view
                            if (v != null) v.attachSession(term) else term.updateSize(100, 36, 12, 24)
                        }
                    }
                    result.complete(_alive.value)
                } catch (t: Throwable) {
                    android.util.Log.e("FluwyTerminal", "Falha ao iniciar a sessão de terminal.", t)
                    result.complete(false)
                }
            }
        }

        fun write(s: String) = main.post { if (_alive.value) term.write(s) }

        fun attach(v: TerminalView) {
            view = v
            if (!_alive.value) start() else v.attachSession(term)
            v.onScreenUpdated()
        }

        fun detach(v: TerminalView) { if (view === v) view = null }

        fun cancelAgentCommand() {
            pending?.cancel(kotlinx.coroutines.CancellationException("Comando interrompido pelo usuário"))
            main.post { if (_alive.value) term.write("\u0003") }
        }

        /**
         * Marca do ambiente com que este processo do proot foi iniciado. Se o workspace for apagado e
         * recriado (Limpar contexto/Reiniciar), o processo antigo continua preso ao diretório APAGADO: tudo
         * o que ele escreve some e a captura de saída "não é criada". Marca diferente = reinicia o terminal.
         */
        @Volatile private var envToken: String? = null
        private fun currentEnvToken(create: Boolean): String? = runCatching {
            val f = File(sandbox.publicFor(key), ".fluwy/env_token")
            if (!f.isFile && create) { f.parentFile?.mkdirs(); f.writeText(java.util.UUID.randomUUID().toString()) }
            if (f.isFile) f.readText().trim() else null
        }.getOrNull()
        private fun environmentReplaced(): Boolean {
            if (!_alive.value || envToken == null) return false
            val f = File(sandbox.publicFor(key), ".fluwy/env_token")
            // Arquivo sumiu (limpeza de .fluwy, agente apagou): recria com o token atual. Só é "trocado" se existir com OUTRO valor.
            if (!f.isFile) { runCatching { f.parentFile?.mkdirs(); f.writeText(envToken!!) }; return false }
            return runCatching { f.readText().trim() }.getOrNull() != envToken
        }

        fun kill() {
            startJob?.cancel()
            if (!startResult.isCompleted) startResult.complete(false)
            snapshotJob?.cancel()
            if (_alive.value) persistTranscriptNow(term)
            cancelAgentCommand()
            if (_alive.value) runCatching { term.finishIfRunning() }
            _alive.value = false
        }

        val hasSavedTranscript: Boolean get() = snapshotFile.isFile && snapshotFile.length() > 0

        fun persistNow() {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (::term.isInitialized) persistTranscriptNow(term)
            } else main.post { if (::term.isInitialized) persistTranscriptNow(term) }
        }

        private fun savedWorkingDirectory(): String {
            val file = File(sandbox.publicFor(key), ".fluwy/terminal_cwd")
            val saved = runCatching { file.readText().trim() }.getOrNull()
            return TerminalRecoveryPolicy.safeWorkingDirectory(
                savedPath = saved,
                fallback = cwd,
                sessionRoot = sandbox.publicFor(key),
                resolveGuestPath = { sandbox.hostFile(it, key) },
            )
        }

        private fun stageTranscriptForReplay() {
            val bytes = TerminalRecoveryPolicy.transcriptBytes(savedTranscript) ?: return
            restoreFile.parentFile?.mkdirs()
            val atomic = AtomicFile(restoreFile)
            val output = atomic.startWrite()
            try {
                output.write(bytes)
                output.fd.sync()
                atomic.finishWrite(output)
            } catch (t: Throwable) {
                atomic.failWrite(output)
                throw t
            }
        }

        private fun queueTranscriptSnapshot(session: TerminalSession) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                main.post { queueTranscriptSnapshot(session) }
                return
            }
            val text = runCatching { session.emulator?.screen?.transcriptTextWithFullLinesJoinedAndStyles.orEmpty() }
                .getOrDefault("").let { TerminalRecoveryPolicy.boundedTranscript(it) }
            if (text.isBlank()) return
            snapshotJob?.cancel()
            val version = snapshotVersion.incrementAndGet()
            snapshotJob = startupScope.launch {
                delay(250)
                runCatching { writeTranscriptSnapshot(text, version) }
                    .onFailure { android.util.Log.e("FluwyTerminal", "Falha ao salvar o histórico do terminal.", it) }
            }
        }

        private fun persistTranscriptNow(session: TerminalSession) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                main.post { persistTranscriptNow(session) }
                return
            }
            snapshotVersion.incrementAndGet()
            snapshotJob?.cancel()
            snapshotJob = null
            val text = runCatching { session.emulator?.screen?.transcriptTextWithFullLinesJoinedAndStyles.orEmpty() }
                .getOrDefault("").let { TerminalRecoveryPolicy.boundedTranscript(it) }
            if (text.isNotBlank()) runCatching { writeTranscriptSnapshot(text) }
                .onFailure { android.util.Log.e("FluwyTerminal", "Falha ao salvar o histórico do terminal.", it) }
        }

        private fun writeTranscriptSnapshot(text: String, version: Long? = null) {
            synchronized(snapshotLock) {
                if (version != null && version != snapshotVersion.get()) return
                snapshotFile.parentFile?.mkdirs()
                val atomic = AtomicFile(snapshotFile)
                val output = atomic.startWrite()
                try {
                    output.write(TerminalRecoveryPolicy.boundedTranscript(text).toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                    atomic.finishWrite(output)
                } catch (t: Throwable) {
                    atomic.failWrite(output)
                    throw t
                }
            }
        }

        private suspend fun transcript(): String = withContext(Dispatchers.Main) {
            runCatching { term.emulator?.screen?.transcriptTextWithFullLinesJoined ?: "" }.getOrDefault("")
        }

        @Volatile private var pending: kotlinx.coroutines.CompletableDeferred<Int>? = null
        @Volatile private var promptReady = kotlinx.coroutines.CompletableDeferred<Unit>()
        private var startJob: Job? = null
        private var startResult = kotlinx.coroutines.CompletableDeferred<Boolean>().also { it.complete(false) }
        /** true = o shell não tem o hook de PROMPT_COMMAND (ex.: ash); o fim vem de um printf no próprio comando. */
        @Volatile private var selfSignal = false
        /** Até quando os comandos vão direto ao Linux do chat (terminal visível falhou). */
        @Volatile private var directUntil = 0L
        internal fun onPromptReturned(exit: Int) {
            promptReady.complete(Unit)
            pending?.complete(exit)
        }
        internal fun onShellMode(mode: String?) {
            selfSignal = mode != "hook"
            promptReady.complete(Unit)
        }

        private suspend fun awaitPrompt(ms: Long): Boolean = withTimeoutOrNull(ms) { promptReady.await(); true } ?: false

        /**
         * Garante um shell que responde antes de digitar o comando. Camadas:
         *  1) espera o sinal do prompt (início lento do proot em aparelho fraco: até 30 s);
         *  2) shell vivo e mudo: recarrega o hook e, se estiver no ash, troca para o bash; o próprio reparo avisa o modo;
         *  3) ainda mudo: reinicia o terminal uma vez.
         */
        private suspend fun ensureShellReady(): Boolean {
            val startup = withContext(Dispatchers.Main) { if (!_alive.value) start(); startResult }
            val started = withTimeoutOrNull(45_000) { startup.await() } ?: false
            if (!started || !_alive.value) return false
            if (promptReady.isCompleted || awaitPrompt(30_000)) return true
            dev.fluwy.app.diag.ActivityLog.write("terminal", "shell vivo sem sinal do prompt; recarregando o hook", key)
            write("\u0015$REPAIR\r")
            if (awaitPrompt(10_000)) {
                // O prompt do próprio reparo ainda vai sinalizar "done"; deixa passar antes do comando real (sem waiter, é ignorado).
                delay(800); return true
            }
            dev.fluwy.app.diag.ActivityLog.write("terminal", "reparo sem resposta; reiniciando o terminal", key)
            withContext(Dispatchers.Main) { kill(); start() }
            val again = withTimeoutOrNull(45_000) { startResult.await() } ?: false
            return again && _alive.value && awaitPrompt(30_000)
        }

        /**
         * Executa um comando do agente no terminal visível, como uma pessoa digitando:
         * aparece o comando real sob o prompt personalizado, sem o invólucro técnico. O fim é detectado
         * pelo PROMPT_COMMAND do bash, que emite
         * uma sequência OSC 777 invisível com o código de saída (nada de marcadores na tela).
         */
        suspend fun runAgentCommand(command: String, timeoutSec: Long, background: Boolean): Sandbox.ExecResult =
            agentLock.withLock {
                if (environmentReplaced()) withContext(Dispatchers.Main) { kill() }
                // Confere (no máx. a cada 30 min, em segundo plano) se bash/python3/curl… estão instalados.
                dev.fluwy.app.FluwyApp.instance.applicationScope.launch(Dispatchers.IO) {
                    runCatching { sandbox.ensureBasePackages(dev.fluwy.app.FluwyApp.instance.store.state.value.settings.sandboxPackages) }
                }
                // Terminal já falhou há pouco: roda direto, sem os ~70 s de espera a cada comando.
                val skipVisible = System.currentTimeMillis() < directUntil
                if (skipVisible || !ensureShellReady()) {
                    if (!skipVisible) {
                        directUntil = System.currentTimeMillis() + DIRECT_MS
                        // Causa comum: Linux sem bash (instalação parcial). Repara em segundo plano e volta ao terminal visível.
                        dev.fluwy.app.FluwyApp.instance.applicationScope.launch(Dispatchers.IO) {
                            val got = runCatching { sandbox.ensureBasePackages(dev.fluwy.app.FluwyApp.instance.store.state.value.settings.sandboxPackages, force = true) }.getOrDefault(emptyList())
                            if ("bash" in got) { directUntil = 0L; withContext(Dispatchers.Main) { kill() } }
                        }
                    }
                    // Último recurso: o comando RODA mesmo assim, num processo próprio do Linux do chat (sem o PTY visível).
                    dev.fluwy.app.diag.ActivityLog.write("terminal", "terminal não respondeu; executando direto no Linux do chat", key)
                    val r = if (background) null else runCatching {
                        sandbox.exec(InteractivePrompts.ENV + "; " + command, cwd, timeoutSec, sessionId = key)
                    }.getOrNull()
                    return@withLock r?.let { Sandbox.ExecResult(it.exitCode, it.output + "\n\n[App] O terminal visível não respondeu; o comando rodou direto no Linux do chat (cd não persiste).", it.timedOut) }
                        ?: Sandbox.ExecResult(-1, "O terminal do chat não respondeu nem após reiniciar. Abra Computador › Terminal para ver o erro; " +
                            "se aparecer 'Sandbox não instalado', reinstale em Configurações › Computador.", true)
                }
                val id = System.nanoTime().toString(36)
                val dir = File(sandbox.workspaceFor(key), ".fluwy").apply { mkdirs() }
                val gfluwy = "$cwd/.fluwy"
                val cmd = command.trim()
                val simple = !cmd.contains('\n') && cmd.length <= 300 && !cmd.contains("<<") && cmd.count { it == '"' } % 2 == 0 && cmd.count { it == '\'' } % 2 == 0 &&
                    !cmd.trimEnd().endsWith("&")
                // Sem interação: ninguém responde "y"/senha/menu. stdin vem de /dev/null (a pergunta falha na hora em vez de
                // travar) e o ambiente manda npm/pip/apt/git seguirem sem perguntar.
                val nonInteractive = InteractivePrompts.ENV
                val outputFile = File(dir, "out_$id.log")
                val typed = when {
                    background && simple -> "( $nonInteractive; $cmd ) > $gfluwy/bg_$id.log 2>&1 < /dev/null &"
                    background -> { File(dir, "run_$id.sh").writeText("$nonInteractive\n$cmd\n"); "nohup bash $gfluwy/run_$id.sh > $gfluwy/bg_$id.log 2>&1 < /dev/null &" }
                    else -> {
                        if (!simple) File(dir, "run_$id.sh").writeText("$nonInteractive\n$cmd\n")
                        // { …; } agrupa TODO o comando: com `a && b | tail; c > log` só o último ia para o log (a pergunta do
                        // npm ia para a tela e o agente nunca a via). Sem subshell: `cd` continua valendo no próximo comando.
                        val invocation = if (simple) "{ $nonInteractive; $cmd ; }" else "bash $gfluwy/run_$id.sh"
                        // Captura stdout/stderr num arquivo no filesystem do Android. A saída
                        // não depende do tamanho da tela, do scrollback ou de parsing do transcript.
                        // PROMPT_COMMAND é a única fonte do exit code. O segundo OSC aqui emitia
                        // outro marcador (geralmente 0 do printf), que podia ser atribuído ao próximo comando.
                        "$invocation > $gfluwy/out_$id.log 2>&1 < /dev/null" + if (selfSignal) "; printf '\\033]777;fluwy;done;%s\\007' \"\$?\"" else ""
                    }
                }
                val agentCommandFile = File(sandbox.publicFor(key), ".fluwy/agent_current.sh").apply {
                    parentFile?.mkdirs()
                    writeText(TerminalCommandDisplay.script(cmd, typed))
                }
                val waiter = kotlinx.coroutines.CompletableDeferred<Int>()
                pending = waiter
                // IMPORTANTE: apenas \u0015 (mata a linha) + alias + \r. O alias avalia o invólucro
                // original sem ecoá-lo; o script substitui visualmente essa linha pelo comando real.
                // NÃO enviar '\n' antes: uma linha vazia dispara o OSC de fim antes do comando.
                write("\u0015${TerminalCommandDisplay.ALIAS}\r")
                // Enquanto espera: se a saída parar numa pergunta (y/n, senha, menu), interrompe na hora e avisa o agente,
                // em vez de esperar o tempo todo e o agente repetir o mesmo comando.
                var waitingPrompt: String? = null
                val exit = try {
                    withTimeoutOrNull(timeoutSec * 1000) {
                        var lastLen = -1L
                        var stillSince = System.currentTimeMillis()
                        var code: Int? = null
                        while (code == null) {
                            code = withTimeoutOrNull(1_000) { waiter.await() }
                            if (code != null || background) continue
                            val len = if (outputFile.isFile) outputFile.length() else 0L
                            val now = System.currentTimeMillis()
                            if (len != lastLen) { lastLen = len; stillSince = now }
                            else if (len > 0 && now - stillSince >= 5_000) {
                                val tail = runCatching { java.io.RandomAccessFile(outputFile, "r").use { f ->
                                    val n = minOf(f.length(), 800L); f.seek(f.length() - n); ByteArray(n.toInt()).also { f.readFully(it) }.toString(Charsets.UTF_8) } }.getOrDefault("")
                                val asked = InteractivePrompts.waitingPrompt(tail)
                                if (asked != null) { waitingPrompt = asked; break }
                                stillSince = now  // confere de novo daqui a 5 s
                            }
                        }
                        code
                    }
                } finally {
                    // Se o agente for pausado/cancelado, interrompe também o processo no PTY.
                    if (!waiter.isCompleted) {
                        withContext(kotlinx.coroutines.NonCancellable) {
                            withContext(Dispatchers.Main) { write("\u0003") }
                            delay(150)
                        }
                    }
                    if (pending === waiter) pending = null
                    agentCommandFile.delete()
                }
                if (exit == null) { write("\u0003"); delay(500) }
                val out = if (background) {
                    // Mostra já o começo do log: erro imediato (porta ocupada, arquivo inexistente) aparece na hora.
                    val bgLog = File(dir, "bg_$id.log")
                    delay(1_500)
                    val head = runCatching { if (bgLog.isFile) bgLog.readText().take(1_500).trim() else "" }.getOrDefault("")
                    "Iniciado em segundo plano. Log: $gfluwy/bg_$id.log (use `cat $gfluwy/bg_$id.log`; não use outro caminho de log)." +
                        if (head.isNotEmpty()) "\n[Primeiras linhas do log]\n$head" else "\n(sem saída no log ainda)"
                } else {
                    // O out.log é escrito no filesystem do Android via bind-mount do proot; aguarda
                    // brevemente a visibilidade do arquivo antes de ler (evita leitura prematura vazia).
                    var waited = 0
                    // Com exit conhecido o comando terminou: sob carga (vários agentes em paralelo) o arquivo demora mais a aparecer.
                    val maxWait = if (exit != null) 10_000 else 3_000
                    while (!outputFile.isFile && waited < maxWait) { delay(50); waited += 50 }
                    if (!outputFile.isFile && exit == null) {
                        // O prompt nunca voltou e a captura não existe: havia OUTRO processo em primeiro plano
                        // (ex.: servidor) recebendo o que foi digitado. O Ctrl+C acima o interrompeu; não mata o
                        // terminal inteiro (isso derrubaria processos em segundo plano que estão funcionando).
                        "Erro: o terminal estava ocupado por um processo em primeiro plano, então este comando NÃO rodou. " +
                            "O processo foi interrompido (Ctrl+C). Rode o comando de novo; servidores devem ir com background=true."
                    } else if (!outputFile.isFile) {
                        // Captura sumiu: o processo provavelmente está preso a um workspace antigo. Reinicia o
                        // terminal para o próximo comando funcionar e diz isso ao agente (sem repetir sozinho:
                        // o comando pode ter efeitos).
                        withContext(Dispatchers.Main) { kill() }
                        "Erro: a saída do comando não pôde ser capturada (terminal preso a um ambiente antigo). " +
                            "O terminal foi REINICIADO; confira com ls se o comando teve efeito e execute de novo se necessário."
                    } else ShellOutput.readCapturedFile(outputFile, File(dir, "out/cmd_$id.log"), "$gfluwy/out/cmd_$id.log")
                }
                // Em segundo plano o nohup ainda vai ler o script: apagar aqui causava
                // "bash: …/run_x.sh: No such file or directory" e o servidor nunca subia.
                if (!background) File(dir, "run_$id.sh").delete()
                outputFile.delete()
                val note = when {
                    background -> ""
                    waitingPrompt != null -> "\n\n[App] " + InteractivePrompts.hint(cmd, waitingPrompt)
                    (exit ?: 1) != 0 && InteractivePrompts.looksCancelled(out) -> "\n\n[App] " + InteractivePrompts.hint(cmd, null)
                    exit == null && InteractivePrompts.waitingPrompt(out.takeLast(800)) != null ->
                        "\n\n[App] " + InteractivePrompts.hint(cmd, InteractivePrompts.waitingPrompt(out.takeLast(800)))
                    else -> ""
                }
                Sandbox.ExecResult(if (waitingPrompt != null) 130 else exit ?: -1, out + note, exit == null && waitingPrompt == null)
            }
    }

    private val main = Handler(Looper.getMainLooper())
    private val sessions = ConcurrentHashMap<String, Session>()
    private val _count = MutableStateFlow(0)
    val count: StateFlow<Int> = _count

    init {
        com.termux.terminal.TerminalEmulator.OSC_LISTENER = com.termux.terminal.TerminalEmulator.OscListener { emu, text ->
            // formato: fluwy;done;<exit>
            val parts = text.split(';')
            if (parts.size >= 2 && parts[0] == "fluwy" && parts[1] == "mode") {
                sessions.values.firstOrNull { s -> runCatching { s.term.emulator === emu }.getOrDefault(false) }?.onShellMode(parts.getOrNull(2))
            } else if (parts.size >= 3 && parts[0] == "fluwy" && parts[1] == "done") {
                val code = parts[2].trim().toIntOrNull() ?: 0
                sessions.values.firstOrNull { s -> runCatching { s.term.emulator === emu }.getOrDefault(false) }?.onPromptReturned(code)
            }
        }
    }

    private fun installShellHook(key: String) {
        val fluwy = File(sandbox.publicFor(key), ".fluwy").apply { mkdirs() }
        File(fluwy, "hook.sh").writeText(
            "# Fluwy: avisa o app (sequência OSC invisível) sempre que o prompt volta\n" +
            "set +H 2>/dev/null  # sem expansão de histórico: '!' em HTML/JS não quebra comandos\n" +
            "__fluwy_pc() { local e=\$?; (umask 077; printf '%s\\n' \"\$PWD\" > /root/.fluwy/terminal_cwd.tmp && mv -f /root/.fluwy/terminal_cwd.tmp /root/.fluwy/terminal_cwd) 2>/dev/null; printf '\\033]777;fluwy;done;%s\\007' \"\$e\"; return \$e; }\n" +
            "case \"\$PROMPT_COMMAND\" in *__fluwy_pc*) ;; *) PROMPT_COMMAND=\"__fluwy_pc\${PROMPT_COMMAND:+;\$PROMPT_COMMAND}\" ;; esac\n" +
            TerminalCommandDisplay.promptFunction() + "\n" +
            TerminalCommandDisplay.aliasLine() + "\n" +
            "# Navegador do app como única fonte de verdade (puppeteer/playwright/selenium não baixam nem abrem Chrome/Firefox)\n" +
            dev.fluwy.app.agent.BrowserRedirect.ENV_EXPORTS)
        runCatching { dev.fluwy.app.agent.BrowserRedirect.installShims(fluwy) }
        val rc = File(sandbox.publicFor(key), ".bashrc")
        val line = "[ -f /root/.fluwy/hook.sh ] && . /root/.fluwy/hook.sh"
        val cur = if (rc.exists()) rc.readText() else "cd /root/workspace 2>/dev/null\n"
        if (!cur.contains(line)) rc.writeText(cur.trimEnd() + "\n" + line + "\n")
    }

    fun get(key: String, cwd: String = "/root/workspace"): Session =
        sessions.getOrPut(key) { Session(key, cwd).also { _count.value = sessions.size + 1 } }

    fun close(key: String) { main.post { sessions.remove(key)?.kill(); _count.value = sessions.size } }

    fun persistAll() {
        val action = { sessions.values.forEach { it.persistNow() } }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post { action() }
    }

    fun closeAll() { main.post { sessions.values.forEach { it.kill() }; sessions.clear(); _count.value = 0 } }

    companion object {
        /**
         * Reparo digitado quando o shell está vivo mas não sinaliza o prompt: recarrega o hook; se for o ash e houver
         * bash, troca para o bash (cujo PROMPT_COMMAND sinaliza sozinho); senão informa o modo ("hook" ou vazio).
         */
        const val DIRECT_MS = 10 * 60_000L
        const val REPAIR = ". /root/.fluwy/hook.sh 2>/dev/null; " +
            "if [ -z \"\$BASH_VERSION\" ] && command -v bash >/dev/null 2>&1; then exec bash --rcfile /root/.bashrc -i; fi; " +
            "__m=self; [ -n \"\$BASH_VERSION\" ] && case \"\$PROMPT_COMMAND\" in *__fluwy_pc*) __m=hook ;; esac; printf '\\033]777;fluwy;mode;%s\\007' \"\$__m\""
        fun shQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    }
}
