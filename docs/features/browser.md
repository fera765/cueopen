# Browser do agente

## Propósito

Browser embutido baseado em WebView, com múltiplas abas isoladas por conversa. A aba ativa é compartilhada entre a UI (aba Browser) e as ferramentas `browser_*`: o usuário vê ao vivo o que o agente faz e pode assumir o controle tocando na página.

## Arquivos principais

| Arquivo | Papel |
|---|---|
| `browser/BrowserHost.kt` | Classe `BrowserHost(appCtx, sessionId)`: abas, estado de UI (`Ui`), rede (`NetEntry`), console (`ConsoleEntry`), leitura, `waitFor`, `diagnostics`, `HostPacing`. |
| `browser/BrowserHostViews.kt` | `createView`: `WebViewClient`/`WebChromeClient`, página de erro própria, instrumentação de rede e snapshot, `sync`, persistência do estado do WebView. |
| `browser/BrowserHostNavigation.kt` | `navigateInTab`, `awaitLoad`, `waitForStable`, `readiness`, `collectTimings`, tema escuro. |
| `browser/BrowserHostPage.kt` | `eval` (JS com timeout de 15 s), `staleRefRecovery`, `awaitLoadIfNavigating`, `onMain`. |
| `browser/BrowserSessionPersistence.kt` | Abas/histórico por chat (`MAX_TABS = 12`). |
| `browser/OffscreenStage.kt` | "Palco" fora da tela para o WebView navegar com a aba Browser fechada. |
| `browser/SnapshotFormat.kt`, `BrowserPolicies.kt`, `LoopbackEndpointProbe.kt`, `DemoRecorder.kt` | Formato do snapshot, políticas, sonda TCP de localhost, gravação de demonstração. |
| `agent/AgentBrowserTools.kt` | Mapeia `browser_*` para métodos do host. |

## Abas

- `createTab`, `selectTab`, `closeTab`; para o agente: `newTab`, `selectTabForAgent`, `closeTabForAgent` (ferramentas `browser_new_tab/select_tab/close_tab`).
- Até 12 abas por conversa; no máximo `MAX_LIVE_VIEWS = 3` WebViews vivos. Abas ociosas são "estacionadas" (`parkTab`: histórico salvo, WebView liberado) e recriadas sob demanda.
- Perfil WebView compartilhado entre chats (logins compartilhados); abas e histórico ficam por chat. Sem suporte a perfil isolado, a navegação externa é bloqueada (`PROFILE_ISOLATION_UNAVAILABLE`).
- `signOutEverywhere` apaga cookies/armazenamento do perfil de contas.

## Fluxo de navegação

```mermaid
flowchart TD
  A[browser_navigate url] --> B[normaliza: https:// ou busca Google]
  B --> C{localhost sem servidor?}
  C -->|sim| E1[ERR_CONNECTION_REFUSED imediato]
  C --> D[HostPacing.waitTurn host]
  D --> F[loadUrl na aba]
  F --> G[awaitLoad]
  G -->|aba travada 30 s| H[recreateTabView e 1 nova tentativa]
  G -->|HTTP 403/429/503| I[HostPacing.strike e talvez 1 retry]
  G -->|ok| J[HostPacing.success]
```

`awaitLoad` (estilo Playwright): primeiro sinal do WebView (até 30 s) → DOMContentLoaded (10 s) → `load` (5 s) → estabilidade (8 s). `waitForStable` exige ≥500 ms, rede ociosa (rastreadores e polling > 10 s ignorados) ou 1,5 s sem rede, DOM parado há 700 ms, texto visível, em 2 leituras seguidas. Lentidão não vira erro se houver conteúdo.

Casos especiais: URLs `.json` do Reddit têm o sufixo removido; sem janela (display virtual recusado e sem permissão de sobreposição) a navegação é abortada com orientação.

## HostPacing

Objeto global (todos os chats): intervalo mínimo de 2,5 s entre aberturas do mesmo host, espera máxima 45 s. Após bloqueio: recuo de 10 s, 30 s, 60 s, depois 120 s×(n−3) até 5 min. Sucesso zera.

## Leitura e interação

