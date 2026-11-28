#!/usr/bin/env python3
"""Métricas de legibilidade de um texto (Markdown ou texto puro).

Uso: python3 metricas_texto.py ARQUIVO [--max-palavras N] [--max-frase N]
Mostra palavras, tempo de leitura (200 palavras/min), frases longas e parágrafos muito grandes.
Código 1 se passar do limite de palavras informado.
"""
import argparse
import re
import sys


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("arquivo")
    ap.add_argument("--max-palavras", type=int, default=0)
    ap.add_argument("--max-frase", type=int, default=30, help="palavras por frase antes de avisar")
    a = ap.parse_args()
    with open(a.arquivo, encoding="utf-8") as fh:
        text = fh.read()
    plain = re.sub(r"```.*?```", " ", text, flags=re.S)
    plain = re.sub(r"[#>*_`\[\]()|-]", " ", plain)
    words = re.findall(r"\w+", plain)
    sentences = [s.strip() for s in re.split(r"(?<=[.!?])\s+", plain) if s.strip()]
    long_s = [s for s in sentences if len(s.split()) > a.max_frase]
    paras = [p for p in re.split(r"\n\s*\n", text) if p.strip()]
    big_p = [p for p in paras if len(p.split()) > 120]
    print(f"Palavras: {len(words)} | Leitura: ~{max(1, round(len(words) / 200))} min | Frases: {len(sentences)}")
    for s in long_s[:10]:
        print(f"FRASE LONGA ({len(s.split())} palavras): {s[:120]}…")
    for p in big_p[:5]:
        print(f"PARÁGRAFO GRANDE ({len(p.split())} palavras): {p.strip()[:80]}…")
    if a.max_palavras and len(words) > a.max_palavras:
        print(f"ACIMA DO LIMITE: {len(words)} > {a.max_palavras} palavras")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
