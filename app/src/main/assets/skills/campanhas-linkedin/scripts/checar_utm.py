#!/usr/bin/env python3
"""Confere UTMs de uma lista de URLs (uma por linha ou CSV com coluna 'url').

Uso: python3 checar_utm.py LINKS.txt [--exigir utm_source,utm_medium,utm_campaign]
Aponta parâmetros faltando, maiúsculas, espaços e valores inconsistentes para a mesma campanha.
"""
import argparse
import sys
from collections import defaultdict
from urllib.parse import parse_qs, urlparse


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("arquivo")
    ap.add_argument("--exigir", default="utm_source,utm_medium,utm_campaign")
    a = ap.parse_args()
    need = [x for x in a.exigir.split(",") if x]
    with open(a.arquivo, encoding="utf-8") as fh:
        urls = [l.strip().split(",")[0] for l in fh if l.strip().startswith("http")]
    problems = 0
    mediums = defaultdict(set)
    for u in urls:
        q = {k: v[0] for k, v in parse_qs(urlparse(u).query).items()}
        for k in need:
            if k not in q:
                print(f"FALTA {k}: {u}")
                problems += 1
        for k, v in q.items():
            if k.startswith("utm_") and (v != v.lower() or " " in v):
                print(f"FORMATO {k}={v!r} (use minúsculas e sem espaços): {u}")
                problems += 1
        if "utm_campaign" in q:
            mediums[q["utm_campaign"]].add(q.get("utm_medium", "?"))
    for camp, ms in mediums.items():
        if len(ms) > 1:
            print(f"INCONSISTENTE: campanha {camp} usa utm_medium {sorted(ms)}")
            problems += 1
    print(f"{len(urls)} link(s) verificados, {problems} problema(s).")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
