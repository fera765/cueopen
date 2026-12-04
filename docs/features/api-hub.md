# API Hub (Web APIs, WhatsApp e servidor local)

## Propósito

O API Hub transforma sites em "APIs" chamáveis pelo agente, por fluxos e por outros apps locais. Cada Web API é um par *template de URL + código JS* executado num WebView próprio do app, que reaproveita perfil (logins), proxy e palco off-screen do browser. O WhatsApp Web é integrado como caso especial, com webhook de mensagens recebidas.

## Arquivos principais

| Arquivo | Papel |
|---|---|
| `browser/WebApiHub.kt` | Catálogo: nativas (`assets/webapi/builtins.json`) + do usuário/IA (mesmo slug sobrepõe). `call`, `catalog`, `doc`, `relevant`, `dryOk`, estatísticas. |
| `browser/WebApiRunner.kt` | Motor: monta URL, navega, espera `wait_for`, injeta bibliotecas, roda o código e devolve envelope JSON. `probe` e `network` para descoberta. |
| `browser/WebApiFs.kt` | Ponte JS `__fluwyFs` (ler/escrever/listar arquivos e emitir chunks) restrita à área de trabalho da chamada. |
| `browser/WaLocalServer.kt` | Servidor HTTP mínimo em `127.0.0.1:8787` (até 8797) para webhook do WhatsApp e Web APIs. |
| `browser/WhatsAppHub.kt` | Config (bloqueados/permitidos/sem grupos), escutador WA-JS, disparo de fluxos. |
| `agent/AgentWebApiTools.kt` | Ferramentas `webapi_list/call/test/save/probe`. |
| `agent/AgentWebApiTemplate.kt` | `webapi_get` (template, params e código de uma API; as APIs ficam no banco, não em arquivos) e herança de `url_template` (obrigatório no modo browser): último teste aprovado → API em edição → erro com exemplo e último template usado. |
| `agent/AgentWebApiInspect.kt` | `webapi_inspect` e `webapi_promote`. |
| `agent/AgentSources.kt`, `SourceOrder.kt` | Bloco `<fontes_sugeridas>` e nudge da ordem de fontes. |
| `data/Models.kt` | `WebApi` (slug, urlTemplate, code, params, waitFor, desktop, inject, sensitive, mode, http, estatísticas). |
| `browser/WebApiHttp*.kt`, `WebApiModeAdvisor.kt`, `agent/AgentWebApiHttp.kt` | Modo http (sem WebView): segurança, template/mapeamento, motor OkHttp, decisão de modo, ferramentas. |

## Núcleo de execução (WebApiExecutor)

Toda execução passa por `browser/WebApiExecutor.kt` (agente, workers, fluxos, gatilhos, servidor local, `webapi_test`, criação guiada, promoção e o Concluir da verificação humana). `WebApiHub.call` = chamada real (trava de site, cache, estatísticas e estado); `WebApiHub.execute` = rascunho (`draft`: sem trava/cache/schema de saída). Motores entram por `Engine` (OkHttp em `WebApiHttpRunner`, WebView do pool em `WebApiRunner`), então o pipeline é testável na JVM.

Etapas: resolver args (obrigatórios + padrões) → validar schema (`WebApiSchema`; estrito só no agente) → trava `HostVerificationGate` → cache → plano (http | browser) → executar (http com queda estrutural para browser) → detectar bloqueio (`needs_human` segura o site) → extrair (dry-run, vazio explícito, **host final esperado** `WebApiHostCheck`: proxy/tradutor como `*.translate.goog` ou outro site = `ok:false, unexpected_host:true` com erro claro) → validar saída (`outputSchema`) → gravar cache.

Telemetria por etapa: `WebApiTelemetry` (últimas 40 chamadas; `report()` para o diagnóstico; falhas vão para o ActivityLog como `etapas: …`).

Estado e versão (`WebApiLifecycle`): `state` draft/tested/active/broken (vazio = antiga = ativa); `version` sobe no `Store.upsertWebApi` quando template/código/http/params mudam; 3 falhas seguidas reais (não verificação humana, ritmo ou args faltando) → `broken` (marcado no catálogo), um sucesso volta a `active`. Pacote importado entra como `draft` e vira `active` ao passar no teste.

Teste de contrato (`WebApiContract`: args de exemplo + mínimo de resultados + campos preenchidos): derivado do `webapi_test` que passou e conferido no `webapi_save`; `webapi_promote` exige que a versão http também passe; vai no `.fluwyapi.json` (`contract`, `api_version`; ausentes em pacotes antigos). Testes: `WebApiExecutorTest`, `WebApiLifecycleTest`.

## Nativa: mercadolivre_busca
Pacote do usuário incorporado em `assets/webapi/builtins.json` (`version: 2`, `state: active`, contrato `{"query":"notebook"}` → ≥1 resultado com `title`/`url`, `outputSchema` title/price/url). Cópia instalada antes (upload/manual/ia com versão menor) é substituída pela nativa mantendo ligado/estatísticas (`WebApiHub.supersedes`); edição posterior do usuário continua valendo. Teste: `MercadoLivreBuiltinTest`.

## Modelo de dados

