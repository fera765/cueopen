package dev.fluwy.app.browser

import dev.fluwy.app.FluwyApp

/**
 * Aba do pool que parou numa verificação humana: deixa-a pronta para o usuário (Resolver) e confere, na MESMA aba,
 * se o desafio saiu (Concluir). Nada aqui resolve captcha ou esconde a automação: só mostra a página e lê se o
 * desafio ainda está visível.
 */
object HumanVerifyTab {
    /** Abas cujo desafio carregou no modo lite (imagens/fontes cortadas): o Resolver recarrega 1× com tudo liberado. */
    private val liteLoaded = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun loadedLite(key: String) { liteLoaded += key }

    /** A aba física do pool ainda existe (não foi reciclada)? Senão o Resolver usa o Browser do app (mesmo cookie store). */
    fun alive(key: String): Boolean = key.isNotBlank() && runCatching { FluwyApp.instance.openBrowsers().containsKey(key) }.getOrDefault(false)

    /** Antes de mostrar: sem lite, página "descongelada" e, se o desafio carregou sem imagens, recarregada uma vez. */
    suspend fun prepare(key: String, url: String) {
        WebApiLitePolicy.activate(key, null)
        val h = WebApiRunner.host(key)
        runCatching { h.runJsQuiet(WebApiLitePolicy.RESUME_JS) }
        if (liteLoaded.remove(key)) runCatching { h.navigate(h.currentUrl().ifBlank { url }) }
    }

    /** Motivo do desafio ainda visível na aba, "" = livre, null = não deu para ler a página. */
    suspend fun challenge(key: String): String? {
        val raw = runCatching { WebApiRunner.host(key).runJsQuiet(CaptchaDetect.SIGNALS_JS) }.getOrNull() ?: return null
        val s = CaptchaDetect.parse(raw) ?: return null
        return CaptchaDetect.detect(s).orEmpty()
    }
}
