#!/usr/bin/env python3
"""Compare freshly generated Kotlin ABI dumps from two TPipe checkouts."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re
import sys
from typing import Iterable


IGNORED_MODULES = {"agentcore-live-smoke", "TPipe-Native"}
TYPE_LINE = re.compile(r"^public .*\bclass\s+([^\s:{]+)")


@dataclass(frozen=True, order=True)
class Member:
    owner: str
    signature: str

    @property
    def is_static_synthetic(self) -> bool:
        return self.signature.startswith("public static synthetic ")

    @property
    def is_nonstatic_synthetic(self) -> bool:
        return self.signature.startswith("public synthetic ")


@dataclass(frozen=True)
class ApiDump:
    module: str
    declarations: dict[str, str]
    members: frozenset[Member]


def parse_dump_lines(module: str, lines: Iterable[str]) -> ApiDump:
    """Parse Kotlin's textual ABI dump while qualifying members by owner type."""
    declarations: dict[str, str] = {}
    members: set[Member] = set()
    owner: str | None = None

    for line_number, line in enumerate(lines, start=1):
        declaration = TYPE_LINE.match(line)
        if declaration:
            owner = declaration.group(1)
            if owner in declarations:
                raise ValueError(f"duplicate type declaration {owner} at line {line_number}")
            declarations[owner] = line.strip()
        elif line.startswith("\tpublic "):
            if owner is None:
                raise ValueError(f"member without a type owner at line {line_number}")
            members.add(Member(owner, line.strip()))

    return ApiDump(module, declarations, frozenset(members))


def module_name(checkout: Path, dump_path: Path) -> str:
    module_dir = dump_path.parents[3].resolve()
    if module_dir == checkout:
        return "core"
    return module_dir.name


def scan_checkout(checkout_root: Path) -> dict[str, ApiDump]:
    """Find generated build/kotlin/abi dumps; ignore harness-only modules."""
    checkout = checkout_root.resolve()
    if not checkout.is_dir():
        raise ValueError(f"checkout root does not exist or is not a directory: {checkout}")

    dumps: dict[str, ApiDump] = {}
    for dump_path in sorted(checkout.glob("**/build/kotlin/abi/*.api")):
        # A workspace checkout can itself contain sibling worktrees. Their
        # generated dumps are not part of the selected checkout's API.
        if ".worktrees" in dump_path.relative_to(checkout).parts:
            continue
        module = module_name(checkout, dump_path)
        if module in IGNORED_MODULES:
            continue
        if module in dumps:
            raise ValueError(f"multiple ABI dump files found for module {module}")
        with dump_path.open(encoding="utf-8") as source:
            dumps[module] = parse_dump_lines(module, source)

    if not dumps:
        raise ValueError(f"no generated build/kotlin/abi/*.api dumps found under {checkout}")
    return dumps


def compare_module(module: str, abi: ApiDump | None, main: ApiDump | None) -> dict[str, object]:
    abi_dump = abi or ApiDump(module, {}, frozenset())
    main_dump = main or ApiDump(module, {}, frozenset())

    main_only_members = main_dump.members - abi_dump.members
    branch_only_members = abi_dump.members - main_dump.members
    main_normalized = {m for m in main_only_members if not m.is_static_synthetic}
    branch_normalized = {m for m in branch_only_members if not m.is_static_synthetic}

    shared_types = abi_dump.declarations.keys() & main_dump.declarations.keys()
    changed_types = sorted(
        name for name in shared_types
        if abi_dump.declarations[name] != main_dump.declarations[name]
    )

    row: dict[str, object] = {
        "module": module,
        "abi_dump_present": abi is not None,
        "main_dump_present": main is not None,
        "main_only_types": sorted(main_dump.declarations.keys() - abi_dump.declarations.keys()),
        "branch_only_types": sorted(abi_dump.declarations.keys() - main_dump.declarations.keys()),
        "changed_type_declarations": changed_types,
        "main_only_member_count": len(main_normalized),
        "main_only_non_synthetic_member_count": sum(not m.is_nonstatic_synthetic for m in main_normalized),
        "main_only_nonstatic_synthetic_count": sum(m.is_nonstatic_synthetic for m in main_normalized),
        "main_only_static_synthetic_count": sum(m.is_static_synthetic for m in main_only_members),
        "branch_only_member_count": len(branch_normalized),
        "branch_only_non_synthetic_member_count": sum(not m.is_nonstatic_synthetic for m in branch_normalized),
        "branch_only_nonstatic_synthetic_count": sum(m.is_nonstatic_synthetic for m in branch_normalized),
        "branch_only_static_synthetic_count": sum(m.is_static_synthetic for m in branch_only_members),
    }

    if main is not None and main_only_members:
        row["main_only_members"] = [
            {"owner": member.owner, "signature": member.signature}
            for member in sorted(main_only_members)
        ]
    if abi is not None and branch_only_members:
        row["branch_only_members"] = [
            {"owner": member.owner, "signature": member.signature}
            for member in sorted(branch_only_members)
        ]
    if main is not None and abi is not None and changed_types:
        row["type_declaration_details"] = [
            {
                "name": name,
                "abi": abi_dump.declarations[name],
                "main": main_dump.declarations[name],
            }
            for name in changed_types
        ]
    return row