- Slug válido: `^[a-z][a-z0-9_]{2,39}$`.
- Cópia salva de uma nativa guarda só `enabled`/estatísticas; o código vem sempre do app. Versão editada (`builtin=false`) vale inteira.
- `sensitive = true`: ação externa (ex.: enviar mensagem); exige `confirmed=true`.
- Persistência via `Store` (`webApis`); preferência `webapi_hub/reset_v1` zerou o hub uma única vez.

## Fluxo de uma chamada

```mermaid
sequenceDiagram
  participant Ag as Agente/Fluxo/HTTP local
  participant Hub as WebApiHub.call
  participant Run as WebApiRunner.run
  participant WV as WebView __webapi__
  Ag->>Hub: slug + args
  Hub->>Hub: valida params obrigatórios; injeta __wa_policy em whatsapp_*
  Hub->>Run: run(timeout 100 s, workspace)
  Run->>WV: URL do template, wait_for, inject libs, código async(args, api)
  WV-->>Run: resultado / api.emit(chunks)
  Run-->>Hub: envelope JSON {ok, ...}
  Hub->>Hub: dryOk + runs/errors/lastError
```

- Dois WebViews: `__webapi__` (geral) e `__webapi_wa__` (só WhatsApp Web, para não recarregar a cada chamada), cada um com seu mutex.
- Sem chat, a área de trabalho é `sandbox.workspaceFor("api-hub")`.
- Bibliotecas `inject` (https) são baixadas e guardadas por 24 h.
- `__dry_run`: a API valida e para antes de agir; vira sucesso simulado.

## Modo http (sem browser)

`WebApi.mode` = `"browser"` (padrão; APIs e pacotes antigos) ou `"http"` com `WebApi.http: WebApiHttpSpec` (method, url com `{{param}}`, headers, query, body + `body_type` json/form/text, `results_path` e `fields` em JSONPath simples — `$`, `.a`, `['a']`, `[n]`, `[*]`, `.*` —, `use_cookies`, `timeout_s`). `WebApiHub.execute` escolhe o motor (`WebApiModeAdvisor.effectiveMode`): http só com especificação.

**Decisão:** cliente HTTP nativo do app (OkHttp 4.12, já dependência), não curl/wget no sandbox: roda no processo do app, herda o proxy do browser (`proxyHttpClient(BROWSER)`), permite DNS próprio (anti-SSRF), limites de tamanho/tempo e acesso ao `CookieManager` do WebView sem expor nada ao terminal. Não há motor JS sem WebView no app; por isso o mapeamento é **declarativo** (JSONPath + fields) — seguro, testável na JVM e sem executar código do modelo. Transformação que precisa de JS/DOM = modo browser.

`browser/WebApiHttpRunner.kt` + `WebApiHttpGuard.kt` + `WebApiHttpTemplate.kt`:
- Só `https`; exceção `http://127.0.0.1:8787–8797` (servidor local do app). Sem usuário/senha na URL; host fixo no template (não pode vir de argumento).
- SSRF: bloqueia localhost, `.local/.internal/.lan`, IPs privados, loopback, link-local (169.254), CGNAT, ULA e IPv4 mapeado — no texto da URL e no DNS (`SafeDns`, cada IP resolvido; barra DNS rebinding). Redirecionamentos manuais (máx. 5), cada salto revalidado; ao trocar de host os cabeçalhos próprios caem.
- Cabeçalhos proibidos: Host, Cookie, Content-Length, Transfer-Encoding, Connection, Accept-Encoding, Proxy-*, Sec-*, X-Forwarded-For…; sem CR/LF.
- Resposta ≤ 2 MB; gzip transparente do OkHttp (br não é anunciado); timeouts connect 15 s / leitura `timeout_s` (3–90).
- Cookies: com `use_cookies`, `CookieManager.getCookie(url)` de cada salto — só os cookies daquele domínio.
- Template: `{{param}}` codificado por contexto (URL-encode na URL/form, escape JSON no body — impede injeção de campos); `{{secret:x}}` resolvido pelo cofre da sessão só na execução (sem sessão → recusado).
- PUT/PATCH/DELETE ou `sensitive=true` → API sensível (`confirmed=true`) e o `webapi_test` só monta e valida (não envia).

Ferramentas: `webapi_probe` anota cada endpoint com `mode=http|browser` (`WebApiModeAdvisor`: JSON 2xx https sem parâmetros assinados/CSRF → http). `webapi_test`/`webapi_save` aceitam `mode="http"` + `http={…}` (salvar exige teste que passou com a mesma especificação). `webapi_call`, fluxos, servidor local e o teste de instalação passam por `execute`. Pacote `.fluwyapi.json` leva `mode` e `http` (ausente = browser).

## Intersticiais, resultado vazio, inspeção e promoção

