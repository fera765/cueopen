# Provedores LLM e autorização

Arquitetura unificada de autorização (inspirada nos drivers do OpenBot: descriptor table, `signIn kinds`, credential store que só expõe status). Código em `llm/auth/` e `llm/wire/`.

## Regra inviolável
Nunca usar client IDs de outros produtos (Codex CLI, Claude Code, Gemini CLI/Antigravity, Muse CLI), nunca falsificar clientInfo/User-Agent e nunca copiar tokens de outros apps. Quando o fornecedor não permite assinatura em apps de terceiros, o app usa API key.

## Núcleo
| Peça | Arquivo | Papel |
|---|---|---|
| `Credential` (`ApiKey` / `OAuth{clientId, access, refresh, expiresAt, scopes}`), `CredentialStatus`, `Redact` | `Credential.kt` | Modelo; `toString` e logs mascaram segredos. |
| `ProviderDescriptor` / `ProviderDescriptors` | `ProviderDescriptor.kt` | displayName, `AuthKind`, `WireProtocol`, mensagem de login, linha de termos. |
| `AuthStrategy` + `ApiKeyStrategy`, `OidcPkceStrategy`, `KeyExchangePkceStrategy` | `AuthStrategy.kt`, `OidcPkceStrategy.kt`, `KeyExchangePkceStrategy.kt` | begin / refresh / revoke (RFC 7009 best effort). |
| `CredentialStore` / `KeystoreCredentialStore` | `CredentialStore.kt`, `KeystoreCredentialStore.kt` | AES-256-GCM com chave do Android Keystore; UI só lê `status()` (missing/saved/expired/needs_login). |
| `TokenManager` | `TokenManager.kt` | Refresh proativo 5 min antes, Mutex por conta, rotação gravada (commit) antes de soltar o lock, `Authenticator` OkHttp com 1 retry em 401. |
| `LoopbackListener` | `LoopbackListener.kt` | Callback em `http://127.0.0.1:<porta efêmera>/auth/callback`, state verificado, uso único, TTL 5 min. |
| `IdTokenVerifier` | `IdTokenVerifier.kt` | RS256 via JWKS, iss, aud, exp, nonce, sub. |
| `ProviderAuth` | `ProviderAuth.kt` | Fachada Android; em `Settings` fica só o marcador `oauth:<id>` — o token é resolvido por pedido. |

Erros de refresh: `invalid_grant`/`refresh_token_*` → status *needs_login* (mantém o client_id registrado); `invalid_client` → descarta credencial e registro; rede/5xx/429 → nada é apagado. Desconectar apaga localmente e depois revoga (quando o fornecedor publica endpoint).

## Matriz
| Provedor | Método | Fio | Linha de termos |
|---|---|---|---|
| ChatGPT | Sign in with ChatGPT (OIDC + PKCE S256, registro dinâmico) | Responses API (`/v1/responses`, SSE, `store:false`) | Usa o plano do ChatGPT (app open source, self-serve) |
| Claude | API key do Console | Anthropic Messages (`x-api-key`, `anthropic-version`) | Assinatura não permitida em apps de terceiros pelo fornecedor — use API key |
| Gemini | API key do AI Studio | OpenAI-compatível (`/v1beta/openai`) | idem |
| Meta Model API | API key | OpenAI-compatível (`api.meta.ai/v1`, modelos `muse-*`) | idem |
| OpenCode Go / Zen | API key | chat/completions (`/inference/go/openai/v1`, `/zen/v1`) | Chave do console OpenCode |
| OpenRouter | OAuth PKCE oficial → chave em `/api/v1/auth/keys` | chat/completions | Login gera chave da conta |
| GitHub Models, Hugging Face | Device code com app OAuth do próprio usuário | chat/completions | — |
| Demais | API key / local | chat/completions | — |

## Sign in with ChatGPT
- authorize `https://auth.openai.com/api/accounts/authorize`, token `https://auth.openai.com/api/accounts/oauth/token`.
- 1º login: `client_id=dynamic_agent_client`, `agent_name_hint=Fluwy`, `ext_agent_host_id=urn:uuid:…` (estável por instalação). O `client_id` emitido (`oaiapp_…`) volta no callback e é gravado **antes** da troca do código; logins seguintes o reutilizam (com `id_token_hint`).
- Escopos `openid profile email offline_access resource.invoke chatgpt.tokens.use.direct`, `resource=https://api.openai.com/v1`. Sem `chatgpt.tokens.use.direct` concedido, o login é recusado.
- Redirect: a doc exige loopback `127.0.0.1` (só a porta varia) — não há App Link/scheme; o navegador abre em Custom Tab.
- Modelos: `GET /v1/models` (`models[]` com `slug`/`display_name`, só `visibility=list`).
- Uso/teto: a doc do SIWC não publica API de uso, `Retry-After`/reset nem limite de concorrência. `subscription_sharing_usage_limit_exceeded` é o **teto do plano para este app** (não um limite por minuto): a conta é pausada (10→20→40→60 min, sem inventar reset) e o card tem "Ver uso do plano".
- Pedido: `store:false`, `stream:true`, sem `max_output_tokens` (campo não suportado pelo SIWC), `prompt_cache_key` estável por conversa (hash do id; desligado sozinho se o provedor recusar). Sem `previous_response_id` (exige `store`).

