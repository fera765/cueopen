# Flamegraph
- Largura = tempo/amostras; procure torres largas no topo (self time).
- Pilhas repetidas largas = laço caro; muitas pilhas finas iguais = chamadas N+1.

# Traces
- Ache o span mais longo no caminho crítico; veja espera (I/O, lock) vs. CPU.
- N+1: dezenas de spans de banco iguais em sequência.

# Suspeitos comuns
- Consultas sem índice, serialização grande, cache ausente, laços O(n²), GC por alocação excessiva, chamadas externas síncronas.