- **Intersticiais** (`browser/InterstitialClassifier.kt` puro + `InterstitialDismiss.kt`): após carregar, o `WebApiRunner`, o `webapi_inspect` e o `browser_navigate` do agente coletam os botões visíveis e fecham banners "continuar na Web/agora não", consentimento de cookies (rejeitar → só necessários) e login opcional ("não, obrigado"; "fechar" só dentro de diálogo/banner). Regras de texto/aria pt/en/es; nunca clica em comprar/assinar, entrar/cadastrar, aceitar/concordar/permitir, instalar/abrir app, enviar/confirmar. Até 3 rodadas; o que foi fechado vai para o envelope (`interstitials_closed`), o ActivityLog e o resultado do navegador. WhatsApp Web fica de fora.
- **Vazio explícito** (`WebApiEmptyResult`): `ok:true` com `results` vazio, `count:0` ou `data` nula ganha `empty:true` + `hint` em `WebApiHub.call` (agente, fluxos, HTTP local); `webapi_call` prefixa `VAZIO (empty:true)`. No ActivityLog a chamada aparece como `VAZIO` e o resumo conta "aviso(s): 0 resultados".
- **`webapi_inspect`** (criador): script de leitura na página da API já carregada (mesma URL, ignorando `#`, = sem recarregar), saída bruta compacta (≤ 6 000 caracteres), não conta como teste; achados entram no exploration log.
- **`webapi_promote`**: troca uma API browser por mode=http quando um `webapi_test mode=http` passou com a mesma especificação e `WebApiPromotion.compare` confirma os mesmos dados (ambos com resultados, ≥ 60% da quantidade, ≥ 50% dos valores do browser presentes no http). APIs sensíveis ou métodos mutáveis não são promovidos.

## Resiliência a falta de memória

- Qualquer API roda a qualquer momento, em paralelo com outras e com os chats; não há fila nem bloqueio por memória.
- Se o renderer cair no meio de uma chamada, APIs de leitura (não `sensitive` e sem verbo de escrita no slug) repetem 1 vez (`retried:true`).
- **WhatsApp**: a página nunca é estacionada pela frota; após uma queda é recriada na hora e as mensagens não lidas do período são recuperadas sem duplicar no webhook.
- Detalhes: [browser.md](browser.md).

## Verificação humana e bloqueios (o que fazemos e o que não fazemos)
Arquivos: `browser/WebApiAntiBlock.kt` (`ChallengeDetect`, `WebApiResponseCache`), `HostPacing` (em `BrowserHost.kt`), `agent/AgentHumanVerification.kt`.

Fazemos (legítimo):
- **Modo http primeiro**: endpoints JSON oficiais/públicos (`mode=http`) são preferidos ao browser; promoção via `webapi_promote`.
- **Cache curto**: leituras idênticas (mesma API + mesmos args, sem `__*`) dentro de `WebApi.cacheTtlS` (padrão 30 s; 0 desliga) voltam do cache com `cached:true`. Não vale para APIs sensíveis, com verbo de escrita no slug, WhatsApp, dry-run ou stream; só guarda `ok:true` não vazio.
- **Ritmo por domínio**: `HostPacing` (intervalo mínimo + recuo 10 s/30 s/60 s/…) é o mesmo para browser, modo http e `WebApiRunner`. Em 429/403/503 o http registra o recuo (respeitando `Retry-After`, via `HostPacing.cooldown`) e devolve `retry_after_s`, sem repetir em loop.
- **Sessão do usuário**: `use_cookies` envia os cookies do Browser do app só para o domínio da própria URL (APIs de contas do próprio usuário).
- **Detecção precoce**: página de captcha/Cloudflare/“tráfego incomum” (http: corpo/cabeçalhos; browser: `api.blocked()`) devolve `blocked:true, needs_human:true` com URL. No chat aparece o card “Verificação necessária — <site>” (`HUMAN_VERIFY_STEP`, estado em `agent/HumanVerifications`): **Resolver** abre a página exata em tela cheia (`humanverify/{id}`, browser do app com os mesmos cookies); **Concluir** fecha a tela, reexecuta UMA vez a chamada que falhou e, se o bloqueio saiu, retoma o agente com o resultado (senão o card volta a pendente com aviso). Enquanto pendente, o agente pausa (WAITING_USER) e novas `webapi_call` da conversa não executam. Notificação “Verificação necessária” abre o chat (NotificationRouter). O app nunca resolve captcha. Teste: `HumanVerificationsTest`.
  - **Resolver** (`ui/HumanVerifyUi.kt`): mostra a WebView travada do pool (mesma instância/URL), tirada de qualquer pai, em tela cheia, com foco/toque/teclado; antes `HumanVerifyTab.prepare` desliga o modo lite (imagens do desafio), dispara `resume` e, se o desafio carregou no lite, recarrega 1×. Aba reciclada → fallback: Browser do app (mesmo cookie store) na mesma URL, com aviso.
  - **Falso positivo** (Mercado Livre com "captcha" em scripts/reCAPTCHA invisível): `api.blocked()` só conta widget de desafio visível (>30 px, não oculto, não `size=invisible`); o runner bloqueia já apenas em URL de desafio (`CaptchaDetect.challengeUrl`: `/captcha/`, `/captcha/wall`, `/challenge`, Google /sorry…); outros sinais só depois da extração (`CaptchaDetect.decide`: resultados válidos → aviso no ActivityLog, não bloqueio). Teste: `CaptchaFalsePositiveTest` (fixtures `test/resources/webapi/ml_*.html`).
  - **Concluir**: `CaptchaDetect` (reCAPTCHA, hCaptcha, Turnstile, Cloudflare, Google /sorry, Amazon, Mercado Livre captcha/wall; ignora reCAPTCHA invisível) confere a MESMA aba; desafio ainda visível → volta a pendente com o motivo, sem requisição; livre → refaz 1× na mesma aba (`forceKey`), libera o site no `HostVerificationGate` e destrava a aba. A tela fecha sozinha ao resolver. Teste: `HumanVerifyFlowTest`, `CaptchaDetectTest`.