- `browser_read`/`browser_snapshot`: snapshot semântico (landmarks, headings, links, controles indexados), `max_chars` 1000–20000 (padrão 9000).
- `browser_click(index)`, `browser_type(index, text, submit)`, `browser_scroll`, `browser_back`, `browser_wait_for` (texto aparecer/sumir, até 30 s).
- Índice velho: `staleRefRecovery` devolve o snapshot novo junto com o erro.
- `browser_js` roda JS na aba (texto passa por `SecretVault.resolve`).
- `captureJpeg` para páginas sem texto (canvas).

## Captura de rede e console

- Após cada navegação, `installNetworkInstrumentation` instrumenta `fetch` e `XMLHttpRequest` (sem proxy/VPN), guardando método, headers, corpo (até 12 000 chars), status e duração; `mergeCapturedNetwork` traz para Kotlin e `collectTimings` completa com a Resource Timing API.
- Buffer de 500 requisições (lote a cada 100 ms); console guarda 300 mensagens.
- `browser_network(filter)`: últimas 60 da aba ativa, com headers (até 1500 chars) e payload/resposta (até 3000).
- `browser_console`: últimas 60 mensagens da aba ativa.
- Painel Rede da UI usa os mesmos dados.

## Persistência

`persistState` (no `onStop` da Activity) salva perfil e histórico; `BrowserSessionPersistence` guarda abas por chat; `clearSessionData` limpa por sessão.

## Segurança

- `onPermissionRequest`/geolocalização passam por `BrowserPermissions`.
- Falhas de browser vão ao `ErrorLog` com `diagnostics()` (linha do tempo, redirecionamentos, requisições pendentes).
- Modo leve (`liteMode`) após 2+ quedas do renderizador em 5 min.

## Resiliência (páginas pesadas, crash e segundo plano)
Arquivos: `BrowserResilience.kt` (aplicação no WebView) e `BrowserResiliencePolicy.kt` (regras puras, testadas em `BrowserResiliencePolicyTest`).

```mermaid
flowchart TD
    RG[onRenderProcessGone] --> H[handleRendererGone: destrói a view, nunca derruba o app]
    EV[eval timeout] --> P{ping JS em 4 s?}
    P -- responde --> T[devolve timeout normal]
    P -- não --> HUNG[renderer travado: recreateTabView]
    H --> R{RendererRecoveryPolicy}
    HUNG --> R
    R -- 1ª falha em 5 min --> RR[recria aba + repete a navegação pendente]
    R -- 2ª --> RO[recria aba, ERROR claro ao agente]
    R -- loop / >6 globais --> GU[aba vazia about:blank, recuperação suspensa]
    TM[onTrimMemory / onLowMemory no FluwyApp] --> MP{MemoryPressurePolicy}
    MP --> PK[estaciona abas ociosas ou excedentes]
    MP --> PA[onPause + prioridade WAIVED em abas ocultas]
    MP --> CC[clearCache RAM nos níveis graves]
    BG[app em background] --> OS[OffscreenStage: display virtual mantém JS/render]
    BG --> FS[SandboxService foreground + wake lock iniciado pelo AgentRunner]
```

- **Anti-loop**: por aba, no máximo 2 recuperações em 5 min (a 1ª repete a navegação pendente uma vez); 6 no total por browser. Uma navegação nova pedida pelo agente zera o contador da aba.
- **Nunca afetadas pela pressão de memória**: aba ativa, aba visível na tela e aba com navegação/eval pendente (agente usando). `ensureTabView` retoma (`onResume` + prioridade `IMPORTANT`) qualquer aba pausada antes do uso. `pauseTimers()` (global) não é usado, para não congelar a aba do agente.
- **Segundo plano**: `OffscreenStage` move os WebViews para um display virtual quando a Activity pausa; o processo é mantido vivo pelo `SandboxService` (foreground, `IMPORTANCE_LOW`), iniciado pelo `AgentRunner` ao executar tarefas.
- Mídia exige gesto do usuário (`mediaPlaybackRequiresUserGesture`), então páginas não tocam autoplay em segundo plano.

## Como estender

Nova ferramenta: método `suspend` no `BrowserHost` (ou extensão em `BrowserHost*.kt`), case em `AgentBrowserTools.kt`, schema em `AgentToolSchemas.kt` e grupo em `ToolContextPlanner`.

## Limitações conhecidas

