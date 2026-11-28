#!/usr/bin/env python3
"""Classifica itens com prazo em atrasados, para hoje, próximos 7 dias e depois.

Uso: python3 prazos.py ITENS.csv [--hoje AAAA-MM-DD] [--coluna-data prazo] [--coluna-item item]
Datas aceitas: AAAA-MM-DD ou DD/MM/AAAA. Linhas sem data vão para "sem prazo".
Saída em Markdown, pronta para colar num resumo.
"""
import argparse
import csv
import sys
from datetime import date, datetime


def parse(d):
    d = (d or "").strip()
    for fmt in ("%Y-%m-%d", "%d/%m/%Y", "%d/%m/%y"):
        try:
            return datetime.strptime(d, fmt).date()
        except ValueError:
            pass
    return None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("itens")
    ap.add_argument("--hoje")
    ap.add_argument("--coluna-data", default="prazo")
    ap.add_argument("--coluna-item", default="item")
    a = ap.parse_args()
    today = parse(a.hoje) if a.hoje else date.today()
    groups = {"Atrasados": [], "Hoje": [], "Próximos 7 dias": [], "Depois": [], "Sem prazo": []}
    with open(a.itens, encoding="utf-8-sig", newline="") as fh:
        for r in csv.DictReader(fh):
            d = parse(r.get(a.coluna_data))
            extra = " · ".join(f"{k}: {v}" for k, v in r.items() if k not in (a.coluna_data, a.coluna_item) and v)
            line = f"- {r.get(a.coluna_item, '?')}" + (f" ({d.strftime('%d/%m')})" if d else "") + (f" — {extra}" if extra else "")
            if d is None:
                groups["Sem prazo"].append(line)
            elif d < today:
                groups["Atrasados"].append(line + f" · {(today - d).days} dia(s) de atraso")
            elif d == today:
                groups["Hoje"].append(line)
            elif (d - today).days <= 7:
                groups["Próximos 7 dias"].append(line)
            else:
                groups["Depois"].append(line)
    for title, lines in groups.items():
        if lines:
            print(f"### {title} ({len(lines)})")
            print("\n".join(lines))
            print()
    return 0


if __name__ == "__main__":
    sys.exit(main())