- **Sem padrões que irritam o site**: uma aba de API por vez (lock), recarga só quando a URL muda, repetição automática só em queda do renderer.

Não fazemos (e por quê): resolver ou contornar captcha, falsificar fingerprint/UA por chamada, rodízio de IP/identidade/contas para fugir de bloqueio. Isso viola os termos dos sites, pode bloquear a conta do usuário e é o que os mecanismos anti-bot existem para impedir; a verificação é sempre do usuário.

## Criação pela IA

Modo `webApiBuilder`: `webapi_probe` (lista fetch/XHR e estados JSON embutidos como `__NEXT_DATA__`) → `webapi_test` → `webapi_save` (só após teste que passou com o mesmo código e template).

## WhatsApp

- `WhatsAppHub.start` liga o escutador; `tick` a cada ~3 s lê a fila do WA-JS (`chat.new_message`). Sem página pronta, chama `whatsapp_status` no máximo 1×/min.
- `dispatch` descarta: `from_me` (salvo `includeFromMe`), `status@broadcast`, tipos de protocolo (`NOISE`), mensagens terminadas em `BOT_MARK` (U+2063, evita eco do atendente) e chats não permitidos.
- Mensagens aceitas vão para "recentes" (30), para o `WaLocalServer` e disparam fluxos com gatilho "Mensagem no WhatsApp" (`nodeMatches`: conversa, tipo, palavra-chave). Mensagens que chegam com o fluxo rodando ficam pendentes e disparam em ordem.
- `policyJson` (regras do usuário) é sempre injetado pelo app, nunca pelo modelo.

### Histórico e mídia (`assets/webapi/wa-history.js`, anexado ao helpers.js)
- `whatsapp_history {chat, limit≤100, before, after, from_me, types, search, max_seconds}`: `chat` aceita número (com/sem DDI e o 9), nome (ambíguo → erro com ids para `ask_select`), jid `@c.us`/`@lid` (número acha a conversa indexada por @lid) ou id de grupo. Política `__wa_policy` vale para o id e para o telefone por trás do @lid.
- Carrega mensagens antigas com `WPP.chat.getMessages(chat, {direction:'before', id})` em lotes de 50 até `limit`, `max_seconds` (3–60) ou 5000 varridas; `reached_start` quando `noEarlierMsgs`. Próxima página: `before=<cursor>` (`<epoch>|<id>`); `timed_out` devolve cursor para continuar.
- Mensagem: `{id, ts, from, from_me, type, text≤max_chars, author/author_name/author_phone (grupos; @lid→número via ContactStore), quoted, media{type,mime,filename,size}}`; nunca o body de mídia (miniatura base64). Notificações de sistema saem, salvo em `types`. Acima de ~24 KB os textos encurtam e vem `summary`.
- `whatsapp_download_media {msg_id, max_mb≤64}`: baixa sob demanda; o `data_url` vira arquivo em `webapi_files/`.
- Testes: `WaHistoryJsTest` roda o JS real em node com payloads do WA-JS (`test/resources/wa/`); pulado sem node.

## Servidor local (WaLocalServer)

| Rota | Função |
|---|---|
| `GET /whatsapp/<token>?since=&limit=&wait=` | Últimas mensagens (long-poll até 25 s). |
| `GET /whatsapp/<token>/schema` | Esquema do evento. |
| `POST /whatsapp/<token>` | Injeta evento e dispara fluxos. |
| `GET /webapi/<token>` | Catálogo das APIs. |
| `POST /webapi/<token>/<slug>` | Executa; resposta `text/event-stream` (`event: chunk` / `event: result`). |

Token errado → 403. Eventos só em memória (últimos 200). Token gerado como `wa_` + 20 hex.

## Segurança

- Servidor escuta só em `127.0.0.1`.
- `WebApiFs` exige token de uso único da chamada em andamento, caminho canônico dentro da raiz, bloqueia `.fluwy` e limita a 30 MB.
- APIs `sensitive` sem `confirmed=true` retornam `RECUSADO`.
- Enviar para si mesmo (`agent/SelfSend`): `to:"me"`/`"self"` (ou sem `to`) em `whatsapp_send_*` vira o próprio número conectado (`api.waMe` em `waChatId`). Vale como confirmação SOMENTE para o próprio número e só se o pedido veio do usuário no turno ("me mande", "no meu WhatsApp", "para mim mesmo") ou de um gatilho/monitoramento desta conversa cuja instrução (escrita pelo usuário) pede envio a ele no WhatsApp. Conteúdo externo nunca autoconfirma; lista ou outro número continuam exigindo confirmação. Limites anti-spam do `waGuard` continuam valendo. Fluxos aceitam `to:"me"` no nó Web API.
- Regras de contatos do WhatsApp não podem ser sobrescritas pelo modelo (`__wa_policy` é substituído).

