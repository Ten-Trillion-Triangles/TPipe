#!/usr/bin/env python3
"""Compare Java CEntryPoint names, C header prototypes, and ELF exports."""

from __future__ import annotations

import argparse
from collections import Counter
from pathlib import Path
import re
import subprocess
import sys


JAVA_SYMBOL = re.compile(r'@CEntryPoint\s*\(\s*name\s*=\s*"(TPipe_[A-Za-z0-9_]+)"')
C_SYMBOL = re.compile(r"\b(TPipe_[A-Za-z0-9_]+)\s*\(")


def java_symbols(path: Path) -> Counter[str]:
    return Counter(JAVA_SYMBOL.findall(path.read_text(encoding="utf-8")))


def header_symbols(path: Path) -> Counter[str]:
    text = path.read_text(encoding="utf-8")
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    text = re.sub(r"^\s*//.*$", " ", text, flags=re.MULTILINE)
    return Counter(C_SYMBOL.findall(text))


def elf_symbols(path: Path) -> Counter[str]:
    output = subprocess.run(
        ["nm", "-D", "--defined-only", str(path)],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    names = []
    for line in output.splitlines():
        fields = line.split()
        if len(fields) < 3:
            continue
        name = fields[-1].split("@", 1)[0]
        if name.startswith("TPipe_"):
            names.append(name)
    return Counter(names)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bootstrap", required=True, type=Path)
    parser.add_argument("--header", action="append", required=True, type=Path,
                        help="C header to compare; may be repeated")
    parser.add_argument("--library", required=True, type=Path)
    args = parser.parse_args()

    sets: dict[str, Counter[str]] = {"Java @CEntryPoint": java_symbols(args.bootstrap)}
    for header in args.header:
        sets[f"C header {header.name}"] = header_symbols(header)
    sets["ELF exports"] = elf_symbols(args.library)

    reference_name = "Java @CEntryPoint"
    reference = set(sets[reference_name])
    errors = False
    print(f"Reference: {reference_name} ({len(reference)} unique, {sum(sets[reference_name].values())} declarations)")
    for name, counts in sets.items():
        symbols = set(counts)
        duplicates = sorted(symbol for symbol, count in counts.items() if count > 1)
        missing = sorted(reference - symbols)
        extra = sorted(symbols - reference)
        exact = not missing and not extra
        # Repeated declarations in a C header are legal and may come from
        # platform guards. Duplicate Java entrypoints or exported ELF names
        # are not; header signature conflicts are left to the C compiler.
        errors |= not exact or (name in {reference_name, "ELF exports"} and bool(duplicates))
        print(f"{name}: {len(symbols)} unique, {sum(counts.values())} declarations; "
              f"set={'exact' if exact else 'DIFFERENT'}; duplicates={len(duplicates)}")
        if missing:
            print("  missing: " + ", ".join(missing[:30]))
        if extra:
            print("  extra: " + ", ".join(extra[:30]))
        if duplicates:
            print("  duplicate names: " + ", ".join(duplicates[:30]))
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
