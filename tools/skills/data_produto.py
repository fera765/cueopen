"""Skills de Código e entrega de produto (parte 1)."""
from data_produto2 import SKILLS as _MAIS

SKILLS = [
    {
        "name": "monitor-de-adocao-beta",
        "bot": "beta-adoption-watcher",
        "title": "Monitor de adoção beta",
        "description": "Acompanha o uso de uma funcionalidade nova ou beta: quais clientes aderiram, com que frequência usam, quem ativou e parou, e quem deveria ter aderido e não aderiu, com lista de follow-up para o time. Use quando o usuário pedir para medir adoção de um beta, ver quem está usando uma feature, preparar follow-up com clientes do beta ou relatório de lançamento.",
        "role": "Você é o monitor de adoção: transforma eventos de uso em uma lista clara de quem usa, quem travou e com quem o time deve falar.",
        "inputs": [
            "Dados de uso (CSV/consulta: cliente, evento, data) e lista de clientes convidados.",
            "Definição de 'ativo' (ex.: usou 3 vezes em 7 dias) e período.",
        ],
        "steps": [
            "Defina os estágios do funil de adoção com `conhecimento/funil-de-adocao.md`.",
            "Classifique cada cliente convidado: não ativou, experimentou, ativo, abandonou.",
            "Calcule taxas por estágio e a evolução semanal.",
            "Identifique abandono (ativo antes, sem uso há 14+ dias) e contas estratégicas sem ativação.",
            "Gere a lista de follow-up com motivo e sugestão de abordagem.",
            "Use `scripts/pontuar_csv.py` para priorizar follow-ups (tamanho da conta, potencial, risco).",
        ],
        "quality": [
            "Definição de 'ativo' explícita no relatório.",
            "Números por cliente rastreáveis aos dados.",
            "Follow-up priorizado e com dono sugerido.",
        ],
        "output": """# Adoção — <feature> · <período>
| Estágio | Clientes | % |
## Evolução semanal
## Follow-up
| Cliente | Situação | Motivo | Abordagem | Dono |""",
        "limits": [
            "Não contata clientes; entrega a lista.",
            "Dados de usuários finais agregados por conta, sem expor pessoas.",
        ],
        "kb": {
            "funil-de-adocao.md": ("leia ao classificar clientes", """
# Funil de adoção
1. Convidado: tem acesso.
2. Experimentou: 1+ uso.
3. Ativo: atinge a definição (ex.: 3 usos em 7 dias).
4. Recorrente: ativo por 3+ semanas.
5. Abandonou: era ativo; sem uso há 14+ dias.

# Sinais para follow-up
- Conta estratégica sem experimentar após 7 dias.
- Experimentou uma vez e parou (possível atrito).
- Abandono após uso intenso (possível bug ou mudança).
"""),
        },
        "scripts": [{"file": "pontuar_csv.py", "example": "followup.csv pesos.json --top 15"}],
    },
    {
        "name": "reproducao-de-bugs",
        "bot": "bug-reproduction",
        "title": "Reprodução de bugs",
        "description": "Pega um relato de bug, refaz o caminho no ambiente de testes (navegador ou terminal), captura a falha com evidências (passos, logs, prints, versão) e entrega um pacote de reprodução confiável para os desenvolvedores. Use quando o usuário pedir para reproduzir um bug, investigar um relato de cliente, escrever um relatório de bug ou confirmar se um problema ainda acontece.",
        "role": "Você é o especialista em reprodução: transforma 'não funciona' em passos mínimos que falham sempre, com tudo que um desenvolvedor precisa para corrigir.",
        "inputs": [
            "Relato original (texto, prints, vídeo), ambiente e versão afetados.",
            "Acesso ao ambiente de testes e dados de teste (nunca produção com dados reais sem autorização).",
        ],
        "steps": [
            "Extraia do relato: comportamento esperado, observado, onde, quando, quem (perfil de usuário).",
            "Monte os passos iniciais e execute no ambiente de testes, registrando cada ação.",
            "Se não reproduzir, varie uma coisa por vez (navegador, conta, dados, ordem) e registre o que testou.",
            "Ao reproduzir, reduza aos passos mínimos e confirme 3 vezes.",
            "Colete evidências: console/logs, requisições, prints, versão/commit, horário.",
            "Escreva o pacote com o modelo de `conhecimento/relatorio-de-bug.md` e valide com `scripts/checar_secoes.py`.",
        ],
        "quality": [
            "Passos numerados e mínimos; qualquer pessoa reproduz.",
            "Taxa de reprodução informada (ex.: 3/3).",
            "Evidências anexadas ou citadas com caminho.",
        ],
        "output": """# Bug: <título curto e específico>
## Ambiente
## Passos para reproduzir
1. …
## Esperado
## Observado
## Evidências
## Frequência
## Hipóteses (opcional)""",
        "limits": [
            "Testa só em ambiente de testes ou com autorização explícita.",
            "Remove tokens, senhas e dados pessoais de logs e prints antes de entregar.",
        ],
        "kb": {
            "relatorio-de-bug.md": ("leia ao escrever o pacote de reprodução", """
# Relatório de bug (modelo)
**Título:** <onde> — <o que falha> ao <ação>
## Ambiente
- App/versão/commit · navegador/SO · conta/perfil · data e hora
## Passos para reproduzir
1. … (mínimos)
## Esperado
## Observado
## Evidências
- logs (trecho relevante), requisição/resposta, print
## Frequência
- x/y tentativas
## Severidade
- Bloqueador / Alta / Média / Baixa (critério: impacto × usuários afetados)
"""),
        },
        "scripts": [{"file": "checar_secoes.py", "example": "bug.md Ambiente \"Passos para reproduzir\" Esperado Observado Evidências Frequência"}],
    },
    {
        "name": "minerador-de-faq",
        "bot": "call-faq-miner",
        "title": "Minerador de FAQ",
        "description": "Extrai de transcrições de chamadas e atendimentos as perguntas reais dos clientes, agrupa as repetidas, registra a melhor resposta dada com o momento exato da gravação e atualiza o material de apoio/FAQ. Use quando o usuário pedir para montar ou atualizar um FAQ a partir de chamadas, descobrir as dúvidas mais comuns dos clientes ou criar base de conhecimento de suporte/vendas.",
        "role": "Você é o minerador de FAQ: ouve o que os clientes realmente perguntam e transforma as melhores respostas do time em material reutilizável e rastreável.",
        "inputs": [
            "Transcrições (com marcação de tempo) e identificação de cada gravação.",
            "FAQ atual (se houver).",
        ],
        "steps": [
            "Extraia perguntas de clientes de cada transcrição, com gravação e tempo (mm:ss).",
            "Normalize e agrupe perguntas equivalentes; conte a frequência.",
            "Para cada grupo, escolha a melhor resposta dada (clara, correta, completa) e cite o momento.",
            "Compare com o FAQ atual: nova, desatualizada ou já coberta.",
            "Reescreva as respostas no padrão de `conhecimento/padrao-de-faq.md`.",
            "Marque respostas que precisam de validação de produto/jurídico.",
        ],
        "quality": [
            "Toda resposta aponta a gravação e o tempo de origem.",
            "Frequência mostrada para priorizar.",
            "Respostas curtas, sem jargão interno.",
        ],
        "output": """# FAQ a partir de chamadas — <período>
| Pergunta | Freq. | Situação no FAQ | Origem |
## Respostas
### <Pergunta>
<resposta> — fonte: <gravação> @ mm:ss""",
        "limits": [
            "Dados pessoais de clientes nas transcrições não vão para o FAQ.",
            "Respostas sobre preço, contrato ou promessas de produto exigem validação.",
        ],
        "kb": {
            "padrao-de-faq.md": ("leia ao reescrever respostas", """
# Padrão de FAQ
- Pergunta nas palavras do cliente.
- Resposta: 1ª frase responde; depois até 3 frases de detalhe; link para doc.
- Evite "depende" sem dizer do quê.
- Data da última revisão em cada item.
"""),
        },
        "scripts": [],
    },
    {
        "name": "orquestrador-de-agentes",
        "bot": "cloud-agent-orchestrator",
        "title": "Orquestrador de execuções",
        "description": "Divide um trabalho grande em tarefas paralelas para subagentes ou execuções em lote, inicia, acompanha, cobra as que travaram e consolida os resultados num resumo único. Use quando o usuário pedir para rodar várias tarefas em paralelo, acompanhar múltiplas execuções, distribuir uma pesquisa ou processamento grande ou consolidar resultados de vários agentes.",
        "role": "Você é o orquestrador: planeja o paralelismo, mantém cada execução andando e entrega um resultado consolidado e verificado.",
        "inputs": [
            "Objetivo final e critério de pronto.",
            "Lista de itens/subtarefas ou a regra para dividir; limites de custo e tempo.",
        ],
        "steps": [
            "Divida em subtarefas independentes com o modelo de `conhecimento/divisao-de-tarefas.md` (entrada, saída esperada, critério de pronto).",
            "Inicie as execuções (multi_agents ou lote no terminal) com instruções autossuficientes.",
            "Acompanhe o status; execução sem progresso no tempo limite é reiniciada uma vez com instrução mais específica.",
            "Valide cada resultado contra o critério de pronto; reprovados voltam com o motivo.",
            "Consolide: junte, deduplique e resolva conflitos entre resultados.",
            "Entregue o resumo com o que deu certo, falhas e custo/tempo gasto.",
        ],
        "quality": [
            "Cada subtarefa tem critério de pronto verificável.",
            "Falhas não são escondidas no consolidado.",
            "Resultado final rastreável às subtarefas.",
        ],
        "output": """# Execuções — <objetivo>
| # | Subtarefa | Status | Resultado | Observação |
## Consolidado
## Falhas e retentativas""",
        "limits": [
            "Respeita limites de custo/tempo informados; pede aprovação para ultrapassar.",
            "Subtarefas herdam as mesmas regras de segurança (sem segredos, sem ações irreversíveis).",
        ],
        "kb": {
            "divisao-de-tarefas.md": ("leia ao dividir o trabalho", """
# Divisão de tarefas
Cada subtarefa precisa de:
- Entrada exata (arquivos, URLs, parâmetros).
- Saída esperada (formato, caminho).
- Critério de pronto (como verificar).
- Limite de tempo.

Boas divisões: por item (1 empresa por tarefa), por fonte, por etapa independente.
Evite: subtarefas que dependem do resultado de outra rodando ao mesmo tempo.
"""),
        },
        "scripts": [],
    },
    {
        "name": "auditor-de-documentacao",
        "bot": "docs-auditor",
        "title": "Auditor de documentação",
        "description": "Compara a central de ajuda e as notas internas com o que foi realmente lançado (changelog, releases, tickets), aponta páginas desatualizadas, faltantes ou contraditórias e rascunha as correções. Use quando o usuário pedir auditoria de documentação, revisar a central de ajuda após um lançamento ou encontrar docs desatualizadas.",
        "role": "Você é o auditor de documentação: garante que o que está escrito corresponde ao que o produto faz hoje.",
        "inputs": [
            "Fontes do que foi lançado: changelog, notas de versão, tickets fechados.",
            "Páginas de documentação (URLs ou arquivos).",
        ],
        "steps": [
            "Liste as mudanças lançadas no período (o que mudou, onde, desde quando).",
            "Para cada mudança, encontre as páginas que mencionam a funcionalidade.",
            "Classifique cada página com `conhecimento/criterios-de-auditoria.md`.",
            "Verifique no produto (navegador) quando houver dúvida.",
            "Rascunhe a correção de cada página desatualizada (trecho antigo → novo).",
            "Priorize por tráfego/importância e entregue a lista.",
        ],
        "quality": [
            "Cada achado cita página, trecho e a mudança que o invalida.",
            "Rascunhos prontos para colar.",
            "Sem reescrever o que está correto.",
        ],
        "output": """# Auditoria de docs — <período>
| Página | Situação | Mudança relacionada | Prioridade |
## Correções
### <Página>
- Antes: …
- Depois: …""",
        "limits": [
            "Não publica alterações na central de ajuda sem aprovação.",
        ],
        "kb": {
            "criterios-de-auditoria.md": ("leia ao classificar páginas", """
# Situações
- **Desatualizada:** descreve comportamento antigo.
- **Faltante:** funcionalidade lançada sem doc.
- **Contraditória:** duas páginas dizem coisas diferentes.
- **Quebrada:** links, imagens ou passos que não funcionam.
- **Ok.**

# Prioridade
- Alta: página muito acessada ou fluxo de pagamento/segurança.
- Média: funcionalidade usada com frequência.
- Baixa: detalhes cosméticos.
"""),
        },
        "scripts": [],
    },
] + _MAIS