## Webhooks do Hub (`webhooks/`)

Item do Hub do tipo **webhook**: fonte de eventos com **formato de saída** obrigatório (`event_schema`: JSON Schema ou exemplo; o schema é inferido do exemplo). Entidade `HubWebhook` (irmã de `WebApi`), persistida em `files/webhooks/webhooks.json` por `WebhookQueue` (gravação atômica).

Origens:
- **push** — `POST http://127.0.0.1:<porta>/hook/<slug>/<token>` (corpo JSON; `GET` devolve schema e exemplo). Da internet, só com o **túnel opcional** (abaixo).
- **poll** — `WebhookPollLoop`: uma corrotina por webhook no processo mantido pelo serviço em primeiro plano (`SandboxService`, o mesmo do WhatsApp/browser; o loop o inicia com "Webhooks ativos"). Roda uma Web API de leitura do Hub ou uma ação de leitura de conector e gera 1 evento por item **novo** (`TriggerLogic.diff`; a 1ª verificação só registra a linha de base).
- **whatsapp** — o webhook existente vira o item `whatsapp` (o `WhatsAppHub.dispatch` continua igual e também chama `WebhookHub.ingest`).

```mermaid
flowchart LR
  P[POST /hook/slug/token] -->|token tempo constante, HMAC opcional, 256 KB, rate limit| I(WebhookHub.ingest)
  W[WebhookPollWorker] -->|itens novos| I
  WA[WhatsAppHub.dispatch] --> I
  I -->|valida schema, id = id do payload ou hash| Q[(WebhookQueue: eventos, ids vistos, outbox)]
  Q -->|at-least-once, backoff 5s→30min, dead-letter após 6| F[Fluxos: trigger_hub_webhook]
  Q -->|StormGuard: agrupa + teto/hora| C[Chats: gatilho de webhook → sendOrQueue]
```

### Loop de poll (`WebhookPollLoop`, `WebhookPollPolicy`, `WebhookPollWorker`)

- Intervalo por webhook `intervalSeconds` (padrão 60 s, mínimo 15 s, máx. 24 h); UI com 15 s/30 s/1/5/15/60 min e "Verificar agora"; agente: `webhook_save intervalo_s`.
- Erro → backoff exponencial (intervalo × 2^(n-1), teto 30 min) com jitter ±20 %. Limite da fonte (`retry_after_s`, `Retry-After: N`, 429/"rate limit"/quota → 60 s) → espera `max(Retry-After, backoff)` (teto 6 h); "Verificar agora" não fura o Retry-After.
- Economia de bateria: só pausa se o usuário ligar "Pausar em economia de bateria" no cartão (`PowerManager.isPowerSaveMode`; não há API pública para o modo "extremo").
- Estado persistido no webhook (`lastPollAt`, `nextPollAt`, `failures`, `retryUntil`, `pollStatus`, `cursorSec`) via `WebhookQueue.updateHook` (atualização sobre o estado atual, sem perder contadores do ingest). Cartão: "Última verificação / próxima (em N s)", situação e falhas seguidas.
- Retomada: `WebhookHub.start` (abrir o app, `BootReceiver`/BOOT_COMPLETED, reinício do processo) religa os loops. `WebhookPollWorker` virou **watchdog** único (`hubhook-watchdog`, 15 min, só com poll ativo): religa o hub/loop e roda direto os webhooks atrasados (`overdue`: 2 intervalos + 2 min). Os workers antigos por webhook são cancelados.
- Gmail incremental: o conector (Activepieces) não expõe `historyId`; se o input tem campo de busca (`q`/`query`/`search`/`search_query`) e já houve verificação, o app acrescenta `after:<cursor − 10 min>` (sem duplicar `after:`/`newer_than:`). Sem campo de busca: diff por id.

### Túnel opcional (`WebhookTunnel`, `WebhookTunnelPolicy`)

Desligado por padrão; só o usuário liga em API Hub › Webhooks › "Receber da internet (túnel)", com a própria conta, após confirmar os avisos de exposição (`acknowledgedAt`). Não há ferramenta do agente. Após reinício religa apenas se o usuário o deixou ligado.
- **Cloudflare Tunnel**: token do túnel + hostname público configurado no painel apontando para `http://localhost:8780`. Roda `cloudflared tunnel run` (token via `TUNNEL_TOKEN`).
- **ngrok**: authtoken (via `NGROK_AUTHTOKEN`), domínio reservado opcional; URL lida do log JSON.
- Binário instalado no Linux do app (Alpine: `apk`, ou download oficial cloudflared/ngrok) em `/opt/fluwy-hooks/bin`; requer o sandbox instalado.
- O túnel aponta para um **portão** (`WaLocalServer.startGate`, 127.0.0.1:8780–8786) que só atende `/hook/<slug>/<token>`; `/webapi` e `/whatsapp` nunca ficam expostos. Token na URL continua obrigatório; HMAC opcional; rate limit igual.
- Token do provedor no cofre cifrado (`CredentialVault`, Android Keystore), nunca em linha de comando, log, modelo ou ferramentas (`redact`). Cartão do webhook push mostra a URL pública (oculta, com copiar) e aviso.

