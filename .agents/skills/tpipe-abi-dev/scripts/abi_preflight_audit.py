#!/usr/bin/env python3
"""Preflight layout discovery, durable state initialization, and anti-regression diff audit for TPipe ABI."""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys


LENSES = [
    ("core-containers", "src/main/kotlin/Pipeline/ and src/main/kotlin/Pipe/"),
    ("context-memory", "src/main/kotlin/Context/, persistence, truncation, deepCopy()"),
    ("p2p-pcp", "src/main/kotlin/P2P/ and src/main/kotlin/PipeContextProtocol/"),
    ("providers", "TPipe-Bedrock/Ollama/OpenRouter/Codex/GenericOpenAI/MCP/Defaults/Tuner/TraceServer"),
    ("agentcore", "TPipe-AgentCore/"),
    ("feature-toggles", "TpipeAbiFeature.kt, bootstrap filtering, reduced .so pruning"),
    ("reflection", "TPipe reflection sites vs TpipeAbiReflectionRegistrationFeature.java & metadata"),
    ("callbacks", "CallbackRegistry / NativeCallbackDispatcher registration, reentrancy, release"),
    ("json-serialization", "serialize()/deserialize() repair paths, @Serializable, DTO routes"),
    ("harness-coverage", "test/native/c/ fixtures and test/native/lldb/ coverage"),
    ("jvm-gap", "Behavioral divergence between JVM mode and GraalVM Native Image mode"),
]

BLOAT_EXTENSIONS = (".so", ".dylib", ".dll", ".a", ".hprof", ".pyc")


def run_git(repo_root: Path, args: list[str], check: bool = True) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=repo_root,
        check=check,
        capture_output=True,
        text=True,
    )


def find_repo_root() -> Path:
    res = subprocess.run(
        ["git", "rev-parse", "--show-toplevel"],
        check=True,
        capture_output=True,
        text=True,
    )
    return Path(res.stdout.strip())


def sanitize_slug(raw: str) -> str:
    slug = re.sub(r"[^A-Za-z0-9._-]+", "-", raw).strip("-")
    return slug or "default"


def xdg_state_dir(slug: str) -> Path:
    base = os.environ.get("XDG_DATA_HOME")
    root = Path(base) if base else Path.home() / ".local" / "share"
    return root / "tpipe-abi" / slug


def discover(repo_root: Path) -> dict[str, object]:
    branch = run_git(repo_root, ["branch", "--show-current"]).stdout.strip() or "HEAD"
    slug = sanitize_slug(branch if branch != "HEAD" else repo_root.name)
    is_modular = (repo_root / "TPipe-Native" / "src" / "main").is_dir()
    layout = "modular" if is_modular else "legacy"
    native_prefix = Path("TPipe-Native") if is_modular else Path(".")
    gradle_prefix = ":TPipe-Native:" if is_modular else ":"

    main_exists = run_git(repo_root, ["rev-parse", "--verify", "main"], check=False).returncode == 0
    commits_behind_main: int | None = None
    if main_exists:
        cnt = run_git(repo_root, ["rev-list", "--count", "HEAD..main"], check=False)
        if cnt.returncode == 0 and cnt.stdout.strip().isdigit():
            commits_behind_main = int(cnt.stdout.strip())

    def rel_if_exists(path: Path) -> str | None:
        return str(path.relative_to(repo_root)) if path.exists() else None

    return {
        "repoRoot": str(repo_root),
        "branch": branch,
        "worktreeSlug": slug,
        "abiLayout": layout,
        "gradleModulePrefix": gradle_prefix,
        "paths": {
            "nativeBridge": rel_if_exists(repo_root / native_prefix / "src/main/kotlin/com/TTT/Native/NativeBridge.kt"),
            "bootstrapJava": rel_if_exists(repo_root / native_prefix / "src/main/java/com/TTT/Native/TPipeBootstrap.java"),
            "featureToggles": rel_if_exists(repo_root / native_prefix / "src/main/kotlin/com/TTT/Native/TpipeAbiFeature.kt"),
            "reflectionFeature": rel_if_exists(repo_root / native_prefix / "src/main/java/com/TTT/Native/TpipeAbiReflectionRegistrationFeature.java"),
            "cHeader": rel_if_exists(repo_root / "test/native/c/graalvm_abi.h"),
            "cMakefile": rel_if_exists(repo_root / "test/native/c/Makefile"),
            "lldbDir": rel_if_exists(repo_root / "test/native/lldb"),
            "buildAbiScript": rel_if_exists(repo_root / "build-abi.sh"),
            "compareKotlinApi": rel_if_exists(repo_root / "Abi/scripts/compare_kotlin_api.py"),
            "compareNativeSymbols": rel_if_exists(repo_root / "Abi/scripts/compare_native_symbols.py"),
        },
        "mainCatchup": {
            "mainRefPresent": main_exists,
            "commitsBehindMain": commits_behind_main,
            "caughtUp": commits_behind_main == 0 if commits_behind_main is not None else None,
        },
        "stateDir": str(xdg_state_dir(slug)),
    }


