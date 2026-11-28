#!/usr/bin/env python3
"""Pontua linhas de um CSV com critérios ponderados e ordena do maior para o menor.

Uso: python3 pontuar_csv.py DADOS.csv CRITERIOS.json [--top N]
CRITERIOS.json: {"coluna": peso, ...}. Valores numéricos são normalizados de 0 a 1 pela coluna;
"sim"/"não", "true"/"false" e "x" viram 1/0. Peso negativo penaliza (ex.: risco).
Saída: tabela Markdown com a pontuação (0–100) e a contribuição de cada critério, para explicar a nota.
"""
import argparse
import csv
import json
import sys

TRUE = {"sim", "s", "true", "x", "yes", "y", "1"}
FALSE = {"não", "nao", "n", "false", "no", "0", ""}


def to_num(v):
    v = (v or "").strip().lower().replace("%", "").replace("r$", "").strip()
    if v in TRUE:
        return 1.0
    if v in FALSE:
        return 0.0
    try:
        return float(v.replace(".", "").replace(",", ".")) if "," in v else float(v)
    except ValueError:
        return None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("dados")
    ap.add_argument("criterios")
    ap.add_argument("--top", type=int, default=0)
    a = ap.parse_args()
    with open(a.criterios, encoding="utf-8") as fh:
        weights = json.load(fh)
    with open(a.dados, encoding="utf-8-sig", newline="") as fh:
        rows = list(csv.DictReader(fh))
    if not rows:
        print("CSV vazio.")
        return 1
    missing = [c for c in weights if c not in rows[0]]
    if missing:
        print("Colunas ausentes no CSV: " + ", ".join(missing))
        return 1
    ranges = {}
    for c in weights:
        vals = [x for x in (to_num(r[c]) for r in rows) if x is not None]
        ranges[c] = (min(vals), max(vals)) if vals else (0.0, 0.0)
    total_w = sum(abs(w) for w in weights.values()) or 1.0
    scored = []
    for r in rows:
        parts = {}
        for c, w in weights.items():
            x = to_num(r[c])
            lo, hi = ranges[c]
            norm = 0.0 if x is None or hi == lo else (x - lo) / (hi - lo)
            if x is not None and hi == lo:
                norm = 1.0 if x > 0 else 0.0
            parts[c] = w * norm
        score = max(0.0, sum(parts.values())) / total_w * 100
        scored.append((score, r, parts))
    scored.sort(key=lambda t: -t[0])
    if a.top:
        scored = scored[: a.top]
    first = list(rows[0].keys())[0]
    print(f"| {first} | Pontuação | " + " | ".join(weights) + " |")
    print("|" + "---|" * (len(weights) + 2))
    for score, r, parts in scored:
        print(f"| {r[first]} | {score:.0f} | " + " | ".join(f"{parts[c]:+.2f}" for c in weights) + " |")
    return 0


if __name__ == "__main__":
    sys.exit(main())
