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

## Memória: sites pesados, admissão e WhatsApp (arquitetura)

Caso real (moto g(60), 4 GB, Android 12, WebView 157): por ~1 h o renderer foi morto por falta de memória a cada 2–4 min (`didCrash=false`), derrubando juntas a aba do agente (Google Maps), `__webapi__` (Google Maps) e `__webapi_wa__` (WhatsApp Web). O orçamento não ajudava porque as 3 abas estavam protegidas.

```mermaid
flowchart TD
    NAV[navigateInTab] --> HV{MemoryAdmissionPolicy.isHeavy?}
    HV -- não --> REL[libera a vez de site pesado deste browser] --> LOAD[carrega]
    HV -- sim --> LEASE{HeavyLease: vez livre?}
    LEASE -- dono ocupado --> WAIT[espera até 90 s] --> LEASE
    LEASE -- dono parado ≥ 2 min --> EVICT[estaciona a aba do dono anterior] --> MEM
    LEASE -- livre --> MEM{MemoryInfo + onTrimMemory + quedas}
    MEM -- folga --> LOAD
    MEM -- sem folga --> DENY["ERROR: memória insuficiente — tente de novo em X s"]
    RG[queda do renderer] --> DT[DeathTracker / MemoryAdmission]
    DT --> WP{WhatsAppPausePolicy: 3 quedas em 15 min?}
    WP -- sim --> PARK[estaciona o WhatsApp 2→4→8→10 min]
    PARK --> RES{prazo passou e memória ok?}
    RES -- sim --> HYD[reidrata + catch-up das não lidas + dedupe]
```

- **Um site pesado por vez** (`MemoryAdmissionPolicy.HeavyLease`, `MemoryAdmission.admit`): Google Maps/Earth, YouTube, Figma, Canva, TikTok, Planilhas/Apresentações etc. O agente e as Web APIs entram na fila; o dono parado há 2 min sem chamada em andamento perde a vez e tem a aba estacionada.
- **Medição antes de abrir**: `ActivityManager.MemoryInfo` (`availMem`, `lowMemory`), último `onTrimMemory` (RUNNING_CRITICAL/COMPLETE nos últimos 30 s) e quedas do renderer nos últimos 10 min. Exige 400 MB ou 12% da RAM livres.
- **Página leve nas Web APIs**: em site pesado, `__webapi__` responde vazio a imagens, vídeo, fontes e tiles (`LightPagePolicy`); documento, scripts, CSS e XHR passam.
- **Palco off-screen menor**: display virtual limitado a 1080×2160 (antes até 1440×3200), metade da memória dos buffers.
- **Modo pouca memória**: orçamento 1.
- **browser_js**: exceções trazem linha/coluna do código do agente e o trecho com `^` (`JsErrorFormat`).

### Decisão: WhatsApp num processo Android separado (`android:process=":browserhub"`)

Avaliado e **não implementado agora**, por segurança:
1. Desde o Android 9 um diretório de dados de WebView não pode ser usado por dois processos; o processo novo precisa de `WebView.setDataDirectorySuffix()` e **não compartilha cookies nem outros dados web** com o principal ([Android 9 behavior changes](https://developer.android.com/about/versions/p/android-9.0-changes-28)). O login do WhatsApp Web fica em IndexedDB/Local Storage, não só em cookies; copiar `getCookie/setCookie` não migra a sessão, e copiar o diretório do Chromium com o WebView aberto arrisca corromper o perfil. O usuário teria de reler o QR code, e outras APIs logadas (Google) perderiam a sessão no processo novo.
2. `WebApiHub`, `WhatsAppHub`, fluxos, `WaLocalServer`, proxy, `OffscreenStage` e o banco vivem no processo principal; mover tudo exigiria IPC (Binder/Messenger ou HTTP local) para cada chamada, `api.emit`, arquivos (`WebApiFs`) e o disparo de fluxos — uma refatoração grande sem como testar no aparelho daqui.
3. Num aparelho de 4 GB um segundo processo de app + segundo renderer **somam** memória (o LMK mata pelo total); o isolamento evita a queda conjunta, mas não a falta de memória que a causa.

Alternativa implementada: impedir a causa (um site pesado por vez, admissão por memória, páginas leves) e tornar o WhatsApp **recuperável** (pausa com recuo, reidratação, catch-up e dedupe). O processo separado continua sendo o próximo passo se as quedas persistirem: exige tela de migração (novo QR) e IPC pelo `WaLocalServer`.

### Fontes
- [Handle WebView termination](https://developer.android.com/develop/ui/views/layout/webapps/handle-termination) — `didCrash()==false` = o sistema matou o renderer para recuperar memória; WebViews que usam o mesmo renderer precisam todos tratar `onRenderProcessGone`.
- [Managing WebView objects](https://developer.android.com/guide/webapps/managing-webview) — Renderer Importance API (`setRendererPriorityPolicy`, `RENDERER_PRIORITY_WAIVED` deixa o renderer ser morto primeiro) e a advertência de que recarregar a mesma página pode repetir a queda.
- [Behavior changes: apps targeting API 28+](https://developer.android.com/about/versions/p/android-9.0-changes-28) — diretório de dados por processo, `setDataDirectorySuffix`, sem compartilhamento de cookies.
- [ActivityManager.MemoryInfo](https://developer.android.com/reference/android/app/ActivityManager.MemoryInfo), [ComponentCallbacks2](https://d.android.com/reference/android/content/ComponentCallbacks2) e [Memory allocation among processes](https://developer.android.com/topic/performance/memory-management) — `availMem`, `lowMemory`, níveis de `onTrimMemory` e o LMK.
- [aw_renderer_priority (Chromium)](https://chromium.googlesource.com/chromium/src.git/+/218bc89845da50dab33be8a0bdff1eec00d82cf0/android_webview/browser/aw_renderer_priority.h) e [android_webview/renderer README](https://chromium.googlesource.com/chromium/src/+/3e90c35ae400d604792ada28362fbdbbe0933cc5/android_webview/renderer/README.md) — prioridade do renderer do WebView.
- [Google Maps JS: suporte a WebGL](https://developers.google.com/maps/documentation/javascript/webgl/support) e [Maps em modo Lite](https://support.google.com/maps/answer/3031966?hl=en) — o Maps é WebGL/GPU intensivo. Não desligamos WebGL por script: o WebView não tem configuração oficial para isso e o scraper poderia quebrar.
