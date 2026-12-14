package dev.fluwy.app.agent

/**
 * Ferramentas de leitura sem efeito colateral e independentes entre si: consultar a web, ler
 * arquivos, buscar memória/conhecimento, listar recursos. Como não mudam estado nem dependem umas
 * das outras, suas chamadas podem ser pré-buscadas em paralelo dentro de uma mesma resposta do
 * modelo (ver [AgentRunner.runRoundTools]), desde que não haja gate de ação.
 *
 * É um superset de [ExecutionLedger.IDEMPOTENT]. Na dúvida, uma ferramenta fica DE FORA (uma com
 * efeito colateral ou dependência de estado nunca entra aqui).
 */
object ReadOnlyTools {
    val SET: Set<String> = setOf(
        // Web (busca/leitura/mapeamento; nenhuma escreve)
        "web_search", "web_fetch", "web_map", "web_crawl",
        // Arquivos (somente leitura/listagem/busca)
        "file_read", "file_list", "file_search", "show_file",
        // Memória e conhecimento (consulta)
        "memory_search", "knowledge_search", "notes_read",
        // Conectores e APIs (listagem/consulta)
        "conectores_listar", "conector_acoes", "webapi_list", "webapi_get",
        // Mercado/carteira (consulta de dados, sem ordens nem transferências)
        "market_price", "market_candles", "market_liquidity", "market_discover", "market_token_info",
        "wallet_get_address", "wallet_get_balance", "wallet_list_tokens", "trade_list",
        // Listagens de agendamentos/webhooks/cofre/páginas/equipe
        "cron_list", "trigger_list", "webhook_list", "cofre_listar", "team_status", "page_read", "page_list",
    )

    /**
     * A chamada pode ser pré-buscada em paralelo? Só se a ferramenta é read-only e não há gate de ação
     * (aprovação humana) pendente/aplicável para ela.
     */
    fun parallelizable(callName: String, hasActionGate: Boolean): Boolean = callName in SET && !hasActionGate
}