### Falhas definitivas (dead-letter)

Cartão › "Falhas definitivas (N)": por entrega, destino (fluxo/chat), tentativas, erro e payload; Reenviar, Descartar, Reenviar todos, Descartar todos (`WebhookQueue.retryOne/discard/retryDead(slug)/discardDead`). Eventos com entrega pendente/dead-letter não saem da janela de 50 (payload preservado para reenvio).

### Filtros

Um só avaliador (`WebhookFilterLogic`) para gatilhos de chat e o nó de fluxo. Operadores: `eq neq contains not_contains starts_with ends_with gt gte lt lte exists not_exists in not_in regex before after` (`a|b` em contains/in; números aceitam `R$ 1.234,56`).
- Datas (`WebhookDates`): ISO, DD/MM/AAAA [HH:mm], RFC 1123 (Gmail), epoch s/ms, `hoje/ontem/amanhã/agora`, `7d/2h/30min/há 3 dias`.
- Regex segura (`SafeRegex`): ≤ 200 caracteres, sem referência para trás nem quantificador aninhado, entrada ≤ 10 000 caracteres, prazo de 50 ms.
- Texto → filtro (`WebhookFilterParser`): sinônimos pt-BR (acima de, mais de, pelo menos, no máximo, até, inclui, tem, sem, termina com, é um de, diferente de, não é, antes/depois de, desde, existe, está vazio…), "ou" → modo any, campos por sinônimo (assunto, remetente, texto, data, valor). Sempre validado contra o schema (`check`: campo, operador, valor, tipo numérico, data, regex) com **prévia** (`preview`: casa com o exemplo? quantos dos 30 eventos recentes casam).
- Nó "Webhook do API Hub": `filter_json` (estruturado) ou `filter` (texto convertido pelo parser). Editor na UI (`WebhookFilterEditor`: campo/operador/valor, E/OU, converter texto, prévia) e via agente (config `filter_json`); validado em `WfQuality.structural`.

### Servidor global, WhatsApp e auditoria

- **Servidor único** (`WaLocalServer`, 127.0.0.1:8787…): todas as rotas (`/hook/<slug>/<token>`, `/whatsapp/<token>`, `/webapi/<token>`); sobe ao abrir o app e `WebhookServerHealth` verifica a cada 30 s (socket fechado ou sem aceitar conexão → reinicia).
- **WhatsApp → webhook**: o escutador (`WhatsAppHub`) também liga quando há gatilho de chat ou fluxo ativo usando o item `whatsapp` (`WebhookHub.wantsWhatsApp`), mesmo com o "webhook do WhatsApp" desligado. Toda mensagem aceita (escutador ou catch-up) vira evento do item `whatsapp`.
- **Telefone**: op `phone` (e fallback em `contains`) compara os 8 últimos dígitos ignorando +, espaços, parênteses, hífens e `@c.us`/`@s.whatsapp.net` (tolera DDI/DDD ausentes e o 9º dígito); procura também em `from/author/sender/phone…`. "mensagem do número +55 (11) 9…" vira `chat phone <dígitos>`. Chats `@lid` não têm número no id.
- **Auditoria** (`WebhookAudit` → ActivityLog/diagnóstico, sem payload nem tokens): mensagem do WhatsApp recebida/ignorada e por quê, evento recebido, para cada gatilho de chat/fluxo "CASOU" ou "não casou — <regra> (valor: …)", duplicado, adiado (agrupamento/teto), sessão acordada.
- Agente: `chat_webhook_trigger`/`webhook_test`/`webhook_delete` aceitam slug, id ou nome (sem diferenciar maiúsculas); o erro lista os slugs válidos.

### Rate limit

`WebhookRateLimiter` persistido em `files/webhooks/rate.txt` (janela deslizante de 1 min; sobrevive a reinício).

Garantias: evento + entregas gravados numa escrita antes de entregar (sobrevive a reinício; `WebhookHub.start` retoma a outbox); idempotência por id do evento (últimos 2000 ids); últimos 50 eventos por webhook; campos extras tolerados; nulo em campo opcional (ou `nullable`/`type:["x","null"]`) é tratado como ausente (`WebhookSchema.normalizePayload`); divergência de formato é só aviso no evento (`warnings`), nunca estado de erro, e erros antigos "fora do formato" são limpos (`WebhookSchemaHealth`). O schema nativo do WhatsApp exige só `id`/`chat` (demais anuláveis) e é atualizado nas instalações existentes. `webhook_save` confere o schema contra eventos reais recentes e payloads de teste (opcionais nulos/ausentes). Token (`wh_` + 192 bits) e segredo HMAC nunca vão ao modelo, às ferramentas ou aos logs (`redacted()`, `WebhookSecurity.redact`); slug inexistente e token errado dão a mesma resposta 403. Payload no prompt do chat entra por `PromptContextPolicy.untrustedBlock`.