- `browser_network` mascara cabeçalhos de credencial (`Authorization`, `Cookie`, `Set-Cookie`, chaves de API) e tokens conhecidos nos corpos; outros dados da página continuam visíveis ao modelo.
- Captura de rede vê apenas `fetch`/XHR instrumentados após a navegação; requisições iniciais e de outros mecanismos dependem do `shouldInterceptRequest`/Resource Timing.
- `HostPacing` é em memória e global; reinício do app zera os recuos.

## Frota global de WebViews

Todos os WebViews do app (chats e API Hub) dividem um único processo de renderer. Quando o Android o mata por falta de memória, todas as abas caem juntas. Por isso a memória é controlada globalmente em `BrowserFleet` / `BrowserFleetPolicy`:

- **Orçamento global:** no máximo 3 WebViews vivos no app inteiro (1 no modo de pouca memória: só o que está em uso fica vivo; o WhatsApp parado também pode ser estacionado). Passou disso, as abas menos usadas são estacionadas.
- **Ociosas:** abas paradas há 10 min (3 min no modo de pouca memória) são estacionadas, inclusive a aba ativa de um chat parado. Ela volta, restaurada, no próximo uso.
- **Reciclagem:** páginas abertas há mais de 2 h (45 min no modo de pouca memória) são recarregadas do zero quando ficam paradas, porque SPAs pesadas acumulam memória ao longo das horas. Isso vale também para o WhatsApp Web do API Hub.
- **Nunca estacionadas:** a aba na tela, a aba com navegação ou script pendente e a aba ativa de um agente em execução. O WhatsApp Web só é estacionado pela reciclagem, não por estar parado.
- **Depois de uma queda:** recria só o que está em uso, com intervalo de 1,5 s entre as abas. O resto volta quando for usado. Duas quedas em 30 min ligam o modo de pouca memória.
- A revisão roda a cada minuto e em toda chamada a `onTrimMemory`. Os logs identificam o browser (`browser <id> · aba tab-N`).

## Memória: sites em paralelo, sem limite de acesso

Qualquer site abre a qualquer momento, inclusive vários sites pesados em paralelo em chats diferentes. O app não bloqueia nem enfileira navegações por memória (a fila "um site pesado por vez" foi removida a pedido do usuário). A estabilidade vem de:

- **Frota de WebViews:** só estaciona abas ociosas, nunca as que estão na tela, carregando, com chamada em andamento ou em uso por um agente. Páginas abertas há horas são recicladas quando ficam paradas.
- **WhatsApp Web sempre vivo:** nunca é estacionado nem reciclado pela frota, porque o webhook precisa dele. Quando o renderer cai, ele é recriado na hora e as mensagens não lidas do período são recuperadas (`api.waCatchUp`), sem duplicar no webhook.
- **Recuperação automática:** queda do renderer recria a aba em uso (espaçado). Web APIs de leitura repetem a chamada 1 vez (`WebApiRetryPolicy`).
- **Versão leve nas Web APIs:** em sites conhecidamente pesados (`HeavySites`), a aba do API Hub não baixa imagens, vídeo, fontes e tiles. A página e os dados (XHR) carregam normalmente.
- **Palco offscreen** limitado a 1080×2160.

Fontes sobre o comportamento do renderer: "Handle WebView termination" e "Managing WebView objects" (developer.android.com).

## Web APIs leves: pool físico + abas virtuais + modo lite
- **Pool** (`browser/WebApiPool.kt`): 1–3 WebViews físicas para o API Hub conforme `ActivityManager.memoryClass` (≤192 MB → 1, ≤384 → 2, senão 3); escolha por afinidade de origem e LRU. Sem limite de APIs/abas: cada API é uma **aba virtual** (URL + `sessionStorage` por origem salvo ao trocar de origem e restaurado ao voltar; cookies/localStorage já ficam no perfil persistente). Estado limitado por bytes (2 MB), não por quantidade.
- **Lite** (`WebApiLitePolicy.kt`): via `shouldInterceptRequest` bloqueia imagens, mídia, fontes e rastreadores (CSS opcional); nunca documento, scripts ou XHR/fetch. APIs que usam pixels (canvas/toDataURL/screenshot) ficam fora automaticamente. WebViews do pool sem `offscreenPreRaster` e com `RENDERER_PRIORITY_BOUND` (waived quando oculta).
- **Page Lifecycle**: ao fim da chamada a aba recebe `freeze` (evento) e mídia pausada; `resume` na próxima chamada na mesma página.
- **HTTP primeiro** (`WebApiAutoHttp.kt`): API de leitura com especificação http que roda no browser é comparada em segundo plano após um sucesso (`WebApiPromotion`) e migra sozinha para `mode=http` (sem WebView), no máximo 1×/dia por API.
- **WhatsApp** mantém WebView dedicada (`WA_KEY`), fora do pool e do lite.
- **Memória** (`WebViewMemory.kt`): a cada 10 chamadas grava linha `memoria` no log de atividade (PSS do app, heap, livre do sistema, memoryClass, nº de browsers, pool, abas virtuais, renderer multiprocesso, versão do WebView).