def compare_checkouts(abi_root: Path, main_root: Path) -> dict[str, object]:
    abi_dumps = scan_checkout(abi_root)
    main_dumps = scan_checkout(main_root)
    modules = sorted(abi_dumps.keys() | main_dumps.keys())
    rows = [compare_module(module, abi_dumps.get(module), main_dumps.get(module)) for module in modules]
    count_keys = (
        "main_only_member_count",
        "main_only_non_synthetic_member_count",
        "main_only_nonstatic_synthetic_count",
        "main_only_static_synthetic_count",
        "branch_only_member_count",
        "branch_only_non_synthetic_member_count",
        "branch_only_nonstatic_synthetic_count",
        "branch_only_static_synthetic_count",
    )
    totals = {key: sum(int(row[key]) for row in rows) for key in count_keys}
    return {
        "abi_root": str(abi_root.resolve()),
        "main_root": str(main_root.resolve()),
        "ignored_modules": sorted(IGNORED_MODULES),
        "modules": rows,
        "totals": totals,
    }


def render_markdown(report: dict[str, object]) -> str:
    rows = report["modules"]
    assert isinstance(rows, list)
    headers = (
        "Module", "ABI dump", "Main-only types", "Changed type lines",
        "Main-only members*", "  non-synthetic", "  synthetic",
        "  static synthetic", "ABI-only types", "ABI-only members*",
    )
    output = [
        f"# Kotlin API dump comparison",
        "",
        f"- ABI checkout: `{report['abi_root']}`",
        f"- Main checkout: `{report['main_root']}`",
        f"- Ignored harness modules: {', '.join(report['ignored_modules'])}",
        "- Input is generated `build/kotlin/abi/*.api`, not checked-in API snapshots.",
        "- `*` excludes `public static synthetic` members; those are counted separately.",
        "",
        "| " + " | ".join(headers) + " |",
        "|" + "|".join(["---"] * len(headers)) + "|",
    ]
    for row in rows:
        assert isinstance(row, dict)
        output.append(
            "| " + " | ".join(
                str(value) for value in (
                    row["module"],
                    "yes" if row["abi_dump_present"] else "no",
                    len(row["main_only_types"]),
                    len(row["changed_type_declarations"]),
                    row["main_only_member_count"],
                    row["main_only_non_synthetic_member_count"],
                    row["main_only_nonstatic_synthetic_count"],
                    row["main_only_static_synthetic_count"],
                    len(row["branch_only_types"]),
                    row["branch_only_member_count"],
                )
            ) + " |"
        )
    totals = report["totals"]
    assert isinstance(totals, dict)
    output.extend([
        "",
        f"Main-only normalized member total: **{totals['main_only_member_count']}** "
        f"({totals['main_only_non_synthetic_member_count']} non-synthetic, "
        f"{totals['main_only_nonstatic_synthetic_count']} non-static synthetic/default, "
        f"{totals['main_only_static_synthetic_count']} static synthetic).",
        "",
    ])
    return "\n".join(output)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi-root", required=True, type=Path, help="ABI-Modern checkout root")
    parser.add_argument("--main-root", required=True, type=Path, help="selected main checkout root")
    parser.add_argument("--format", choices=("markdown", "json"), default="markdown")
    parser.add_argument("--details", action="store_true", help="include full member/type declaration details")
    args = parser.parse_args(argv)

    try:
        report = compare_checkouts(args.abi_root, args.main_root)
    except (OSError, ValueError) as error:
        parser.error(str(error))

    if not args.details:
        for row in report["modules"]:
            assert isinstance(row, dict)
            row.pop("main_only_members", None)
            row.pop("branch_only_members", None)
            row.pop("type_declaration_details", None)
    if args.format == "json":
        json.dump(report, sys.stdout, indent=2, sort_keys=True)
        sys.stdout.write("\n")
    else:
        sys.stdout.write(render_markdown(report))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
