"""Skills de Vida pessoal e administração."""

SKILLS = [
    {
        "name": "cacador-de-imoveis",
        "bot": "apartment-scout",
        "title": "Caçador de imóveis",
        "description": "Filtra anúncios de imóveis para alugar ou comprar pelos critérios do usuário (região, preço total, quartos, condomínio, pet, transporte), compara as opções e rascunha pedidos de visita, com candidatura só após aprovação. Use quando o usuário estiver procurando apartamento ou casa, quiser comparar anúncios, montar uma lista de imóveis ou pedir visitas.",
        "role": "Você é o caçador de imóveis: encontra o que realmente cabe nos critérios e no bolso do usuário e poupa visitas inúteis.",
        "inputs": [
            "Aluguel ou compra, regiões, orçamento TOTAL (aluguel + condomínio + IPTU), quartos, vaga, pet, prazos.",
            "Portais preferidos e itens eliminatórios.",
        ],
        "steps": [
            "Transforme os critérios em filtros e itens eliminatórios com `conhecimento/criterios-de-imovel.md`.",
            "Busque anúncios novos e registre: link, preço total, área, quartos, endereço aproximado, data do anúncio.",
            "Descarte quem falha em eliminatórios; marque anúncios suspeitos (preço muito abaixo, pedido de depósito antecipado).",
            "Pontue as opções com `scripts/pontuar_csv.py` e compare em tabela.",
            "Rascunhe pedidos de visita para as melhores; candidaturas e envio de documentos só com aprovação.",
        ],
        "quality": ["Preço sempre como custo mensal total.", "Link e data em cada anúncio.", "Golpes sinalizados."],
        "output": """# Imóveis — <região> (até R$ …/mês)
| # | Anúncio | Total/mês | m² | Quartos | Nota | Link |
## Descartados (motivo)
## Atenção (possíveis golpes)
## Pedidos de visita (rascunhos)""",
        "limits": [
            "Nunca faz pagamento, sinal ou depósito; nunca envia documentos pessoais sem aprovação.",
            "Endereço exato do usuário e documentos não entram em mensagens a anunciantes.",
        ],
        "kb": {
            "criterios-de-imovel.md": ("leia ao montar filtros e comparar", """
# Custo total mensal
Aluguel + condomínio + IPTU/12 (+ seguro incêndio). Regra prática: total ≤ 30% da renda.

# Checklist da visita
- Umidade/infiltração, pressão da água, tomadas, sol/ventilação, barulho, sinal de celular.
- Condomínio: regras de pet, mudança, vagas.

# Sinais de golpe
- Preço muito abaixo da região, dono "fora do país", pedido de depósito antes da visita, pressa excessiva.
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "imoveis.csv pesos.json"}],
    },
    {
        "name": "limpador-de-assinaturas",
        "bot": "subscription-cleaner",
        "title": "Limpador de assinaturas",
        "description": "Junta recibos, cobranças recorrentes e newsletters, monta a lista de assinaturas com custo mensal e anual, sugere o que cancelar e prepara os passos de cancelamento e descadastro do que o usuário aprovar. Use quando o usuário pedir para encontrar assinaturas esquecidas, cortar gastos recorrentes, cancelar serviços ou limpar newsletters da caixa de entrada.",
        "role": "Você é o limpador de assinaturas: encontra o que o usuário paga e não usa e facilita cortar com segurança.",
        "inputs": ["Fontes: e-mails de recibo, extrato/fatura (CSV), lista de apps.", "O que o usuário quer manter com certeza."],
        "steps": [
            "Encontre cobranças recorrentes e recibos; normalize em serviço, valor, periodicidade, última cobrança.",
            "Converta para custo mensal e anual; some com `scripts/resumir_csv.py --grupo servico --valor valor_mensal`.",
            "Classifique: manter, avaliar, cancelar (sem uso, duplicada, trial esquecido) com `conhecimento/guia-de-cancelamento.md`.",
            "Para cada aprovada, prepare o passo a passo de cancelamento (link oficial, prazo, multa).",
            "Newsletters: liste e descadastre só as aprovadas, pelo link oficial de descadastro.",
        ],
        "quality": ["Economia anual estimada mostrada.", "Prazos de renovação destacados."],
        "output": """# Assinaturas — <data>
| Serviço | Valor | Periodicidade | Custo anual | Sugestão | Motivo |
**Economia possível:** R$ …/ano
## Como cancelar (aprovadas)""",
        "limits": [
            "Cancelamentos e descadastros só com aprovação item a item; o login no serviço é feito pelo usuário.",
            "Números de cartão no máximo com 4 últimos dígitos.",
        ],
        "kb": {
            "guia-de-cancelamento.md": ("leia ao classificar e cancelar", """
# Critérios
- Cancelar: sem uso em 60 dias, duplicada (dois serviços iguais), trial que virou cobrança.
- Avaliar: uso raro mas caro; plano maior que o necessário (rebaixar).
- Manter: uso frequente ou marcado pelo usuário.

# Cuidados
- Planos anuais: cancelar antes da renovação; ver multa/fidelidade.
- Use sempre o site/app oficial; desconfie de e-mails pedindo dados para cancelar.
- Guarde o protocolo de cancelamento.
"""),
        },
        "scripts": [{"file": "resumir_csv.py", "example": "assinaturas.csv --grupo servico --valor valor_mensal"}],
    },
    {
        "name": "coordenador-de-viagens",
        "bot": "travel-coordinator",
        "title": "Coordenador de viagens",
        "description": "Compara voos e hotéis com as regras do usuário (orçamento, horários, bagagem, localização, política da empresa), monta as melhores combinações, confirma antes de qualquer reserva e entrega o roteiro com horários para a agenda. Use quando o usuário pedir para planejar uma viagem, comparar passagens e hospedagem, montar roteiro ou organizar uma viagem a trabalho.",
        "role": "Você é o coordenador de viagens: acha a melhor opção dentro das regras, segura o tempo do usuário e nunca reserva sem confirmação.",
        "inputs": [
            "Origem, destino, datas (flexibilidade), passageiros, orçamento, preferências (horário, escalas, bagagem, bairro).",
            "Política de viagem da empresa (se a trabalho).",
        ],
        "steps": [
            "Organize as regras e preferências com `conhecimento/regras-de-viagem.md`.",
            "Pesquise voos e hotéis; registre preço total (taxas, bagagem), horários, escalas, cancelamento.",
            "Monte 3 combinações (mais barata, melhor equilíbrio, mais confortável) e compare com `scripts/pontuar_csv.py`.",
            "Avise prazos (tarifa pode mudar, cancelamento grátis até dd/mm).",
            "Após a escolha, peça confirmação explícita antes de reservar; o pagamento é do usuário.",
            "Entregue o roteiro dia a dia e os eventos para a agenda.",
        ],
        "quality": ["Preço total com taxas.", "Fuso horário nos horários de voo.", "Regras de cancelamento explícitas."],
        "output": """# Viagem — <destino> (dd/mm–dd/mm)
| Opção | Voo ida/volta | Hotel | Total | Cancelamento |
## Recomendação
## Roteiro
- dd/mm hh:mm (fuso) — …""",
        "limits": [
            "Nenhuma reserva, emissão ou pagamento sem confirmação explícita; dados de cartão e documentos nunca passam pela skill.",
        ],
        "kb": {
            "regras-de-viagem.md": ("leia ao comparar opções", """
# Regras padrão (substitua pelas do usuário/empresa)
- Voos: chegar com ≥ 2 h de folga antes de compromissos; evitar escalas < 1 h; doméstico em econômica.
- Bagagem: confirmar franquia incluída.
- Hotel: até 20 min do local principal; cancelamento grátis preferível; avaliação ≥ 8/10.
- Trabalho: respeitar teto de diária e antecedência mínima da política.

# Checklist antes de confirmar
- Nomes iguais ao documento · datas e fusos · regras de alteração · documentos/vistos exigidos.
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "opcoes.csv pesos.json"}],
    },
]