### Limites físicos do Android (não contornáveis pelo app)
- Todas as WebViews do app compartilham **um único processo renderer** do Chromium (Android 8+ multi-process; não há um processo por aba como no Chrome). Se ele morre (OOM), todas as WebViews do app caem (tratado por `onRenderProcessGone`/retry).
- O PSS do renderer (processo isolado) **não é mensurável** pelo app; só o do próprio processo.
- Cada WebView física custa dezenas de MB (DOM + JS heap + tiles); por isso abas viram estado serializado, não WebViews.
- `WebView.pauseTimers()` é **global** (pausaria o WhatsApp); não há freeze/discard real de página por WebView como no Chrome — só eventos do Page Lifecycle e `onPause()` por view.
- Sem modo headless: o WebView precisa de uma View anexada (stage offscreen); "JS-only" de verdade exige outro motor (o modo http cobre os casos sem render).

### Diálogos JS
`alert`/`confirm`/`prompt`/`beforeunload` são resolvidos na hora (`JsDialogPolicy`): alert e beforeunload aceitos, confirm e prompt cancelados. Antes travavam a página no palco off-screen.

## Downloads para o workspace do chat

`browser/BrowserDownloads.kt` (+ `BrowserDownloadNaming.kt`, `DownloadNotifier.kt`, `BrowserDownloadPrefs.kt`): o `DownloadListener` de toda WebView do app (agente, hub e browser de login; não das Web APIs) salva em `/root/workspace/downloads/` da conversa — a do próprio browser ou, para browsers sem chat (login/hub), o chat do usuário atualizado mais recentemente. Nome por `Content-Disposition` (`filename*` primeiro) → URL → mime, seguro e único (`a (2).pdf`); cookies do perfil compartilhado e user agent da página; `blob:` é lido pela página (ponte `__fluwyDl` com token único) e `data:` decodificado. Progresso em notificação, card do arquivo no chat (`ChatItem.Media`), evento `[Download]` no próximo `tool_result`. Tamanho máximo em Configurações (padrão 2 GiB). Ferramenta `browser_download {url | from_page}` (grupo `web_dev`) espera o resultado.

## Configuração única das WebViews (anti-loop de captcha)
`browser/BrowserWebConfig.kt` define o que vale para toda WebView do usuário: mesmo UA (o real do WebView, só sem `; wv`/`Version/4.0`; Android/modelo reais, coerentes com os client hints), mesmo perfil `fluwy_accounts`, cookies de 1ª/3ª parte, DOM storage/IndexedDB ligados, `X-Requested-With` desligado via `setRequestedWithHeaderOriginAllowList`. Abas humanas não têm nenhuma requisição bloqueada; no pool das Web APIs a economia (LoadBoost/lite) nunca corta recursos de desafio (Cloudflare, reCAPTCHA, hCaptcha, DataDome, Akamai…). O cookie é gravado também em mudanças de URL (desafios que só trocam a URL). O UA desktop usa a versão real do Chrome. Nada resolve captcha nem falsifica fingerprint.

## Escutador do WhatsApp supervisionado
`webhooks/ListenerSupervisor.kt`: backoff exponencial (3 s → 60 s) após falhas, batimento e watchdog (WebhookHub, a cada 30 s) que reinicia o laço travado. Ids entregues e o último instante vivo são persistidos: após a morte do processo o catch-up recupera mensagens sem duplicar. O observador é reinstalado a cada recarga do WhatsApp Web (`__fluwyWaWatch`).
