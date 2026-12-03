package dev.fluwy.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Requisição declarativa de uma Web API em modo "http" (sem WebView). Templates usam `{{param}}` (valor dos args,
 * codificado conforme o lugar) e `{{secret:nome}}` (cofre da sessão, resolvido só na execução).
 * A resposta JSON é mapeada por JSONPath simples: [resultsPath] escolhe a lista; [fields] dá nome → caminho relativo.
 */
@Serializable
data class WebApiHttpSpec(
    val method: String = "GET",
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val query: Map<String, String> = emptyMap(),
    val body: String = "",
    /** json | form | text (só com body). */
    @SerialName("body_type") val bodyType: String = "json",
    @SerialName("results_path") val resultsPath: String = "$",
    val fields: Map<String, String> = emptyMap(),
    /** Envia os cookies do browser do app (CookieManager) só para o próprio domínio da URL — para endpoints com login. */
    @SerialName("use_cookies") val useCookies: Boolean = false,
    @SerialName("timeout_s") val timeoutS: Int = 30,
    /** Tokens da página (csrf, build id…) renovados por uma chamada leve antes da requisição: `{{token:nome}}`. */
    val refresh: WebApiHttpRefresh? = null,
)

/** GET leve em [url] (mesmo site, cookies do app) e extração de cada token por regex (grupo 1). Nada vai ao modelo. */
@Serializable
data class WebApiHttpRefresh(
    val url: String,
    val extract: Map<String, String> = emptyMap(),
)