## Limites (429/503) — `llm/RateLimitKind`, `LlmLimitErrors`, `CredentialGate`
- O corpo e os headers são lidos de verdade: `error.code/type`/`detail`, `Retry-After`, `retry-after-ms`, `x-ratelimit-reset-*`. Tipos: **APP_CAP** (teto do plano no app), **BURST** (por minuto: espera o Retry-After), **CONCURRENCY** (serializa: concorrência adaptativa cai pela metade), **QUOTA** (`insufficient_quota`, sem repetir), **UNAVAILABLE** (503, backoff). Headers seguros (`x-ratelimit-*`, `retry-after`, `x-request-id`, `x-codex-*`…; nunca auth/cookie/token) vão ao diagnóstico.
- Fila global por credencial (`CredentialGate`): agente, workers e multi_agents com a mesma conta dividem as vagas (ChatGPT/Codex: 2 simultâneas, 1,5 s entre inícios). Conta pausada falha na hora, sem requisição.
- Fallback: no teto da conta, todos os modelos da cadeia com a MESMA credencial entram em espera juntos (`ModelFallback.onRateLimit(sameCredential)`) e a tarefa segue no próximo modelo de outra credencial; o principal é testado de novo quando a pausa acaba.
- Modelo fora da lista da conta (`ModelAvailability`, de `/v1/models` ou `model/list`): troca pelo primeiro disponível com aviso no diagnóstico.
- O "0 ms" das falhas no diagnóstico era o log gravando 0 fixo; agora é a duração real.

## ChatGPT (Codex) — `llm/codex/`
Alternativa ao SIWC, escolhida pelo usuário em Provedores. Roda o binário **oficial** do Codex (`openai/codex` release `rust-v0.174.0`, `codex-aarch64-unknown-linux-musl`, SHA-256 fixado em `CodexInstaller`) no Linux do app, sob demanda (~115 MB). O login é o do próprio Codex (`account/login/start {type:"chatgptDeviceCode"}` → código + link exibidos no app → `account/login/completed`); tokens ficam em `CODEX_HOME=/opt/codex/home`, só com o Codex. `clientInfo` = Fluwy (nada é falsificado).
- `CodexAppServer`: processo supervisionado (`codex app-server`, stdio JSONL sem `jsonrpc`), `initialize` com `experimentalApi`, pedidos com timeout, reinício (máx. 3 em 5 min), pendentes falham quando o processo morre.
- `CodexBridge`: cada pedido novo abre thread efêmera (`thread/start` com `baseInstructions` = system do Fluwy, `dynamicTools` = ferramentas do Fluwy, `sandbox: read-only`, aprovações do Codex sempre recusadas) e `turn/start` com o histórico em texto. `item/tool/call` vira tool_call do AgentLoop; o próximo `chat()` com os resultados responde o pedido e o mesmo turno continua. Erros do turno (`codexErrorInfo`): `usageLimitExceeded` → pausa até o reset lido em `account/rateLimits/read`; `rateLimitExceeded`/`serverOverloaded` → retry; `modelNotFound`; `contextWindowExceeded` → compactação.
- `CodexProvider`: estado de login, `account/rateLimits/read` + `account/rateLimits/updated` (uso % e reset das janelas no card), `model/list`.
- Testes: `CodexProtocolTest` (parsing JSONL, login, limites), `RateLimitKindTest` (cada tipo de 429, fila global, fallback por credencial).

## Limitações
- Codex: não testado em aparelho nesta entrega (instalação no proot, login por código, dynamicTools experimental e mapeamento de itens podem precisar de ajuste); as ferramentas embutidas do Codex ficam em só-leitura dentro de `/opt/codex/work`.
- A OpenAI não documenta revogação para este fluxo: desconectar apaga localmente.
- Chaves de API dos provedores antigos continuam em `Settings` (como antes); o cofre cifrado guarda as credenciais OAuth novas.
- Análise de imagem e streaming de voz só em provedores chat/completions; nos demais o app cai no pedido normal.

## Geração de imagem nativa
`llm/NativeImage` decide o caminho pela capacidade: modelo ativo `gpt-image-*`/`dall-e-*` → `/images/generations`; modelo com `output_modalities` contendo `image` (OpenRouter `architecture`) ou id `*-image` (Gemini) → `chat/completions` com `modalities:["image","text"]`; ChatGPT/OpenAI na Responses API (gpt-4o/4.1/5/o3) → ferramenta embutida `image_generation`; senão um modelo de imagem do catálogo do mesmo provedor. A ferramenta `image_generate` (`agent/AgentNativeImage.kt`) só aparece quando há caminho; salva em `imagens/` no workspace e mostra no chat. Respostas aceitas: `b64_json`, `url` https, data URL, `inlineData` e SSE `image_generation_call`. A regra de imagens do prompt usa: nativo → API Hub/conectores → código. Capacidade por credencial (`llm/ImageCapability`): Sign in with ChatGPT não gera imagem (developers.openai.com/siwc, "Unsupported tools"), então `image_generate` não é oferecida para essa credencial; recusa `rejected_by_hardened_oauth_boundary`/`scope_not_authorized` marca a credencial como sem imagem (persistido, sem retentar). A ferramenta tenta os outros provedores salvos com imagem e, sem nenhum, devolve erro curto (sem JSON cru) apontando o gerador do API Hub (ex.: `duck_image`). Testes: `NativeImageTest`, `NativeImageOpenAiTest`, `ImageCapabilityTest`.
- Como no OpenBot (que delega ao Codex e lê o item `image_generation_call.result`): com Sign in with ChatGPT (`chatgpt.com`) sempre Responses + `tools:[{type:"image_generation",output_format:"png"}]`, `stream:true`, `store:false`, independente do nome do modelo/cache; parciais do stream são ignoradas e vale o item final. Com chave da OpenAI (`api.openai.com`) sempre `POST /v1/images/generations` com `gpt-image-*` do catálogo ou `gpt-image-1` sem cache; se a Responses falhar, plano B na Images API (`NativeImage.fallback`).
