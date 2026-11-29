package dev.fluwy.app.prompts

// Memória de exploração (agente geral) e modo http das Web APIs.
internal object DefaultsExploracao {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "Exploração web", title = title,
        description = "Trecho montado conforme o contexto (memória de exploração / Web APIs http).", default = default)

    val all = listOf(
        p("explore.block", "Bloco <exploration_log> no prompt", """## Memória de exploração desta tarefa (sobrevive à compactação)
Sites, URLs, achados e buscas que você JÁ fez. Antes de abrir um site ou buscar, confira aqui: não refaça o que já sabe; volte a um site só com um motivo novo (outra página, outro dado). Registre conclusões com exploration_note."""),
        p("explore.url_seen", "Aviso: URL já visitada", """[Memória de exploração] Você JÁ visitou esta URL ({{count}}×): {{url}}
O que já se sabe de {{domain}}:
{{known}}
Não repita sem motivo novo: use o que já sabe, ou explore outra página/dado. Se descobriu algo, registre com exploration_note."""),
        p("explore.domain_seen", "Aviso: domínio já explorado", """[Memória de exploração] {{domain}} já foi explorado ({{visits}} visita(s)). Já se sabe:
{{known}}
Aproveite isso; só insista neste site se for buscar algo que ainda não está acima."""),
        p("explore.search_seen", "Aviso: busca já feita", """[Memória de exploração] Esta busca já foi feita ({{count}}×): "{{query}}". Resultados-chave anteriores:
{{top}}
Não repita a mesma consulta: abra um desses resultados, refine os termos ou avance."""),
        p("explore.tool_note", "Descrição da ferramenta exploration_note", """Anota uma conclusão curta sobre um site/URL na memória de exploração da tarefa (ex.: "a busca usa /api/search?q=, JSON sem login", "seletor .price funciona", "bloqueia com captcha"). Fica no <exploration_log> mesmo após a compactação, para você não voltar ao mesmo site como se fosse novo."""),
        p("explore.nudge", "Nudge 1: exploração sem progresso", """[Sistema] {{#pingpong}}Você está alternando entre {{domain}} e {{other}} sem achar nada novo.{{/pingpong}}{{^pingpong}}Você voltou a {{domain}} {{limit}} vezes sem nenhum achado novo.{{/pingpong}} Pare e releia o <exploration_log>: o que falta de fato? Escolha uma abordagem diferente (outra fonte, outro endpoint, webapi_probe, perguntar ao usuário) em vez de revisitar."""),
        p("explore.nudge_strong", "Nudge 2: exploração sem progresso", """[Sistema] AVISO FINAL: {{#pingpong}}de novo ida e volta entre {{domain}} e {{other}}{{/pingpong}}{{^pingpong}}de novo {{domain}} sem informação nova{{/pingpong}}. Na próxima repetição sem avanço a tarefa para e o usuário será consultado. Use o que já sabe para entregar algo, ou mude completamente de abordagem agora."""),
        p("explore.stop", "Parada: exploração sem progresso", """Parei: {{#pingpong}}fiquei alternando entre {{domain}} e {{other}}{{/pingpong}}{{^pingpong}}voltei várias vezes a {{domain}}{{/pingpong}} sem descobrir nada novo, mesmo depois de avisos. Diga como prefere seguir (outra fonte, um dado específico, ou entregar com o que já foi encontrado) e envie continuar."""),
        p("webapi.http_invalid", "Web API http: especificação inválida", """ERRO: especificação http inválida. Corrija e teste de novo:
{{errors}}
Formato: {"method":"GET","url":"https://site.com/api/busca?q={{lb}}query}}","headers":{"Accept":"application/json"},"query":{},"body":"","body_type":"json","results_path":"$.items","fields":{"titulo":"$.title"},"use_cookies":false,"timeout_s":30}"""),
        p("webapi.http_paused", "Web API http: testes pausados", """PAUSADO: 12 testes seguidos sem passar. Explique ao usuário, em poucas linhas, o que bloqueia (endpoint exige estado da página, login, assinatura) e o que tentaria a seguir. Não contorne este limite; quando o usuário responder, os testes voltam a ser liberados."""),
        p("webapi.http_fallback", "Web API http: quando cair para browser", """Se o endpoint exige estado da página (token/assinatura gerados por JS, CSRF, cookies que só a página cria) ou o dado só existe no DOM, volte para o modo browser (url_template + code)."""),
        p("webapi.http_save_untested", "Web API http: salvar sem teste", """RECUSADO: rode webapi_test com mode="http" e esta mesma especificação http até PASSAR antes de salvar."""),
        p("webapi.probe_modes", "Web API: recomendação de modo no probe", """Modo recomendado por endpoint (prefira mode=http quando indicado: requisição direta, sem browser, mais rápida e estável; use browser quando precisar de DOM/JS do site):
{{lines}}"""),
        p("webapi.schema_mode", "Web API: campo mode", """browser (padrão: WebView + code) ou http (requisição direta sem browser, declarada em http). Prefira http quando o webapi_probe achar um endpoint JSON reproduzível sem estado de página."""),
        p("webapi.schema_http", "Web API: campo http", """Só com mode=http. JSON: {"method":"GET|POST|PUT|PATCH|DELETE","url":"https://host/caminho?x={{lb}}param}}","headers":{…},"query":{"q":"{{lb}}query}}"},"body":"…","body_type":"json|form|text","results_path":"$.data.items","fields":{"nome":"$.title"},"use_cookies":false,"timeout_s":30}. {{lb}}param}} vem de args (codificado conforme o lugar); segredos com {{lb}}secret:nome}}. Só https; host fixo; sem Host/Cookie/Proxy-*/Sec-*; use_cookies envia os cookies do browser do app só ao próprio domínio (endpoints com login)."""),
        p("webapi.schema_test_http", "Web API: descrição do teste com modo http", """Com mode="http" + http={…} testa uma requisição direta (sem WebView): prefira quando o webapi_probe indicar mode=http; caia para browser quando precisar de DOM/JS do site. Métodos PUT/PATCH/DELETE ou sensitive=true testam sem enviar."""),
    )
}