UI: cada webhook aparece DENTRO do grupo da sua API (`WebhookGrouping`: whatsapp → WhatsApp; poll de Web API `gmail_*` ou conector gmail → Gmail; sem grupo → grupo pela origem/nome), como bloco compacto "Webhook" (status, copiar endereço, detalhes expansíveis, ações no menu ⋮). Não há mais lista avulsa de webhooks nem card duplicado do WhatsApp; o topo da aba tem só "Webhooks" (túnel + Criar com IA). Antes (API Hub › Webhooks): estado, endereço com copiar, token oculto/mostrar/regenerar, segredo HMAC, formato de saída + exemplo copiáveis, últimos eventos, Testar, Editar com IA (`EditTargetGuard.WEBHOOK`), Pausar/Ativar, Remover, e "Criar webhook com IA" (prompt `webhook.create_ai`). Ferramentas do agente: `webhook_list`, `webhook_save`, `webhook_test`, `webhook_delete`, `chat_webhook_trigger`.

## Como estender

- Nova API nativa: adicione a `assets/webapi/builtins.json` (helpers comuns em `assets/webapi/helpers.js`).
- Nova rota local: `WaLocalServer.handle`.

## Limitações conhecidas

- O webhook depende do processo do app vivo (serviço em foreground) e do WhatsApp Web carregado.
- O catch-up só recupera mensagens ainda **não lidas**: se o usuário ler no celular durante a pausa, elas não disparam o webhook.
- O WhatsApp ainda divide o renderer com as outras abas (veja a decisão sobre processo separado em browser.md).
- Erro/sucesso detectado por busca textual (`"ok":true`) no JSON.
- Modo http: com proxy HTTP configurado o DNS é resolvido pelo proxy, então só vale a checagem de IP literal/nomes locais; sem transformação JS (use browser).
- Poll contínuo depende do serviço em primeiro plano; fabricantes com gerência agressiva de bateria podem matar o processo (o watchdog do WorkManager religa em até ~15 min). Sem "historyId" do Gmail (o conector não expõe): incremental por `after:` só com campo de busca.
- Túnel exige o Linux do app instalado e rede para baixar o binário; Cloudflare exige domínio na conta do usuário. O binário não vai no APK: é baixado sob demanda.
- O servidor HTTP é minimalista (parsing manual, thread por conexão).

### Robustez (diag 01/12)
- A aba precisa estar no site pedido antes de rodar o código (`WebApiPool.sameOrigin`); senão a chamada falha sem executar nada.
- Template de URL que não responde na página anterior é montado numa página em branco.
- 429/rate limit vira `RATE_LIMIT`: sem repetição automática e com `retry_after_s: 120`.
- A dica "algum await não terminou" só aparece quando a etapa realmente esgotou o tempo.
- Webhooks de poll sem gatilho/fluxo ficam "em espera" e não ocupam a aba das Web APIs; a linha de base é refeita quando surgir um consumidor.

## Envio de mídia pelo WhatsApp (`whatsapp_send_file`)
- `attach` aceita `pix:…` (de `pix_qr`), caminho do workspace, URL https ou data URL; vira `file_path`/`file` antes da validação (`agent/WaMediaArgs.kt`, `agent/AgentWaSend.kt`). Campos de anexo nunca são descartados: sem arquivo, o erro cita `attach`, `file_path` e `file`; handle Pix não resolvido gera erro com o handle.
- Pix: `as=image` envia o QR (data URL PNG), `as=code` troca para `whatsapp_send_text` com o copia-e-cola, `both` envia a imagem com o código na legenda (`vault/PixAttach.kt`).
- Tipos: imagem (jpg/png/webp), vídeo (mp4), áudio como arquivo (mp3) e mensagem de voz (`voice=true`: mp3/m4a/wav são convertidos para ogg/opus com o ffmpeg do Alpine), documento e figurinha (até 1 MB). Limite geral de 16 MB.
- Vários destinatários: `to` como lista (ou separado por vírgula), até 20; um único card de aprovação para a lista e pausa de 4 s entre envios. As regras do WhatsApp (bloqueados, só permitidos, sem grupos) continuam valendo a cada envio.

## Lista dinâmica (`ask_select`)
Card de seleção múltipla (busca, "Selecionar todos" sobre os itens filtrados, contador, Confirmar; LazyColumn para centenas de itens) — `ui/SelectCard.kt`, modelo puro em `agent/SelectModel.kt`, ferramenta em `agent/AgentSelectTool.kt`. Fontes: `items` do modelo, `whatsapp_contacts|whatsapp_groups|whatsapp_chats` (paginado via `whatsapp_chats`), `files` (workspace) e `webapi:<slug>` (só APIs sem efeito externo). Ao confirmar, o chat mostra o chip "Selecionados: N" e o modelo recebe só os ids. Quando o usuário pede envio pelo WhatsApp sem destinatário, o agente abre `ask_select source=whatsapp_contacts`.