def init_state(info: dict[str, object]) -> list[str]:
    state_dir = Path(str(info["stateDir"]))
    cycles_dir = state_dir / "cycles"
    cycles_dir.mkdir(parents=True, exist_ok=True)
    created: list[str] = []

    branch = info["branch"]
    repo_root = info["repoRoot"]
    layout = info["abiLayout"]

    templates = {
        "PROGRESS.md": (
            f"# TPipe ABI Progress Ledger ({branch})\n\n"
            f"- **Worktree:** `{repo_root}`\n"
            f"- **Layout:** `{layout}`\n\n"
            "## Cycle Ledger\n\n"
            "<!-- Append verified slices and cycle gate results below. -->\n"
        ),
        "BACKLOG.md": (
            f"# TPipe ABI Parity Backlog ({branch})\n\n"
            "Priority tiers: **P0** (crashes/regressions/broken builds), **P1** (core/reflection/callbacks/main parity), "
            "**P2** (providers/feature-toggles/harness), **P3** (edge cases/diagnostics).\n\n"
            "| ID | Priority | Lens | Module / Symbol | Status | Notes |\n"
            "|----|----------|------|-----------------|--------|-------|\n"
        ),
        "LENS-STATE.md": (
            f"# 11-Lens Audit State ({branch})\n\n"
            "Rule: Never count an `UNSWEPT` lens as clean. Re-run `UNSWEPT` lenses first in the next cycle.\n\n"
            "| # | Lens Key | Scope | Status | Last Cycle |\n"
            "|---|----------|-------|--------|------------|\n"
            + "\n".join(
                f"| {idx} | `{key}` | {scope} | `UNSWEPT` | — |"
                for idx, (key, scope) in enumerate(LENSES, start=1)
            )
            + "\n"
        ),
        "REFLECTION-MAP.md": (
            f"# TPipe GraalVM Reflection Map ({branch})\n\n"
            "Track every TPipe reflection call site and verify native-image registration & C test coverage.\n\n"
            "| Site / File | Reflection Mechanism | Registered In | Native C Test | Status |\n"
            "|-------------|----------------------|---------------|---------------|--------|\n"
        ),
    }

    for name, body in templates.items():
        target = state_dir / name
        if not target.exists():
            target.write_text(body, encoding="utf-8")
            created.append(str(target))

    return created


def parse_diff_by_file(diff_text: str) -> dict[str, list[str]]:
    files: dict[str, list[str]] = {}
    current: str | None = None
    for line in diff_text.splitlines():
        if line.startswith("diff --git "):
            parts = line.split(" b/", 1)
            current = parts[1] if len(parts) == 2 else None
            if current is not None:
                files.setdefault(current, [])
        elif current is not None:
            files[current].append(line)
    return files


