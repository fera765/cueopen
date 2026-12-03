# Notificações: para onde o toque leva

Toda notificação passa por `notify/NotificationCenter.post`; o destino do toque é decidido por `notify/NotificationRouter` (lógica pura, `NotificationRouterTest`).

## Deep links
| Destino | URI | Tela |
|---|---|---|
| Chat/sessão (opcionalmente focando um item) | `fluwy://chat/<id>?focus=<itemId>` | `chat/{id}` rolado até o item, com borda de destaque por 4 s |
| Execução de fluxo | `fluwy://flow/<id>/run/<runId>` | `workflow/{id}?run=` com o resultado da execução aberto |
| Tarefa agendada | `fluwy://task/<id>` | `scheduled/{id}` |
| Outra tela | `fluwy://screen/<rota>` | a rota (ex.: `scheduled`, `error_logs`) |

## Mapeamento (`forPost`)
- Aprovação (`AgentRunner`): chat de origem com `focus` = id do `ChatItem.Approval`. Ação rápida "Revisar e aprovar" só abre o chat focado: aprovar/recusar acontece no cartão (nada irreversível sai da barra de notificação).
- Resposta, pergunta, gatilho/webhook, erro com sessão: o chat.
- Tarefa agendada: o chat da execução; sem sessão, a tarefa.
- Fluxo que falhou: o fluxo com a execução (`flowId`/`runId`).
- Login necessário (`AgentAuxTools.notifyLoginNeeded`): o chat.
- Gatilho sem sessão: lista de agendados; falha sem sessão: registro de erros.
- Notificações com quadro (`detail`/`view`) continuam abrindo o quadro; o botão dele leva à rota (ex.: execução do fluxo).

## Entrega
`PendingIntent` com `requestCode` estável por destino (SHA-256 da URI), `FLAG_IMMUTABLE|FLAG_UPDATE_CURRENT`, `autoCancel`. `MainActivity` trata `onCreate` e `onNewIntent` (app fechado, em segundo plano ou aberto; na tela de bloqueio o Android pede o desbloqueio antes). Destino inexistente: abre a lista correspondente com um aviso curto.

## Chat visível
Com o app em primeiro plano e a conversa aberta na tela (`notify/VisibleChat`, ligado no ON_RESUME/ON_PAUSE do `ChatScreen`), avisos daquele chat não vão para a bandeja e entram no histórico já lidos; ao abrir o chat as notificações pendentes dele são canceladas. Outros chats/tipos, app em segundo plano ou tela bloqueada notificam normalmente. Teste: `VisibleChatTest`.
