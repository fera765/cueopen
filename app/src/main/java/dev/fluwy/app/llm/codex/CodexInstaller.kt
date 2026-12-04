package dev.fluwy.app.llm.codex

import dev.fluwy.app.FluwyApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Instala sob demanda o binário OFICIAL do Codex (release do GitHub openai/codex) no Linux do app.
 * Versão fixada + SHA-256 conferido (a release não publica SHA256SUMS; o hash foi medido do asset oficial).
 * Atualizar = trocar [VERSION] e [SHA256] juntos, num commit revisado.
 */
object CodexInstaller {
    const val VERSION = "0.174.0"
    const val ASSET = "codex-aarch64-unknown-linux-musl"
    const val URL = "https://github.com/openai/codex/releases/download/rust-v$VERSION/$ASSET.tar.gz"
    const val SHA256 = "0e9d1672dababe7ff0acdb78126d44faefaba7481805e7f1adad6f96e371275f"
    /** Caminhos dentro do Linux do app. CODEX_HOME guarda os tokens — gerenciados só pelo Codex. */
    const val GUEST_DIR = "/opt/codex"
    const val GUEST_BIN = "$GUEST_DIR/codex"
    const val CODEX_HOME = "$GUEST_DIR/home"

    private fun hostDir(): File = File(FluwyApp.instance.sandbox.alpineDir, GUEST_DIR.removePrefix("/"))
    private fun versionFile() = File(hostDir(), "VERSION")

    fun installed(): Boolean = File(hostDir(), "codex").canExecute() && runCatching { versionFile().readText().trim() == VERSION }.getOrDefault(false)

    fun sha256(f: File): String = f.inputStream().use { input ->
        val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(1 shl 16)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Baixa, confere o hash, extrai e marca a versão. [progress] recebe textos curtos para a UI. */
    suspend fun install(progress: (String) -> Unit): Unit = withContext(Dispatchers.IO) {
        val sandbox = FluwyApp.instance.sandbox
        check(sandbox.isInstalled()) { "Instale o Linux do app primeiro (Configurações › Sandbox)." }
        val dir = hostDir().apply { mkdirs() }
        val tgz = File(dir, "codex.tgz")
        progress("Baixando o Codex $VERSION (~115 MB)…")
        val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        http.newCall(Request.Builder().url(URL).build()).execute().use { r ->
            check(r.isSuccessful) { "Download do Codex falhou (HTTP ${r.code})." }
            val body = r.body ?: error("Download vazio.")
            val total = body.contentLength()
            tgz.outputStream().use { out ->
                val src = body.byteStream(); val buf = ByteArray(1 shl 16); var done = 0L; var lastPct = -1
                while (true) {
                    val n = src.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) { val pct = (done * 100 / total).toInt(); if (pct != lastPct && pct % 5 == 0) { lastPct = pct; progress("Baixando o Codex… $pct%") } }
                }
            }
        }
        progress("Conferindo a assinatura (SHA-256)…")
        val got = sha256(tgz)
        if (got != SHA256) { tgz.delete(); error("O arquivo baixado não confere com o hash oficial fixado; instalação cancelada.") }
        progress("Extraindo…")
        val r = sandbox.exec("cd $GUEST_DIR && tar -xzf codex.tgz && mv -f $ASSET codex && chmod 755 codex && mkdir -p $CODEX_HOME $GUEST_DIR/work && rm -f codex.tgz", cwd = GUEST_DIR, timeoutSec = 300)
        check(r.exitCode == 0) { "Extração do Codex falhou: ${r.output.takeLast(300)}" }
        versionFile().writeText(VERSION)
        progress("Codex $VERSION instalado.")
    }
}
