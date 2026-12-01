package dev.fluwy.app.prompts

// Falhas de ferramenta: chamada idêntica bloqueada, host bloqueado, avisos de loop e registro preservado na compactação.
internal object DefaultsFalhasFerramenta {
    private fun p(id: String, title: String, default: String) = PromptDef(id = id, group = "Falhas de ferramenta", title = title,
        description = "Texto devolvido ao modelo como resultado da ferramenta quando uma chamada falha ou é bloqueada.", default = default)

    val all = listOf(
        p("tool_fail.identical_blocked", "Chamada idêntica a uma que falhou (não executada)",
            """ERRO: chamada idêntica à que falhou em {{at}} ({{tool}} com os mesmos argumentos; não foi executada de novo). Motivo: {{error}}. Mude: {{fix}}."""),
        p("tool_fail.generic_fix", "Como corrigir (genérico)",
            """altere os argumentos que o erro indica (campo faltante ou valor inválido) antes de chamar de novo, ou use outra ferramenta; se não souber corrigir, explique o bloqueio ao usuário"""),
        p("tool_fail.missing_field_fix", "Como corrigir: campo faltante",
            """envie o campo {{field}}{{#example}} — ex.: {{example}}{{/example}}"""),
        p("tool_fail.host_blocked", "Host já bloqueado/limitado nesta sessão",
            """ERRO: {{host}} já respondeu {{reason}} nesta sessão às {{at}}; {{tool}} não foi executado. Mude: use outra fonte (web_search, outro site ou uma Web API do Hub com webapi_call) ou peça ao usuário, com ask_user, para abrir {{host}} na aba Browser e concluir login/verificação."""),
        p("tool_fail.stop_note", "Aviso ao modelo: turno encerrado por repetição",
            """[Sistema] Turno encerrado: {{tool}} foi chamada de novo com argumentos idênticos aos de uma chamada que já falhou. Na próxima resposta mude os argumentos conforme o erro, use outra ferramenta ou explique o bloqueio ao usuário."""),
        p("tool_fail.generic_advice", "Diagnóstico genérico de falha",
            """[Diagnóstico] A chamada falhou. O que fazer: leia a 1ª linha do erro, corrija o campo indicado e só então chame de novo; não repita os mesmos argumentos."""),
        p("tool_fail.ledger", "Compactação: últimas chamadas por ferramenta",
            """## Últimas chamadas de ferramentas (parâmetros exatos; segredos ocultos)
{{lines}}
Próximo passo: continue a partir da última chamada bem-sucedida usando EXATAMENTE os parâmetros acima (copie url_template, code_file, path etc.); não repita uma chamada marcada como FALHOU sem mudar o que o erro indica."""),
        p("webapi.missing_url_template", "Web API: url_template ausente",
            """ERRO: falta url_template, obrigatório em {{tool}} no modo browser (o padrão). Exemplo: {"url_template":"{{example}}","code_file":"{{code_file}}","args":{"query":"tênis"}}.{{#last}} Último url_template usado nesta sessão: {{last}}{{/last}} Para requisição direta sem página, use mode="http" com a especificação http."""),
        p("webapi.url_template_inherited", "Web API: url_template herdado",
            """(nota: url_template não foi enviado; usei o {{source}}: {{url}}. Envie url_template explicitamente nas próximas chamadas.)"""),
        p("webapi.code_file_inherited", "Web API: code_file deduzido",
            """(nota: code e code_file não foram enviados; usei code_file="{{path}}", o .js escrito há pouco. Nas próximas chamadas, passe code_file explicitamente.)"""),
        p("webapi.schema_get", "Descrição da ferramenta webapi_get",
            """Mostra uma Web API do hub por inteiro: url_template, parâmetros, wait_for e o CÓDIGO salvo. As APIs do hub ficam no banco do app, não em arquivos: não procure com shell/find. Use para copiar ou ajustar uma API existente."""),
        p("web_fetch.not_found_hint", "web_fetch: dica para 404",
            """Dica: essa URL não existe (404/410). Não monte URLs a partir de títulos ou palavras da busca: use web_search para achar o link real e abra um link exatamente como a busca devolveu."""),
        p("tool_fail.whole_system_search", "shell: busca no sistema inteiro bloqueada",
            """ERRO: não vasculhe o sistema inteiro (/, /vendor, /system…) — isso leva horas e não acha os arquivos do agente. Mude: procure só em /root/workspace{{#section}} (compartilhado por todos os agentes da seção){{/section}} com file_list ou `find /root/workspace -maxdepth 3`. Web APIs do hub NÃO ficam em arquivos: use webapi_list e webapi_get {"api":"<slug>"} para ver template e código. Se o arquivo não estiver no workspace, ele não existe: diga o que falta e encerre."""),
        p("tool_fail.truncated_args", "Argumentos cortados/JSON inválido",
            """ERRO: os argumentos de {{tool}} chegaram cortados ou com JSON inválido (resposta grande demais); nada foi executado. Mude: envie uma chamada menor — código/arquivo grande vai antes com file_write em partes (1ª append=false, seguintes append=true, até ~150 linhas) e depois referencie o arquivo (ex.: webapi_test com code_file="api.js"); não repita a mesma chamada gigante."""),
        p("tool_fail.repeated", "Leitura idêntica repetida (não executada)",
            """ERRO: {{tool}} já rodou {{n}}× nesta tarefa com exatamente estes argumentos; não executei de novo. Mude: use o resultado anterior, troque os argumentos (outra página, outro termo, max_results maior) ou avance para a entrega.{{#last}}
Resultado anterior (início):
{{last}}{{/last}}"""),
    )
}
