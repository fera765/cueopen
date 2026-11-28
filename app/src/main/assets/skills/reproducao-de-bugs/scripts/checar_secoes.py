#!/usr/bin/env python3
"""Confere se um arquivo Markdown tem as seções obrigatórias (títulos ## ou ###).

Uso: python3 checar_secoes.py ARQUIVO.md "Seção 1" "Seção 2" ...
Sai com código 1 e lista o que falta; código 0 se estiver tudo lá.
Também avisa sobre marcadores esquecidos como [PREENCHER], TODO ou XXX.
"""
import re
import sys


def main(argv):
    if len(argv) < 3:
        print(__doc__.strip())
        return 2
    path, wanted = argv[1], argv[2:]
    with open(path, encoding="utf-8") as fh:
        text = fh.read()
    heads = [h.strip().lower() for h in re.findall(r"^#{1,4}\s+(.+?)\s*$", text, flags=re.M)]
    missing = [w for w in wanted if not any(w.lower() in h for h in heads)]
    leftovers = sorted(set(re.findall(r"\[PREENCHER[^\]]*\]|\bTODO\b|\bXXX\b", text)))
    for m in missing:
        print(f"FALTA a seção: {m}")
    for l in leftovers:
        print(f"MARCADOR esquecido: {l}")
    if not missing and not leftovers:
        print(f"OK: {len(wanted)} seção(ões) presentes, sem marcadores pendentes.")
    return 1 if missing or leftovers else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
