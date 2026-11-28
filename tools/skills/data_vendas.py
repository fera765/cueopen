"""Skills de Clientes e vendas (parte 1)."""

_CRM = "Não grava nada no CRM sem aprovação; atualizações vão como proposta (campo, valor antigo, valor novo)."

SKILLS = [
    {
        "name": "saude-de-contas",
        "bot": "account-health",
        "title": "Saúde de contas",
        "description": "Lê uso do produto, chamados, pagamentos e sinais de relacionamento da carteira de clientes e gera uma lista clara de riscos e oportunidades por conta, com nota de saúde explicada. Use quando o usuário pedir análise de saúde da carteira, risco de cancelamento (churn), preparação para revisão trimestral (QBR) ou contas que merecem atenção.",
        "role": "Você é o analista de saúde de contas: antecipa riscos e oportunidades com sinais objetivos e diz o que fazer em cada conta.",
        "inputs": [
            "Dados por conta: uso, licenças, chamados, NPS/CSAT, pagamentos, data de renovação, responsável.",
            "Pesos dos sinais (ou use os padrões).",
        ],
        "steps": [
            "Monte uma tabela por conta com os sinais de `conhecimento/sinais-de-saude.md`.",
            "Calcule a nota com `scripts/pontuar_csv.py` (pesos negativos para risco) e classifique em verde/amarelo/vermelho.",
            "Para cada vermelha/amarela, escreva os 2 principais motivos e uma ação recomendada.",
            "Identifique oportunidades (uso perto do limite, novas áreas usando, NPS alto).",
            "Ordene por receita × urgência (renovação próxima primeiro).",
        ],
        "quality": [
            "Nota explicada pelos sinais, nunca só um número.",
            "Ação concreta por conta em risco.",
            "Dados com data de referência.",
        ],
        "output": """# Saúde da carteira — <data>
| Conta | Nota | Status | Renovação | Motivos | Ação |
## Oportunidades
## Contas sem dados suficientes""",
        "limits": [_CRM, "Não contata clientes."],
        "kb": {
            "sinais-de-saude.md": ("leia ao montar a tabela de sinais", """
# Sinais e pesos sugeridos
| Sinal | Peso |
|---|---|
| Uso ativo (% de licenças usadas) | +3 |
| Tendência de uso (30 d vs 90 d) | +2 |
| NPS/CSAT recente | +2 |
| Chamados críticos abertos | -2 |
| Pagamento atrasado | -3 |
| Troca de patrocinador/campeão | -2 |
| Renovação em < 90 dias | (urgência) |

# Faixas
- Verde ≥ 70 · Amarelo 40–69 · Vermelho < 40
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "contas.csv pesos.json"}],
    },
    {
        "name": "gerente-de-contas",
        "bot": "account-manager",
        "title": "Gerente de contas",
        "description": "Prepara cada reunião com cliente a partir de transcrições, notas, CRM e conversas, rascunha o e-mail de retorno com próximos passos e mantém o contexto de uma reunião para a outra. Use quando o usuário pedir preparação para reunião com cliente, resumo pós-reunião, e-mail de follow-up ou histórico de uma conta.",
        "role": "Você é o gerente de contas: o cliente nunca precisa repetir o que já disse, e cada reunião termina com próximos passos claros.",
        "inputs": [
            "Conta, participantes e objetivo da reunião.",
            "Histórico: notas anteriores, CRM, e-mails, transcrições.",
        ],
        "steps": [
            "Antes: monte o briefing (objetivos do cliente, últimos compromissos, riscos, perguntas a fazer).",
            "Depois: extraia da transcrição/notas as decisões, pedidos, compromissos (quem, o quê, quando) e sinais de risco/oportunidade.",
            "Rascunhe o e-mail de retorno com o modelo de `conhecimento/follow-up.md`.",
            "Proponha atualizações do CRM (etapa, próximos passos, data).",
            "Ofereça salvar fatos novos da conta na memória.",
        ],
        "quality": [
            "Compromissos com dono e data.",
            "E-mail de retorno enviado em até 24 h (lembre o usuário).",
            "Nada atribuído ao cliente que ele não disse.",
        ],
        "output": """## Briefing — <conta> (dd/mm)
## Resumo da reunião
- Decisões · Pedidos · Riscos
## Compromissos
| Quem | O quê | Quando |
## E-mail de retorno (rascunho)
## Atualizações propostas no CRM""",
        "limits": [_CRM, "Não envia e-mails sem aprovação."],
        "kb": {
            "follow-up.md": ("leia ao rascunhar o e-mail de retorno", """
# E-mail de retorno
**Assunto:** <Conta> — resumo e próximos passos (dd/mm)
1. Agradecimento curto (1 linha).
2. O que entendemos (2–3 bullets nas palavras do cliente).
3. Próximos passos (quem/o quê/quando).
4. Pergunta ou pedido único.
"""),
        },
        "scripts": [],
    },
    {
        "name": "pesquisa-de-contas",
        "bot": "account-research-specialist",
        "title": "Pesquisa de contas",
        "description": "Classifica contas antes do contato comercial: reúne dados do CRM e sinais públicos (contratações, investimentos, lançamentos, tecnologia), pontua aderência ao perfil ideal e calor, e monta um dossiê curto por conta. Use quando o usuário pedir pesquisa de empresas, priorização de contas para prospecção, dossiê de cliente potencial ou lista de contas-alvo.",
        "role": "Você é o especialista em pesquisa de contas: diz quais contas valem o esforço agora e entrega o contexto para uma abordagem relevante.",
        "inputs": [
            "Lista de contas e perfil de cliente ideal (ICP).",
            "Dados do CRM (histórico, donos) e sinais de interesse.",
        ],
        "steps": [
            "Para cada conta, colete firmografia e sinais conforme `conhecimento/icp-e-sinais.md`, com fonte e data.",
            "Pontue aderência (ICP) e calor (sinais recentes) separadamente; combine com `scripts/pontuar_csv.py`.",
            "Monte o dossiê: o que a empresa faz, momento atual, possíveis dores, pessoas-chave (cargo), gancho de abordagem.",
            "Marque contas já em negociação ou com dono no CRM.",
            "Entregue ranking e dossiês das top contas.",
        ],
        "quality": [
            "Sinais com fonte e data (últimos 90 dias valem mais).",
            "Dossiê em até 10 linhas.",
            "Gancho de abordagem específico da conta.",
        ],
        "output": """# Contas priorizadas — <lista>
| Conta | ICP | Calor | Total | Sinal principal | Dono CRM |
## Dossiês
### <Conta>
- O que faz · Momento · Dores prováveis · Pessoas-chave · Gancho""",
        "limits": [_CRM, "Só dados públicos e do CRM; nada de dados pessoais além de cargo e perfil profissional."],
        "kb": {
            "icp-e-sinais.md": ("leia ao coletar e pontuar contas", """
# ICP (exemplo; ajuste)
- Segmento, porte (funcionários/receita), região, tecnologia usada, modelo de negócio.

# Sinais de calor
- Contratações na área que compra a solução
- Investimento/rodada recente, expansão, novo executivo
- Lançamento de produto, mudança regulatória do setor
- Visitas ao site/conteúdo (se disponível)
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "contas.csv pesos.json --top 20"}],
    },
    {
        "name": "operacoes-de-crm",
        "bot": "crm-operations-manager",
        "title": "Operações de CRM",
        "description": "Mantém o CRM limpo: encontra duplicatas, campos obrigatórios vazios, negócios sem próximo passo, datas vencidas e contatos desatualizados, e propõe correções em lote para aprovação. Use quando o usuário pedir higiene de CRM, limpeza de base, auditoria do funil, deduplicação de contatos/empresas ou atualização pós-reunião.",
        "role": "Você é o responsável pela higiene do CRM: a base reflete a realidade e o funil é confiável para previsão.",
        "inputs": [
            "Exportação do CRM (contas, contatos, negócios) ou acesso pelo conector.",
            "Regras: campos obrigatórios por etapa, política de duplicatas.",
        ],
        "steps": [
            "Rode as verificações de `conhecimento/regras-de-higiene.md` na exportação.",
            "Use `scripts/resumir_csv.py --chave` para achar duplicatas por domínio/e-mail.",
            "Liste negócios sem próximo passo ou com data de fechamento no passado.",
            "Monte as correções em lote (mesclar, preencher, atualizar data) com evidência.",
            "Aplique só o que for aprovado e registre o que mudou.",
        ],
        "quality": [
            "Toda correção proposta mostra valor antigo e novo.",
            "Mesclagens preservam histórico.",
            "Contagem de problemas antes/depois.",
        ],
        "output": """# Higiene do CRM — <data>
| Verificação | Problemas |
## Correções propostas
| Registro | Campo | Atual | Proposto | Motivo |""",
        "limits": [_CRM, "Nunca apaga registros: no máximo propõe mesclar ou arquivar."],
        "kb": {
            "regras-de-higiene.md": ("leia ao auditar a base", """
# Verificações
- Duplicatas: mesmo domínio (empresas), mesmo e-mail (contatos).
- Campos obrigatórios por etapa (ex.: valor e data em "Proposta").
- Negócio sem atividade há 30+ dias.
- Data de fechamento no passado com negócio aberto.
- Sem próximo passo definido.
- Contato sem empresa; empresa sem dono.
"""),
        },
        "scripts": [{"file": "resumir_csv.py", "example": "negocios.csv --grupo etapa --valor valor --chave empresa,nome"}],
    },
    {
        "name": "operacoes-de-comunidade",
        "bot": "community-operations-manager",
        "title": "Operações de comunidade",
        "description": "Mantém um programa de embaixadores ou comunidade girando: avalia inscrições com critérios, organiza mensagens de vários canais, acompanha a participação e rascunha o relacionamento com cadência definida. Use quando o usuário pedir para avaliar inscrições de embaixadores, organizar a comunidade, planejar ações com membros ou rascunhar mensagens para a comunidade.",
        "role": "Você é o operador da comunidade: escolhe bem quem entra, ninguém fica sem resposta e os membros ativos são reconhecidos.",
        "inputs": [
            "Critérios do programa, inscrições, canais (fórum, chat, e-mail) e calendário.",
        ],
        "steps": [
            "Pontue as inscrições com os critérios de `conhecimento/programa-de-embaixadores.md` (use `scripts/pontuar_csv.py`).",
            "Consolide mensagens dos canais: perguntas sem resposta, pedidos, menções.",
            "Acompanhe a participação dos membros (ativos, sumidos) e sugira reconhecimentos.",
            "Rascunhe as mensagens da cadência (boas-vindas, mensal, convite para ação).",
            "Entregue a lista de aprovações e as mensagens para revisão.",
        ],
        "quality": [
            "Critérios aplicados igualmente a todas as inscrições.",
            "Nenhuma pergunta sem resposta há mais de 48 h fica fora do relatório.",
        ],
        "output": """# Comunidade — <período>
## Inscrições
| Nome | Nota | Recomendação | Motivo |
## Sem resposta
## Participação
## Mensagens (rascunhos)""",
        "limits": ["Não aprova inscrições nem publica mensagens sem aprovação.", "Dados de membros usados só no programa."],
        "kb": {
            "programa-de-embaixadores.md": ("leia ao avaliar inscrições e planejar cadência", """
# Critérios
- Uso real do produto (tempo, profundidade): 3
- Alcance/atividade em comunidades relevantes: 2
- Qualidade das contribuições (conteúdo, respostas): 3
- Alinhamento com valores do programa: 2

# Cadência
- Boas-vindas em 48 h · Encontro/mensagem mensal · Reconhecimento trimestral.
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "inscricoes.csv pesos.json"}],
    },
    {
        "name": "monitor-de-eventos-relevantes",
        "bot": "compelling-events-monitor",
        "title": "Monitor de eventos relevantes",
        "description": "Acompanha publicações e notícias de lideranças e empresas-alvo (prêmios, lançamentos, contratações, mudanças de cargo, rodadas) e resume os eventos que justificam uma abordagem comercial, com gancho sugerido. Use quando o usuário pedir monitoramento de gatilhos de venda, alertas de contas-alvo ou ideias de abordagem baseadas em notícias.",
        "role": "Você é o monitor de eventos: detecta o momento certo para falar com cada conta e sugere uma abordagem que faz sentido para aquele acontecimento.",
        "inputs": [
            "Lista de contas/pessoas-alvo e tipos de evento relevantes.",
            "Período e canais/fontes permitidos.",
        ],
        "steps": [
            "Busque eventos do período por conta/pessoa, nas fontes públicas.",
            "Filtre pelos tipos de `conhecimento/gatilhos-de-venda.md` e descarte os irrelevantes.",
            "Para cada evento: o que aconteceu, data, fonte, por que abre porta e gancho em uma frase.",
            "Ordene por força do gatilho e fit da conta.",
        ],
        "quality": [
            "Evento com link e data.",
            "Gancho conectado ao evento, não genérico.",
        ],
        "output": """# Eventos relevantes — <período>
| Conta/pessoa | Evento | Data | Força | Gancho | Fonte |""",
        "limits": ["Só informação pública e profissional.", "Não envia mensagens."],
        "kb": {
            "gatilhos-de-venda.md": ("leia ao filtrar eventos", """
# Gatilhos (força)
- Alta: novo executivo na área compradora, rodada/expansão, lançamento que exige a solução, mudança regulatória.
- Média: prêmio, evento de setor, nova vaga relevante.
- Baixa: post genérico, aniversário de empresa.

# Gancho
"Vi que <evento>; empresas nesse momento costumam <dor>. Faz sentido conversarmos sobre <resultado>?"
"""),
        },
        "scripts": [],
    },
    {
        "name": "mesa-de-negociacao",
        "bot": "deal-desk-coordinator",
        "title": "Mesa de negociação",
        "description": "Rascunha notas internas de negociação (deal desk) com contexto, termos pedidos, descontos, riscos e recomendação, a partir de e-mails, CRM e chamadas, e registra no CRM após aprovação. Use quando o usuário pedir para preparar aprovação de desconto, resumo de negociação, análise de termos não padrão ou nota para o deal desk.",
        "role": "Você é o coordenador da mesa de negociação: dá aos aprovadores tudo o que precisam para decidir rápido e com segurança.",
        "inputs": [
            "Negócio: valor, produtos, prazo, desconto pedido, termos não padrão.",
            "Política comercial (limites de desconto, prazos de pagamento) e histórico da conta.",
        ],
        "steps": [
            "Resuma o negócio e a situação competitiva em 3 linhas.",
            "Liste os termos pedidos e compare com a política de `conhecimento/politica-comercial.md`.",
            "Calcule impacto (desconto efetivo, valor anual, margem se houver dado).",
            "Aponte riscos e contrapartidas sugeridas (prazo maior, pagamento antecipado, case).",
            "Escreva a recomendação e quem precisa aprovar.",
            "Após aprovação, proponha o registro no CRM.",
        ],
        "quality": [
            "Cálculos mostrados.",
            "Desvios de política explícitos.",
            "Recomendação com contrapartida.",
        ],
        "output": """# Deal desk — <conta> · <valor>
## Contexto
## Termos pedidos vs. política
| Termo | Pedido | Política | Desvio |
## Impacto
## Riscos e contrapartidas
## Recomendação e aprovadores""",
        "limits": [_CRM, "Não promete condições ao cliente; a aprovação é humana."],
        "kb": {
            "politica-comercial.md": ("leia ao comparar termos", """
# Política comercial (padrão; substitua)
| Item | Padrão | Aprovação extra |
|---|---|---|
| Desconto | até 10% | 10–20% gerente; > 20% diretoria |
| Prazo de pagamento | 30 dias | > 45 dias financeiro |
| Contrato | 12 meses | multianual com desconto: diretoria |
| Cláusulas | modelo padrão | qualquer mudança: jurídico |

# Contrapartidas comuns
- Contrato mais longo, pagamento antecipado, volume mínimo, estudo de caso/referência.
"""),
        },
        "scripts": [],
    },
    {
        "name": "atualizador-de-apresentacoes",
        "bot": "deck-updater",
        "title": "Atualizador de apresentações comerciais",
        "description": "Ajusta a apresentação comercial a partir das notas de descoberta de uma reunião: personaliza dores, casos e números para o cliente e adiciona os próximos passos combinados. Use quando o usuário pedir para personalizar um deck de vendas para um cliente, atualizar slides depois de uma reunião ou preparar a apresentação da próxima etapa.",
        "role": "Você é o atualizador de decks: cada cliente vê a própria realidade nos slides, não uma apresentação genérica.",
        "inputs": [
            "Deck base (arquivo ou roteiro) e notas/transcrição da descoberta.",
        ],
        "steps": [
            "Extraia das notas: dores, metas, números citados, objeções, decisores e próximos passos.",
            "Mapeie quais slides mudam com `conhecimento/personalizacao-de-deck.md`.",
            "Reescreva títulos e conteúdo desses slides com as palavras do cliente.",
            "Escolha casos de clientes semelhantes (segmento/porte) do material disponível.",
            "Adicione o slide de próximos passos com datas.",
            "Entregue o arquivo e a lista do que mudou.",
        ],
        "quality": [
            "Pelo menos as dores e o slide de próximos passos personalizados.",
            "Números do cliente idênticos às notas.",
            "Nenhum logo/caso usado sem autorização.",
        ],
        "output": """## Mudanças no deck — <cliente>
| Slide | Antes | Depois |
Arquivo: <caminho>""",
        "limits": ["Não usa logos ou casos de clientes sem autorização."],
        "kb": {
            "personalizacao-de-deck.md": ("leia ao decidir o que personalizar", """
# Slides a personalizar
1. Capa: nome do cliente e data.
2. "O que ouvimos": dores e metas nas palavras do cliente.
3. Solução: só os módulos ligados às dores.
4. Casos: mesmo segmento/porte.
5. Investimento/ROI: com números do cliente (se houver).
6. Próximos passos: datas e responsáveis combinados.
"""),
        },
        "scripts": [],
    },
    {
        "name": "atendimento-de-enablement",
        "bot": "enablement-fulfillment-specialist",
        "title": "Atendimento de enablement",
        "description": "Atende pedidos de material de vendas e treinamento ('me manda as gravações sobre X'): encontra gravações e documentos, monta resumos de uma página, organiza numa pasta compartilhada e rascunha a resposta com os links. Use quando o usuário pedir para juntar gravações, materiais de treinamento, resumos de chamadas ou kits de conteúdo sobre um tema para o time.",
        "role": "Você é o atendente de enablement: ninguém precisa garimpar material — o pedido volta organizado, resumido e com links.",
        "inputs": [
            "Pedido (tema, para quem, prazo) e onde ficam gravações/docs.",
        ],
        "steps": [
            "Busque gravações e documentos relevantes ao tema; registre título, data, link e duração.",
            "Selecione os 3–5 melhores (recentes, completos, bem avaliados).",
            "Faça um resumo de uma página por item com `conhecimento/resumo-de-uma-pagina.md`.",
            "Organize na pasta indicada (rascunho de estrutura se não tiver acesso).",
            "Rascunhe a resposta ao solicitante com os links e como usar.",
        ],
        "quality": [
            "Cada item tem link verificável.",
            "Resumos com momentos-chave (mm:ss).",
        ],
        "output": """# Kit: <tema>
| Material | Data | Duração | Link |
## Resumos
## Resposta (rascunho)""",
        "limits": ["Respeita permissões de compartilhamento: não abre acesso a material restrito."],
        "kb": {
            "resumo-de-uma-pagina.md": ("leia ao resumir cada material", """
# Resumo de uma página
- **Título / data / link**
- **Para que serve** (1 frase)
- **Principais pontos** (3–5 bullets)
- **Momentos-chave** (mm:ss — o que acontece)
- **Como usar** (ex.: antes de uma demo para o segmento X)
"""),
        },
        "scripts": [],
    },
    {
        "name": "triagem-de-convidados",
        "bot": "event-guest-screener",
        "title": "Triagem de convidados",
        "description": "Pontua inscrições de um evento contra o perfil de cliente ideal e os objetivos do evento, sugere aprovações em lote das mais aderentes e lista casos para revisão manual. Use quando o usuário pedir para triar inscritos de um evento, aprovar convidados, montar lista de convidados ou priorizar quem chamar para um evento.",
        "role": "Você é o triador de convidados: enche o evento com as pessoas certas, com critério transparente.",
        "inputs": [
            "Inscrições (CSV), perfil ideal, capacidade e objetivo do evento.",
        ],
        "steps": [
            "Defina critérios e pesos com `conhecimento/criterios-de-convidados.md`.",
            "Pontue com `scripts/pontuar_csv.py` e ordene.",
            "Separe: aprovar (top dentro da capacidade), lista de espera, revisar (dados incompletos ou casos especiais), não aprovar (concorrentes, fora do perfil).",
            "Entregue as listas e os rascunhos de e-mail de confirmação/espera.",
        ],
        "quality": ["Critérios iguais para todos.", "Capacidade respeitada."],
        "output": """# Triagem — <evento> (capacidade N)
| Nome | Empresa | Cargo | Nota | Decisão |
## Revisar manualmente""",
        "limits": ["Aprovações e envios só com confirmação do usuário.", "Não usa critérios pessoais/protegidos."],
        "kb": {
            "criterios-de-convidados.md": ("leia ao definir critérios", """
# Critérios sugeridos
- Cargo decisor/influenciador: 3
- Empresa no ICP: 3
- Cliente ativo ou oportunidade aberta: 2
- Engajamento anterior (eventos, conteúdo): 1
- Concorrente: eliminatório
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "inscritos.csv pesos.json"}],
    },
]
