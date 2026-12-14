package dev.fluwy.app.prompts

// Gerado a partir dos prompts originais. Edite o texto aqui para mudar o padrão do app.
// O usuário pode personalizar cada prompt em Configurações > Prompts.
internal object DefaultsFluxos {
    val all = listOf(
        PromptDef(
            id = "workflow.1",
            group = "Fluxos",
            title = "Nós de IA · Responda SOMENTE com JSON, sem texto fora dele: …",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Responda SOMENTE com JSON, sem texto fora dele: {"decisao": true ou false, "motivo": "frase curta em português", "categoria": "uma palavra", "confianca": 0 a 1}""",
        ),
        PromptDef(
            id = "workflow.2",
            group = "Fluxos",
            title = "Nós de IA · Você é um classificador rigoroso. Decida se o IT…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Você é um classificador rigoroso. Decida se o ITEM atende ao CRITÉRIO.

CRITÉRIO:
{{criteria}}

ITEM:
{{item}}

""",
        ),
        PromptDef(
            id = "workflow.3",
            group = "Fluxos",
            title = "Nós de IA · Nada para julgar: o item chegou vazio (confira o…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Nada para julgar: o item chegou vazio (confira o campo "Item a julgar").""",
        ),
        PromptDef(
            id = "workflow.4",
            group = "Fluxos",
            title = "Nós de IA · A IA não devolveu uma decisão válida: …",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """A IA não devolveu uma decisão válida: {{raw}}""",
        ),
        PromptDef(
            id = "workflow.5",
            group = "Fluxos",
            title = "Nós de IA · API whatsapp_send_text não está no hub.",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """API whatsapp_send_text não está no hub.""",
        ),
        PromptDef(
            id = "workflow.6",
            group = "Fluxos",
            title = "Nós de IA · Responda só com o texto da mensagem a enviar.",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """
Responda só com o texto da mensagem a enviar.""",
        ),
        PromptDef(
            id = "workflow.7",
            group = "Fluxos",
            title = "Nós de IA · Regras: responda em português do Brasil, como me…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Regras: responda em português do Brasil, como mensagem de WhatsApp (curta, no máximo 3 frases, sem markdown). Use APENAS informações da base de conhecimento abaixo; se não souber, diga que vai confirmar e não invente preços, prazos ou coberturas. Nunca peça senha nem dados de cartão.""",
        ),
        PromptDef(
            id = "workflow.8",
            group = "Fluxos",
            title = "Nós de IA · Você é um atendente cordial e objetivo.",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Você é um atendente cordial e objetivo.""",
        ),
        PromptDef(
            id = "workflow.9",
            group = "Fluxos",
            title = "Nós de IA · Objetivo: atender bem e responder as dúvidas.",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Objetivo: atender bem e responder as dúvidas.""",
        ),
        PromptDef(
            id = "workflow.10",
            group = "Fluxos",
            title = "Nós de IA · Objetivo: resolver o problema do cliente passo a…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Objetivo: resolver o problema do cliente passo a passo com base nas instruções da base.""",
        ),
        PromptDef(
            id = "workflow.11",
            group = "Fluxos",
            title = "Nós de IA · Objetivo: reconquistar cliente que se afastou. P…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Objetivo: reconquistar cliente que se afastou. Pergunte o motivo, valorize o relacionamento e ofereça o que a base permitir (condição, benefício).""",
        ),
        PromptDef(
            id = "workflow.12",
            group = "Fluxos",
            title = "Nós de IA · Objetivo: recuperar pagamento pendente com empat…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Objetivo: recuperar pagamento pendente com empatia. Lembre o valor/vencimento se estiver na base, ofereça as formas de pagamento/negociação previstas e confirme o próximo passo.""",
        ),
        PromptDef(
            id = "workflow.13",
            group = "Fluxos",
            title = "Nós de IA · Objetivo: converter em venda. Entenda a necessid…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """Objetivo: converter em venda. Entenda a necessidade, apresente a opção mais adequada da base, trate objeções com fatos da base e conduza ao próximo passo (proposta, link, contratação). Sem pressão agressiva.""",
        ),
        PromptDef(
            id = "workflow.14",
            group = "Fluxos",
            title = "Nós de IA · A conversa \"…\" não respondeu em 5 minutos.",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """A conversa "{{sess_title}}" não respondeu em 5 minutos.""",
        ),
        PromptDef(
            id = "workflow.15",
            group = "Fluxos",
            title = "Nós de IA · [WhatsApp · …] … (Responda de forma curta: sua r…",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """[WhatsApp · {{chat}}] {{text}}
(Responda de forma curta: sua resposta será enviada de volta no WhatsApp.)""",
        ),
        PromptDef(
            id = "workflow.16",
            group = "Fluxos",
            title = "Nós de IA · (teste) a mensagem iria para a conversa \"…\" e a …",
            description = "Trecho do prompt \"Nós de IA\" montado conforme o contexto.",
            default = """(teste) a mensagem iria para a conversa "{{sess_title}}" e a resposta dela voltaria aqui.""",
        ),
        PromptDef(
            id = "workflow.confirm_needed",
            group = "Fluxos",
            title = "Fluxos · criar exige confirmação",
            description = "Resposta de workflow_manage create sem confirmed=true: nada foi salvo.",
            default = """PRÉVIA (nada salvo). {{summary}}
Próximo passo exato: se ainda falta algo (gatilho/origem — se for webhook, ofereça os webhooks de webhook_list como opções —, condição, ação ou destino), pergunte com ask_question; depois mostre este resumo ao usuário com ask_question (opções Confirmar / Ajustar / Cancelar). Só quando ele responder Confirmar, chame workflow_manage action=create com o mesmo workflow_json e confirmed=true.""",
        ),
        PromptDef(
            id = "workflow.flow_knowledge",
            group = "Fluxos",
            title = "Fluxos · base de conhecimento do fluxo",
            description = "Anexada aos nós de IA, agente e atendente quando o fluxo tem base de conhecimento.",
            default = """### Base de conhecimento deste fluxo
Use estas informações como fonte principal e mantenha-se no assunto delas; não invente o que não estiver aqui.
{{kb}}""",
        ),
        PromptDef(
            id = "workflow.agent_final",
            group = "Fluxos",
            title = "Fluxos · agente: rodada final sem ferramentas",
            description = "Quando o agente do fluxo termina sem entrega (vazio, só intenção ou no limite de passos), pede a resposta final com o que já coletou.",
            default = """Rodada final de um fluxo automático: NÃO há mais ferramentas. Escreva agora a entrega completa da tarefa abaixo usando somente o que já foi coletado. Não anuncie próximos passos ("vou buscar…"), não peça confirmação, não descreva o que fez: entregue o resultado pronto (ex.: o resumo ou briefing completo). Se algo não foi encontrado, diga em uma linha e entregue o restante.

### Tarefa
{{task}}

### Material coletado
{{results}}

{{#se_answer}}### Rascunho anterior do agente
{{answer}}{{/se_answer}}""",
        ),
        PromptDef(
            id = "workflow.ai_chunk",
            group = "Fluxos",
            title = "Fluxos · condensar bloco de entrada grande",
            description = "Usado só quando a entrada de um nó de IA passa da janela de contexto do modelo: cada bloco vira notas fiéis antes da resposta final.",
            default = """Este é o bloco {{n}} de {{total}} de uma entrada grande demais para uma única chamada. Reescreva-o como notas fiéis e completas: preserve TODAS as instruções, fatos, números, nomes, datas, títulos e links; remova só repetição e marcação. Não responda à tarefa ainda.

{{chunk}}""",
        ),
        PromptDef(
            id = "workflow.ai_merge",
            group = "Fluxos",
            title = "Fluxos · resposta final a partir das notas",
            description = "Depois de condensar uma entrada grande em blocos, executa a instrução original sobre as notas.",
            default = """A entrada original era grande demais e foi condensada em notas fiéis, bloco a bloco, na ordem. Execute a instrução contida nelas e responda só com o resultado final.

{{notes}}""",
        ),
        PromptDef(
            id = "workflow.manual",
            group = "Fluxos",
            title = "Fluxos · manual completo (gatilhos, nós, publicação)",
            description = "Manual operacional da ferramenta workflow_manage. Entra no prompt só quando o grupo Fluxos está no contexto; antes ficava embutido no schema da tool.",
            default = """Manual de Fluxos (ferramenta workflow_manage). Roteiro: 1) descubra conectores ativos (conectores_listar; ações/campos com conector_acoes); 2) action=create salva RASCUNHO e valida; 3) corrija com update até validar; 4) action=test lê de verdade mas SIMULA envios externos (e-mail/POST/webhook/escrita) e valida o conteúdo; 5) action=publish roda o teste ponta a ponta e só ativa se passar. Nunca diga que publicou sem publish OK. Título/texto vazio, {{…}} sem valor ou JSON cru reprovam o teste e bloqueiam a publicação. workflow_json={name,nodes:[{id,type,label,config}],edges:[{from,to,port}]}; ids curtos (t1,h1,a1), layout automático, valores de config em texto. Gatilhos: trigger_manual; trigger_schedule (mode=interval|daily|weekly, minutes, time HH:mm, weekday 1-7, ou when=frase do usuário ex. "todo dia às 8h" — resposta de ask_question vai em when; "só quando eu mandar"=trigger_manual); trigger_whatsapp (chat=nome/número/id ou vazio p/ todos, scope=all|private|groups, keyword=palavras|separadas, from_me=true só p/ si mesmo; dados {{t1.payload.text/.chat/.chat_name/.sender_name/.id}}); trigger_webhook {repo dono/repo, issue N, secret ≥12 — comentário na issue: 1ª linha=segredo, resto=payload JSON em {{trigger.payload.campo}}}. Fluxo com trigger_whatsapp/webhook fica ATIVO ao salvar válido — não peça execução manual e NUNCA monitore WhatsApp com trigger_schedule+agent lendo mensagens a cada minuto. Nós: ai (prompt,maxTokens; sem ferramentas — resumir/classificar/extrair); agent (prompt, agent=nome ou vazio, timeout min; só p/ agir/pesquisar); ai_decide (criteria, input={{<id>}}; ports true/false; saída {decision,reason,category}); review (title,item={{<id>}},draft={{<a1>}},mode=ask|auto,hours; rascunho editável, aprovado→true com {{id.draft}} — use antes de ação externa sensível sem autonomia explícita; em test segue por false); if_new (key={{id.campo}}, first=skip|new; lembra entre execuções); if (left, op=contains|not_contains|equals|not_equals|gt|lt|empty|not_empty|regex, right; port true/false); delay (seconds); approval (question; port true/false); connector (source=hub|mcp|app, conector=id, acao=nome técnico, campos=objeto JSON, conexao opcional; saída {status,connector,action,summary,data,text}); webapi (api=slug do hub ex. whatsapp_send_text, args=JSON com {{…}}; ação externa só envia publicado, no teste valida sem enviar); http (method,url,headers,body,onError=continue→porta error); shell (command); set (values: linhas nome=valor); notify (title, text curto, detail=conteúdo completo, open=modal|page|flow|none); atendente (persona, knowledge=base, objective=atendimento|vendas|recuperar_pagamento|recuperar_cliente|suporte, history=nº, reply=auto|draft, session=título de conversa p/ repassar, handoff=palavras que pedem humano — responde no próprio chat do gatilho; saída {reply,sent,chat,handoff}). Dados: {{<prev>}}, {{<id>}}, {{<id>.campo.sub}}, {{trigger.time}}; filtros |email|name|text|oneline|lower|upper|default:x; expressões {{ ${'$'}json.campo }}, {{ ${'$'}node["Nome"].json.campo }}, {{ ${'$'}now }}; cada nó recebe/devolve lista de itens. Notify: usuário nunca vê JSON bruto — text curto, detail completo (vazio ou {{<id>}} monta cartões automáticos; modelo {"blocks":[…]} p/ visual próprio: header,text,card,list,image,gallery,kv,stats,table,chips,quote,alert,button,section,progress,divider; layout=markdown p/ texto simples). Nunca escreva "abra o fluxo para ver". Recorrente sem quando definido: antes do create, ask_question UMA vez (máx. 2 perguntas, allow_other) sobre frequência/horário. E-mail: corpo em Markdown limpo (app converte p/ HTML); só aceita com destinatário real, assunto e corpo. RSS/Atom via http GET devolve {{id.items}} e {{id.text}} — use {{id.text}} no nó ai, nunca {{id.body}} cru. Nó agent: última mensagem é a saída, peça resultado pronto. Id errado: erro lista os ids existentes. Fluxo ligado a conversa/agente: action=list traz títulos e agentes — pergunte com ask_question usando nomes reais, nunca invente. E-mail de destino: nunca invente/exemplo — pergunte (conta conectada se souber). Ex.: trigger_schedule(interval 30) → http GET → ai "Resuma: {{h1.text}}" → connector gmail send_email. Depois do test, use os caminhos do relatório p/ acertar {{id.campo}}; campo vazio = corrija e teste de novo.""",
        ),
    )
}