## Zero browser: http primeiro (diag10)
- O browser serve para **criar/mapear** a Web API. Após uma execução browser com sucesso, `WebApiSpecDiscovery` lê o tráfego fetch/XHR da própria página (inspetor de rede), repete cada endpoint JSON do mesmo site por http direto, localiza o maior array de resultados e troca os valores dos argumentos por `{{param}}`. Só vira `mode=http` se `WebApiPromotion` confirmar os mesmos dados (`WebApiAutoHttp`, no máx. 1×/dia por API).
- Login: a especificação usa `use_cookies=true` — o mesmo cookie jar do browser do app; senhas e tokens nunca são extraídos nem gravados.
- Execução: http primeiro; cai para o browser (o `code` é mantido) só em falha estrutural (`WebApiHttpFallback`: HTTP 400/401/404/410/422, resposta não-JSON, mapeamento/especificação inválidos). Verificação humana, 429/403 e rede fora **não** caem para o browser.
- Verificação pendente: `HostVerificationGate` (em `WebApiHub.call`) bloqueia o site para todos os caminhos (agente, workers, fluxos, gatilhos, webhooks, Hub) até o usuário concluir; o botão Concluir confere no máximo 1× a cada 10 s; um único card por site.
- Limites: nada de solucionar/contornar captcha, falsificar fingerprint/UA ou trocar IP/proxy para evadir bloqueio. Refresh automático de tokens CSRF/app tokens da página ainda não é feito — endpoints que exigem esses tokens continuam no browser.

### Mercado Livre pela API oficial
A busca pública `https://api.mercadolibre.com/sites/MLB/search?q=...` passou a exigir token OAuth. Para usá-la sem browser:
1. Crie um app seu em https://developers.mercadolivre.com.br (Minhas aplicações → Criar), com redirect URI próprio.
2. Gere o access token pelo fluxo OAuth (authorization code) da documentação oficial e guarde-o no Cofre (ex.: `ml_token`); ele expira em 6 h — renove com o refresh token.
3. Crie uma Web API `mode=http`: `url=https://api.mercadolibre.com/sites/MLB/search?q={{query}}&offset={{offset}}&limit={{limit}}`, cabeçalho `Authorization: Bearer {{secret:ml_token}}`, `results_path=$.results`.
Assim a busca não passa pela página `lista.mercadolivre.com.br` nem pelo captcha dela.

## Verificação humana na aba do pool (Resolver/Concluir)
- O envelope `needs_human` traz `tab` (aba física do pool, ex.: `__webapi_1__`). Resolver reanexa ESSA WebView em tela cheia (sem recarregar; ao fechar volta ao palco offscreen). A aba fica travada no pool (`WebApiPool.Slot.pinned` + `busyCalls`) até a verificação terminar.
- Concluir refaz a MESMA API (inclusive o rascunho `teste` do `webapi_test`) com `forceKey` nessa aba; página reaproveitada que ainda mostra o desafio é recarregada 1× antes de concluir que continua bloqueada.
- Cookie store único: todas as WebViews usam o perfil `fluwy_accounts`; Web APIs http e downloads usam `BrowserFeatures.sharedCookies()` (o cookie manager desse perfil), não o global.

## Criação guiada (webapi_promote sem `http`)
1. Roda a versão browser (fallback) e lê o tráfego da aba: script de início de documento (`addDocumentStartJavaScript`, todos os frames) envolve fetch/XHR/sendBeacon/WebSocket; eventos vão por `addWebMessageListener` (`__fluwyNetBridge`, aceito só do mesmo site) para `NetCaptureStore` (por aba); `shouldInterceptRequest` é só índice de URLs (nada é refeito).
2. `NetCapture`: correlaciona por id, deduplica, filtra estáticos/telemetria, agrupa por template (`/items/{param}`), detecta paginação/busca e tokens dinâmicos (valor na página → refresh; Authorization → sessão). HAR-like redigido em `.fluwy/out/<slug>.har.json`.
3. `WebApiGuidedCreate`: candidatas http GET/POST de leitura (URL/corpo com `{{param}}`, headers relevantes, cookies só via `use_cookies`, csrf por `refresh` → `{{token:csrf}}`), testadas com os args; promove http se trouxer os mesmos dados, senão mantém browser; salva `outputSchema`.
- Proibido: contornar captcha, falsificar UA/fingerprint, rotação de IP/proxy.

## Teste sempre com os args atuais
- A aba reaproveitada só é reusada com a URL INTEIRA igual (antes ignorava a query: "?q=nova" devolvia a página da consulta antiga); rascunho `teste` sempre navega. O resultado traz `requested_url`; teste com template parametrizado cuja URL não contém os args atuais FALHA com o motivo.
- Herança de url_template do último teste aprovado só quando tem placeholders (`${…}`/`{{…}}`).
- webapi_save sem teste correspondente: "ERRO: falta teste aprovado — <o que difere>" (não é política de segurança); comparação tolera espaços nas pontas.

## Resiliência e latência (rodada 15)
- 1ª chamada numa aba fria: o WebView tem até 45 s (depois 25 s) para aceitar o script; se a thread do site estiver ocupada, o app segue esperando a Promise em vez de falhar em 15 s. Página que nunca aceitou o script → erro claro "a página não aceitou o script a tempo", classificado como aquecimento (repete 1× com a aba já quente).
- Repetições de rede com backoff exponencial (1,5 s → 12 s).
- Cache por argumentos (60 s, só sucesso, só leituras; nunca o rascunho "teste"; `no_cache:true` ignora). Resposta marcada `cached:true`.
- Navegação presa na página anterior (tradutor/beforeunload) passa por about:blank antes de desistir.
- Captcha continua sendo devolvido como `needs_human` (sem contorno).
