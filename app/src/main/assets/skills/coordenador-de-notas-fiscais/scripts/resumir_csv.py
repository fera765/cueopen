#!/usr/bin/env python3
"""Soma valores de um CSV agrupando por uma coluna e aponta duplicatas prováveis.

Uso: python3 resumir_csv.py DADOS.csv --grupo COLUNA --valor COLUNA [--chave COL1,COL2]
Aceita números no formato brasileiro (1.234,56) ou internacional (1234.56).
--chave: colunas que identificam um lançamento; linhas repetidas nelas são listadas como possíveis duplicatas.
"""
import argparse
import csv
import sys
from collections import defaultdict


def num(v):
    v = (v or "").strip().replace("R$", "").replace(" ", "")
    if not v:
        return 0.0
    if "," in v:
        v = v.replace(".", "").replace(",", ".")
    try:
        return float(v)
    except ValueError:
        raise SystemExit(f"Valor não numérico: {v!r}")


def brl(x):
    s = f"{x:,.2f}".replace(",", "X").replace(".", ",").replace("X", ".")
    return f"R$ {s}"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("dados")
    ap.add_argument("--grupo", required=True)
    ap.add_argument("--valor", required=True)
    ap.add_argument("--chave", default="")
    a = ap.parse_args()
    with open(a.dados, encoding="utf-8-sig", newline="") as fh:
        rows = list(csv.DictReader(fh))
    for col in [a.grupo, a.valor] + [c for c in a.chave.split(",") if c]:
        if rows and col not in rows[0]:
            raise SystemExit(f"Coluna ausente: {col}")
    totals, counts = defaultdict(float), defaultdict(int)
    for r in rows:
        totals[r[a.grupo].strip() or "(vazio)"] += num(r[a.valor])
        counts[r[a.grupo].strip() or "(vazio)"] += 1
    grand = sum(totals.values())
    print(f"| {a.grupo} | Lançamentos | Total | % |")
    print("|---|---|---|---|")
    for g, t in sorted(totals.items(), key=lambda kv: -kv[1]):
        pct = (t / grand * 100) if grand else 0
        print(f"| {g} | {counts[g]} | {brl(t)} | {pct:.1f}% |")
    print(f"| **Total** | {len(rows)} | **{brl(grand)}** | 100% |")
    if a.chave:
        keys = [c for c in a.chave.split(",") if c]
        seen = defaultdict(list)
        for i, r in enumerate(rows, start=2):
            seen[tuple(r[k].strip().lower() for k in keys)].append(i)
        dups = {k: v for k, v in seen.items() if len(v) > 1}
        for k, lines in dups.items():
            print(f"POSSÍVEL DUPLICATA {k}: linhas {', '.join(map(str, lines))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
