package dev.fluwy.app.prompts

// Lince: motor de leitura da web (scrape, mapa e crawl) — descrições das ferramentas e avisos de resultado.
internal object DefaultsLince {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "Lince (leitura da web)", title = title,
        description = "Ferramentas web_fetch, web_map e web_crawl (motor Lince).", default = default)

    val all = listOf(
        p("lince.schema_fetch", "Descrição da ferramenta web_fetch", """Lince: lê uma página e devolve Markdown limpo (títulos, listas, tabelas, links). Tenta HTTP e, se o site exigir JavaScript ou bloquear, abre sozinho num navegador invisível (sem mexer no seu browser). Use para LER. Para clicar, preencher ou logar, use browser_*. from_browser=true converte em Markdown a página aberta agora no seu browser (depois de navegar/logar)."""),
        p("lince.schema_map", "Descrição da ferramenta web_map", """Lince: lista as URLs de um site (sitemap + links da página), com o texto de cada link. Use para achar a página certa antes de ler; search filtra por palavra na URL ou no texto."""),
        p("lince.schema_crawl", "Descrição da ferramenta web_crawl", """Lince: lê várias páginas de um mesmo site (até 25), seguindo links internos em ritmo educado e respeitando o robots.txt. Devolve o Markdown de cada página e salva tudo em lince/<site>/ no workspace. include_paths limita a seções (ex.: /blog/*)."""),
        p("lince.challenge", "Lince: verificação humana pendente", """AGUARDANDO: {{domain}} mostrou uma verificação humana ({{reason}}). Um card foi enviado ao usuário para resolver; a leitura continua sozinha depois. Não tente contornar nem abrir outro navegador para este site."""),
        p("lince.crawl_saved", "Lince: crawl salvo", """{{count}} páginas salvas em {{dir}} (uma por arquivo .md). Leia arquivos específicos com file_read se precisar do texto completo."""),
    )
}
