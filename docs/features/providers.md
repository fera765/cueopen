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
- Uso/teto: não há API; `subscription_sharing_usage_limit_exceeded` vira HTTP 429 com mensagem e o card tem "Ver uso do plano".

## Limitações
- A OpenAI não documenta revogação para este fluxo: desconectar apaga localmente.
- Chaves de API dos provedores antigos continuam em `Settings` (como antes); o cofre cifrado guarda as credenciais OAuth novas.
- Análise de imagem e streaming de voz só em provedores chat/completions; nos demais o app cai no pedido normal.

## Geração de imagem nativa
`llm/NativeImage` decide o caminho pela capacidade: modelo ativo `gpt-image-*`/`dall-e-*` → `/images/generations`; modelo com `output_modalities` contendo `image` (OpenRouter `architecture`) ou id `*-image` (Gemini) → `chat/completions` com `modalities:["image","text"]`; ChatGPT/OpenAI na Responses API (gpt-4o/4.1/5/o3) → ferramenta embutida `image_generation`; senão um modelo de imagem do catálogo do mesmo provedor. A ferramenta `image_generate` (`agent/AgentNativeImage.kt`) só aparece quando há caminho; salva em `imagens/` no workspace e mostra no chat. Respostas aceitas: `b64_json`, `url` https, data URL, `inlineData` e SSE `image_generation_call`. A regra de imagens do prompt usa: nativo → API Hub/conectores → código. Capacidade por credencial (`llm/ImageCapability`): Sign in with ChatGPT não gera imagem (developers.openai.com/siwc, "Unsupported tools"), então `image_generate` não é oferecida para essa credencial; recusa `rejected_by_hardened_oauth_boundary`/`scope_not_authorized` marca a credencial como sem imagem (persistido, sem retentar). A ferramenta tenta os outros provedores salvos com imagem e, sem nenhum, devolve erro curto (sem JSON cru) apontando o gerador do API Hub (ex.: `duck_image`). Testes: `NativeImageTest`, `NativeImageOpenAiTest`, `ImageCapabilityTest`.
- Como no OpenBot (que delega ao Codex e lê o item `image_generation_call.result`): com Sign in with ChatGPT (`chatgpt.com`) sempre Responses + `tools:[{type:"image_generation",output_format:"png"}]`, `stream:true`, `store:false`, independente do nome do modelo/cache; parciais do stream são ignoradas e vale o item final. Com chave da OpenAI (`api.openai.com`) sempre `POST /v1/images/generations` com `gpt-image-*` do catálogo ou `gpt-image-1` sem cache; se a Responses falhar, plano B na Images API (`NativeImage.fallback`).