def audit_diff(repo_root: Path, base_ref: str) -> list[dict[str, str]]:
    findings: list[dict[str, str]] = []

    def add(check: str, severity: str, file_path: str, detail: str) -> None:
        findings.append({
            "check": check,
            "severity": severity,
            "file": file_path,
            "detail": detail,
        })

    # Check 1: .api removals (excluding TPipe-Native/api/TPipe-Native.api)
    api_diff = run_git(
        repo_root,
        ["diff", base_ref, "--", "*.api", ":!TPipe-Native/api/TPipe-Native.api"],
        check=False,
    )
    if api_diff.returncode == 0 and api_diff.stdout:
        for file_path, lines in parse_diff_by_file(api_diff.stdout).items():
            removed = [l[1:] for l in lines if l.startswith("-") and not l.startswith("---")]
            if removed:
                add(
                    "api-removals",
                    "P0",
                    file_path,
                    f"{len(removed)} removed JVM API line(s), first: {removed[0].strip()}",
                )

    # Check 2 & 3 & 5: Non-native Kotlin/Java src/main diff checks
    src_diff = run_git(
        repo_root,
        [
            "diff",
            "-U3",
            base_ref,
            "--",
            "*.kt",
            "*.java",
            ":!TPipe-Native",
            ":!src/main/kotlin/com/TTT/Native",
            ":!src/main/java/com/TTT/Native",
            ":!**/src/test/**",
            ":!src/test/**",
        ],
        check=False,
    )
    if src_diff.returncode == 0 and src_diff.stdout:
        for file_path, lines in parse_diff_by_file(src_diff.stdout).items():
            added_lines = [l[1:] for l in lines if l.startswith("+") and not l.startswith("+++")]
            removed_lines = [l[1:] for l in lines if l.startswith("-") and not l.startswith("---")]

            # 2a. @Deprecated compat/bridge without DeprecationLevel.HIDDEN
            for idx, line in enumerate(lines):
                if line.startswith("+") and "@Deprecated" in line:
                    low = line.lower()
                    if ("compat" in low or "bridge" in low) and "DeprecationLevel.HIDDEN" not in line:
                        add(
                            "non-hidden-compat-bridge",
                            "P1",
                            file_path,
                            f"Added compatibility @Deprecated without DeprecationLevel.HIDDEN: {line[1:].strip()}",
                        )

                # 2b. Secondary compat constructor( or fun copy( whose nearby context mentions bridge/retains/legacy without HIDDEN
                if line.startswith("+") and re.search(r"\b(constructor\s*\(|fun\s+copy\s*\()", line):
                    window = "\n".join(lines[max(0, idx - 5) : idx + 1])
                    if re.search(r"(Retains|compat|bridge|legacy)", window, re.IGNORECASE) and "DeprecationLevel.HIDDEN" not in window:
                        add(
                            "non-hidden-compat-bridge",
                            "P1",
                            file_path,
                            f"Added compatibility overload without DeprecationLevel.HIDDEN: {line[1:].strip()}",
                        )

            # 3a. PathObject.abortRecursive removed
            if file_path == "src/main/kotlin/Pipeline/PumpStation.kt":
                if any("override suspend fun abortRecursive()" in l for l in removed_lines) and not any(
                    "override suspend fun abortRecursive()" in l for l in added_lines
                ):
                    add(
                        "silent-regression",
                        "P0",
                        file_path,
                        "PathObject.abortRecursive() override was removed (silently falls back to P2PInterface no-op).",
                    )

            # 3b. PumpStationLoop custom*SystemPrompt removed
            if file_path == "src/main/kotlin/Pipeline/PumpStationLoop.kt":
                for sym in ("customJudgeSystemPrompt", "customDispatchSystemPrompt", "customGoalSystemPrompt"):
                    if any(sym in l for l in removed_lines) and not any(sym in l for l in added_lines):
                        add(
                            "silent-regression",
                            "P0",
                            file_path,
                            f"{sym} override usage removed from PumpStationLoop.kt.",
                        )

            # 3c. String-based ContextAccessDeniedException check
            if any("com.TTT.Context.ContextAccessDeniedException" in l for l in added_lines):
                add(
                    "fragile-exception-check",
                    "P2",
                    file_path,
                    "Added string-based ContextAccessDeniedException class-name check instead of direct catch.",
                )

            # 3d. Mangled nested /** inside an open /** block
            in_kdoc = False
            for l in added_lines:
                stripped = l.strip()
                if stripped.startswith("/**"):
                    if in_kdoc:
                        add(
                            "mangled-kdoc",
                            "P2",
                            file_path,
                            "Nested/unclosed /** KDoc block detected in added lines.",
                        )
                    in_kdoc = "*/" not in stripped[3:]
                elif in_kdoc and "*/" in stripped:
                    in_kdoc = False

            # 5. GraalVM import leakage outside native module
            for l in added_lines:
                if re.match(r"^\s*import\s+(org\.graalvm\.|com\.oracle\.svm\.)", l):
                    add(
                        "graalvm-leakage",
                        "P0",
                        file_path,
                        f"GraalVM import leaked outside native module: {l.strip()}",
                    )

    # Check 4: Tracked binary/bloat hygiene
    tracked = run_git(repo_root, ["ls-files"], check=True).stdout.splitlines()
    for path in tracked:
        low = path.lower()
        if (
            low.endswith(BLOAT_EXTENSIONS)
            or "/__pycache__/" in low
            or low.startswith("__pycache__/")
            or re.match(r"^Abi/(REVIEW-abi-cycle-|AUDIT-|TRIAGE-).*\.md$", path)
        ):
            add(
                "repo-hygiene",
                "P1",
                path,
                "Tracked binary/cache/review-log artifact should not be committed to git.",
            )

    return findings


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--discover", action="store_true", help="Discover worktree and ABI layout.")
    parser.add_argument("--init-state", action="store_true", help="Initialize durable external state files.")
    parser.add_argument(
        "--audit-diff",
        nargs="?",
        const="main",
        default=None,
        metavar="BASE_REF",
        help="Run static anti-regression audit against BASE_REF (default: main).",
    )
    parser.add_argument("--json", action="store_true", help="Emit JSON output.")
    args = parser.parse_args()

    if not (args.discover or args.init_state or args.audit_diff is not None):
        parser.print_help()
        return 2

    repo_root = find_repo_root()
    info = discover(repo_root)
    created_files: list[str] = []
    if args.init_state:
        created_files = init_state(info)

    findings: list[dict[str, str]] = []
    if args.audit_diff is not None:
        findings = audit_diff(repo_root, args.audit_diff)

    if args.json:
        payload: dict[str, object] = {}
        if args.discover or args.init_state:
            payload["discovery"] = info
        if args.init_state:
            payload["initializedFiles"] = created_files
        if args.audit_diff is not None:
            payload["auditBase"] = args.audit_diff
            payload["findings"] = findings
        print(json.dumps(payload, indent=2))
    else:
        if args.discover:
            mc = info["mainCatchup"]
            print(f"Repo root      : {info['repoRoot']}")
            print(f"Branch / Slug  : {info['branch']} ({info['worktreeSlug']})")
            print(f"ABI layout     : {info['abiLayout']} (gradle prefix '{info['gradleModulePrefix']}')")
            print(f"State dir      : {info['stateDir']}")
            print(f"Main catch-up  : behind={mc['commitsBehindMain']} caughtUp={mc['caughtUp']}")
            for k, v in info["paths"].items():  # type: ignore[union-attr]
                print(f"  {k:18s}: {v or 'MISSING'}")
        if args.init_state:
            print(f"State dir ready: {info['stateDir']} (created {len(created_files)} new file(s))")
            for f in created_files:
                print(f"  created: {f}")
        if args.audit_diff is not None:
            print(f"Audit vs {args.audit_diff}: {len(findings)} finding(s)")
            for item in findings:
                print(f"  [{item['severity']}] ({item['check']}) {item['file']}: {item['detail']}")

    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
