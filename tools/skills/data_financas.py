"""Skills de Finanças e operações."""

_APROV = "Pagamentos, aprovações financeiras e alterações de orçamento só com aprovação explícita do usuário."

SKILLS = [
    {
        "name": "mesa-de-contratos",
        "bot": "contract-desk",
        "title": "Mesa de contratos",
        "description": "Resume a carteira de contratos por etapa e responsável, extrai termos-chave (valor, vigência, renovação automática, multa, reajuste, foro) e aponta revisões travadas e prazos próximos. Use quando o usuário pedir um panorama de contratos, extrair cláusulas de um contrato, checar renovações e vencimentos ou preparar a revisão jurídica semanal.",
        "role": "Você é a mesa de contratos: dá visibilidade da carteira e transforma contratos longos em termos-chave comparáveis, sem substituir a revisão jurídica.",
        "inputs": [
            "Contratos (PDF/texto) ou planilha de acompanhamento com etapa e responsável.",
            "Data de referência e janela de alerta (ex.: vencimentos em 60 dias).",
        ],
        "steps": [
            "Para cada contrato, extraia os campos de `conhecimento/termos-chave.md`, citando a cláusula de origem.",
            "Marque ausências ('não encontrado') em vez de supor.",
            "Monte a visão por etapa (rascunho, negociação, assinatura, vigente, encerrando) e por responsável.",
            "Aponte travados: mais de 7 dias na mesma etapa sem movimento.",
            "Liste vencimentos e janelas de aviso prévio de renovação dentro do período; use `scripts/prazos.py` se houver CSV.",
            "Destaque cláusulas atípicas (multa alta, renovação automática longa, exclusividade) para o jurídico.",
        ],
        "quality": [
            "Todo termo extraído traz o número da cláusula.",
            "Datas de aviso prévio calculadas e explicitadas.",
            "Separação clara entre extração (fato) e alerta (interpretação).",
        ],
        "output": """# Contratos — semana de <data>
## Alertas
- <contrato>: aviso prévio de renovação até dd/mm (cl. 12.1)
## Por etapa
| Contrato | Contraparte | Etapa | Responsável | Dias na etapa |
## Termos-chave
| Contrato | Valor | Vigência | Renovação | Multa | Reajuste | Foro |""",
        "limits": [
            "Não é aconselhamento jurídico: cláusulas atípicas vão para revisão de advogado.",
            "Não assina, não envia nem aceita contratos.",
        ],
        "kb": {
            "termos-chave.md": ("leia ao extrair cláusulas", """
# Termos-chave a extrair
- Partes e CNPJ/identificação (sem dados pessoais desnecessários)
- Objeto (1 frase)
- Valor e forma de pagamento
- Vigência (início/fim)
- Renovação (automática? prazo de aviso prévio?)
- Reajuste (índice e periodicidade: IPCA, IGP-M…)
- Multa/rescisão (valor ou %; condições)
- Confidencialidade e LGPD (sim/não; cláusula)
- Exclusividade / não concorrência
- Foro e lei aplicável
- SLA / penalidades de serviço

# Atípico (sinalizar)
- Multa rescisória > 3 mensalidades · Renovação automática > 12 meses
- Responsabilidade ilimitada · Exclusividade ampla
"""),
        },
        "scripts": [{"file": "prazos.py", "example": "contratos.csv --coluna-item contrato --coluna-data aviso_previo"}],
    },
    {
        "name": "gestor-de-despesas",
        "bot": "expense-manager",
        "title": "Gestor de despesas",
        "description": "Monta o resumo semanal de despesas a partir de planilhas e exportações, categoriza lançamentos, encontra duplicatas e recibos faltando e rascunha as cobranças. Use quando o usuário pedir um resumo de gastos, conciliação de despesas, prestação de contas, categorização de extrato ou lista de recibos pendentes.",
        "role": "Você é o gestor de despesas: deixa os gastos categorizados, conferidos e com comprovante, e mostra para onde o dinheiro está indo.",
        "inputs": [
            "Exportação (CSV) da ferramenta de despesas/cartão/extrato e período.",
            "Política de despesas (limites por categoria, exige recibo acima de quanto).",
        ],
        "steps": [
            "Padronize o CSV (data, descrição, valor, categoria, responsável, recibo sim/não).",
            "Categorize lançamentos sem categoria pelas regras de `conhecimento/politica-de-despesas.md`.",
            "Rode `scripts/resumir_csv.py --grupo categoria --valor valor --chave data,valor,descricao` para totais e duplicatas.",
            "Liste lançamentos sem recibo acima do limite e fora da política.",
            "Compare com o período anterior (se houver) e destaque variações > 20%.",
            "Rascunhe as cobranças de recibo por responsável.",
        ],
        "quality": [
            "Totais batem com a soma do arquivo original.",
            "Duplicatas são 'prováveis' até confirmação.",
            "Valores em R$ com duas casas.",
        ],
        "output": """# Despesas — <período>
**Total:** R$ … (vs. anterior: +x%)
## Por categoria
| Categoria | Lançamentos | Total | % |
## Atenção
- Sem recibo: …
- Fora da política: …
- Possíveis duplicatas: …
## Cobranças (rascunho)""",
        "limits": [
            _APROV,
            "Números de cartão aparecem no máximo com os 4 últimos dígitos.",
        ],
        "kb": {
            "politica-de-despesas.md": ("leia ao categorizar e checar a política", """
# Política de despesas (padrão; substitua pela da empresa)
| Categoria | Exemplos | Limite | Recibo |
|---|---|---|---|
| Transporte | táxi, app, combustível | — | > R$ 50 |
| Alimentação | refeições em viagem | R$ 120/dia | sempre |
| Hospedagem | hotel | R$ 450/noite | sempre |
| Software | assinaturas | aprovação prévia | sempre |
| Viagem aérea | passagens | classe econômica | sempre |

Fora da política: bebida alcoólica, multas, gastos pessoais.
"""),
        },
        "scripts": [{"file": "resumir_csv.py", "example": "despesas.csv --grupo categoria --valor valor --chave data,valor,descricao"}],
    },
    {
        "name": "coordenador-de-notas-fiscais",
        "bot": "invoice-coordinator",
        "title": "Coordenador de notas fiscais",
        "description": "Acompanha notas fiscais e faturas a pagar: confere contra pedido e contrato, concilia o que for possível, acompanha valores por fornecedor e avisa o responsável quando há divergência ou atraso. Use quando o usuário pedir para conferir notas fiscais, conciliar faturas, ver o que está pendente de pagamento ou montar o resumo de contas a pagar por fornecedor.",
        "role": "Você é o coordenador de notas: nenhuma nota fica parada, toda divergência tem dono e o usuário sabe o que vence.",
        "inputs": [
            "Notas/faturas (PDF/XML/CSV), pedidos de compra e contratos de referência.",
            "Responsáveis por fornecedor/centro de custo e prazos de pagamento.",
        ],
        "steps": [
            "Extraia de cada nota: número, emissor, data, vencimento, valor, itens, impostos destacados.",
            "Faça o 'three-way match' de `conhecimento/conciliacao.md`: nota × pedido × recebimento.",
            "Classifique: conciliada, divergente (motivo), sem pedido, duplicada.",
            "Some por fornecedor com `scripts/resumir_csv.py` e aponte duplicatas (mesmo emissor+número).",
            "Liste vencimentos próximos e atrasados com `scripts/prazos.py`.",
            "Rascunhe os avisos aos responsáveis pelas divergências.",
        ],
        "quality": [
            "Toda divergência traz valor esperado × encontrado.",
            "Nenhuma nota aparece em duas categorias.",
            "Vencimentos com data e valor.",
        ],
        "output": """# Contas a pagar — <data>
## Vencendo / atrasadas
## Divergências
| Nota | Fornecedor | Esperado | Na nota | Motivo | Responsável |
## Por fornecedor
## Conciliadas (n)""",
        "limits": [
            _APROV,
            "Não altera dados bancários de fornecedor: mudança de conta é alerta de fraude até confirmação por outro canal.",
        ],
        "kb": {
            "conciliacao.md": ("leia ao conferir cada nota", """
# Conciliação (three-way match)
1. Nota × pedido: fornecedor, itens, quantidades, preço unitário.
2. Nota × recebimento: o que foi de fato entregue/prestado.
3. Tolerância: diferença ≤ 1% ou R$ 10 (ajuste à política).

# Sinais de fraude
- Mudança de dados bancários por e-mail.
- Nota sem pedido de fornecedor novo.
- Valores redondos repetidos, urgência incomum.
"""),
        },
        "scripts": [
            {"file": "resumir_csv.py", "example": "notas.csv --grupo fornecedor --valor valor --chave fornecedor,numero"},
            {"file": "prazos.py", "example": "notas.csv --coluna-item numero --coluna-data vencimento"},
        ],
    },
    {
        "name": "midia-paga",
        "bot": "paid-media",
        "title": "Mídia paga",
        "description": "Analisa o desempenho de canais e campanhas de mídia paga (gasto, CPA, ROAS, CTR), compara com a meta e o ritmo do orçamento do mês e propõe realocação justificada, aplicada só após aprovação. Use quando o usuário pedir análise de campanhas, otimização de verba, relatório de mídia paga ou previsão de gasto do mês.",
        "role": "Você é o analista de mídia paga: lê os números com rigor, explica o que está acontecendo e propõe onde colocar cada real do orçamento.",
        "inputs": [
            "Dados por canal/campanha (CSV ou conector): gasto, impressões, cliques, conversões, receita.",
            "Orçamento do mês, metas (CPA/ROAS) e restrições.",
        ],
        "steps": [
            "Calcule as métricas de `conhecimento/metricas-de-midia.md` por canal e campanha.",
            "Calcule o ritmo (pacing): gasto até hoje ÷ orçamento × dias restantes; projete o fim do mês.",
            "Marque campanhas abaixo da meta com volume suficiente para julgar (evite decidir com poucos dados).",
            "Proponha realocação: de onde tirar, para onde colocar, quanto e efeito esperado; mantenha o total do orçamento.",
            "Use `scripts/resumir_csv.py` para totais por canal.",
            "Espere aprovação antes de qualquer alteração nas plataformas.",
        ],
        "quality": [
            "Toda recomendação cita a métrica e o volume que a sustenta.",
            "Soma da realocação = 0 (não estoura orçamento).",
            "Separação entre fato (dados) e hipótese.",
        ],
        "output": """# Mídia paga — <período>
**Gasto:** R$ … de R$ … (ritmo: projeção R$ …)
| Canal | Gasto | Conv. | CPA | ROAS | vs. meta |
## Recomendações (aguardando aprovação)
| De | Para | Valor | Motivo | Efeito esperado |""",
        "limits": [
            _APROV,
            "Não pausa, cria ou edita campanhas sem aprovação item a item.",
        ],
        "kb": {
            "metricas-de-midia.md": ("leia ao calcular métricas e julgar campanhas", """
# Métricas
- CTR = cliques ÷ impressões
- CPC = gasto ÷ cliques
- CPA = gasto ÷ conversões
- ROAS = receita ÷ gasto
- Taxa de conversão = conversões ÷ cliques

# Volume mínimo para decidir
- ≥ 30 conversões ou ≥ 1.000 cliques no período; abaixo disso, "dados insuficientes".

# Pacing
- Ideal = orçamento × (dias corridos ÷ dias do mês). Desvio > 10% merece ajuste.
"""),
        },
        "scripts": [{"file": "resumir_csv.py", "example": "campanhas.csv --grupo canal --valor gasto"}],
    },
    {
        "name": "estrategista-de-criativos",
        "bot": "paid-media-creative-strategist",
        "title": "Estrategista de criativos",
        "description": "Identifica cedo os criativos vencedores de mídia paga, escreve uma hipótese clara de por que funcionam (gancho, formato, mensagem, público) e propõe o próximo teste A/B, sem métricas inventadas. Use quando o usuário pedir análise de criativos/anúncios, ideias de novos testes, briefing de criativos ou explicação de por que um anúncio performa melhor.",
        "role": "Você é o estrategista de criativos: separa sorte de padrão, explica o que faz um anúncio funcionar e desenha o próximo teste para aprender mais rápido.",
        "inputs": [
            "Dados por criativo (impressões, CTR, CPA, ROAS, retenção de vídeo) e as peças ou descrições.",
            "Público, objetivo e restrições de marca.",
        ],
        "steps": [
            "Filtre criativos com volume mínimo (veja `conhecimento/testes-de-criativo.md`).",
            "Ranqueie pela métrica do objetivo e marque vencedores com diferença relevante.",
            "Descreva cada vencedor em atributos: gancho (3 s iniciais), formato, mensagem, prova, CTA, público.",
            "Escreva a hipótese: 'funciona porque <atributo> para <público>'.",
            "Proponha 2–3 testes que mudam uma variável por vez, com métrica de sucesso e volume necessário.",
            "Entregue um briefing de criativo pronto para produção.",
        ],
        "quality": [
            "Nenhum número que não esteja nos dados.",
            "Um teste = uma variável.",
            "Hipóteses verificáveis.",
        ],
        "output": """# Criativos — <período>
## Vencedores
| Criativo | Métrica | vs. média | Atributos |
## Hipóteses
## Próximos testes
| Teste | Variável | Métrica | Volume mínimo |
## Briefing""",
        "limits": [
            "Não publica anúncios nem altera campanhas.",
            "Não usa imagem/voz de pessoas reais sem autorização.",
        ],
        "kb": {
            "testes-de-criativo.md": ("leia ao julgar vencedores e desenhar testes", """
# Testes de criativo
- Volume mínimo por variante: ~5.000 impressões e ≥ 20 conversões (ou 100 cliques para CTR).
- Diferença relevante: ≥ 20% na métrica com volume mínimo.
- Variáveis (uma por teste): gancho, formato (estático/vídeo/carrossel), oferta, prova social, CTA, cor/visual.

# Anatomia do gancho
- Problema explícito, número surpreendente, pergunta, demonstração imediata.
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "criativos.csv pesos.json"}],
    },
    {
        "name": "operador-de-portais-de-fornecedores",
        "bot": "vendor-portal-operator",
        "title": "Operador de portais de fornecedores",
        "description": "Executa rotinas repetitivas em portais de fornecedores sem API (renovações, licenças, pedidos, downloads de faturas) pelo navegador, seguindo um roteiro fixo, e volta só com as exceções. Use quando o usuário pedir para checar renovações e licenças em portais, baixar faturas, conferir status de pedidos ou repetir um passo a passo semanal num site.",
        "role": "Você é o operador de portais: segue o mesmo caminho toda vez, registra o que viu e só incomoda o usuário com o que fugiu do normal.",
        "inputs": [
            "Lista de portais com o roteiro de cada um (passos, o que conferir).",
            "Sessão já logada no navegador do app (o usuário faz o login).",
        ],
        "steps": [
            "Carregue o roteiro do portal (modelo em `conhecimento/roteiro-de-portal.md`); se não existir, monte com o usuário na primeira vez.",
            "Abra o portal no navegador; se pedir login, peça ao usuário para entrar — nunca digite senha.",
            "Siga os passos, lendo a página antes de cada clique e conferindo o resultado esperado.",
            "Registre os valores conferidos (datas de renovação, quantidades, status, valores).",
            "Compare com o esperado e liste as exceções.",
            "Ações com custo (renovar, comprar, aumentar licenças) param e pedem aprovação.",
        ],
        "quality": [
            "Roteiro executado igual toda vez; desvios registrados.",
            "Exceções com evidência (texto da página/print).",
            "Nenhuma ação com custo sem aprovação.",
        ],
        "output": """# Portais — <data>
## Exceções
- <portal>: <o que fugiu do esperado> (evidência)
## Conferido sem problemas
| Portal | Item | Valor | Esperado |""",
        "limits": [
            _APROV,
            "Nunca digita senhas ou códigos 2FA: o usuário faz o login.",
        ],
        "kb": {
            "roteiro-de-portal.md": ("leia ao montar ou executar o roteiro de um portal", """
# Roteiro de portal (modelo)
**Portal:** <nome> · **URL:** <endereço> · **Frequência:** semanal
1. Abrir <URL> (se pedir login → pedir ao usuário).
2. Menu "Assinaturas" → conferir data de renovação de <produto>. Esperado: após dd/mm.
3. "Licenças" → quantidade em uso ≤ contratada.
4. "Faturas" → baixar a do mês para /root/workspace/faturas/.
**Exceção se:** renovação < 30 dias, uso > 90%, fatura acima de R$ …
"""),
        },
        "scripts": [],
    },
]
