---
name: tpipe-abi-dev
description: >-
  Develop, catch up, audit, and verify 100% parity for the TPipe GraalVM Native C ABI
  (.so / .dll / .dylib) in a dedicated git worktree across core and all provider modules.
  Use when the user asks to continue or resume TPipe ABI development, catch an ABI worktree
  up with main, bridge new Kotlin/JVM public APIs to C, fix GraalVM reflection or feature-toggle
  gaps, run 11-lens ABI parity sweeps, or test native builds with C and LLDB harnesses.
---

# TPipe GraalVM Native ABI Development

Drive TPipe's GraalVM Native C ABI to **true 1:1 parity** with JVM TPipe across core and every provider module—with **zero regressions, zero feature reductions, and zero compromises**.

## Core Invariants (Non-Negotiable)

1. **Zero feature loss or regressions:** Never remove, weaken, or break any JVM TPipe feature, public signature, or behavior. The C ABI is strictly a native wrapper over TPipe.
2. **Worktree-isolated execution:** Never edit `main` directly or push to a remote unless the user explicitly asks. Do all ABI work inside a dedicated git worktree created from (or resumed on) the current working branch.
3. **Catch up with `main` first:** Before implementing new ABI coverage, merge `main` into the worktree branch and audit every touched non-native file against `main` so no `main` fixes are silently reverted.
4. **Durable out-of-repo tracking:** Store all progression ledgers, backlogs, lens state, reflection audits, and per-cycle review logs in `~/.local/share/tpipe-abi/<worktree-slug>/`—never commit per-cycle review logs or compiled `.so`/`.hprof`/`__pycache__` artifacts to git.
5. **100% honest coverage:** Never fold a failed/dropped sweep lens into a clean count. Record every unswept lens by name and re-sweep holes first in the next cycle.
6. **Research when blocked:** When stuck on GraalVM Native Image, Ktor, AWS SDK, kotlinx.serialization, C/FFI, or LLDB behavior outside TPipe, use web search / docs immediately instead of guessing or working around with partial coverage.

---

## Phase 0 — Worktree Setup & Structure Discovery

1. **Create or resume a git worktree** from the current working branch (unless already inside the target ABI worktree):
   - Inspect `git worktree list` and current branch (`git branch --show-current`).
   - Create a new worktree under `.worktrees/<abi-slug>` branched from the current working branch, or resume an existing ABI worktree if continuing prior work.
2. **Discover the checkout's ABI layout** before editing anything:
   ```bash
   python3 .agents/skills/tpipe-abi-dev/scripts/abi_preflight_audit.py --discover --init-state
   ```
   Verify and record the active paths (they differ between post-`Abi-Merge` `:TPipe-Native` layout and legacy root-project worktrees):
   - Kotlin/Java native shim root (`TPipe-Native/src/main/{kotlin,java}/com/TTT/Native/` vs `src/main/{kotlin,java}/com/TTT/Native/`)
   - Gradle module prefix (`:TPipe-Native:` vs `:`) and tasks (`generateTpipeAbiBootstrap`, `tpipeAbiSharedLibrary`)
   - C header & fixtures (`test/native/c/graalvm_abi.h`, `test/native/c/Makefile`, `test/native/lldb/`)
   - Specs & scripts (`Abi/specs/`, `Abi/scripts/compare_kotlin_api.py`, `Abi/scripts/compare_native_symbols.py`, `build-abi.sh`)
3. **Initialize or read durable state** under `~/.local/share/tpipe-abi/<worktree-slug>/`:
   - `PROGRESS.md` — chronological cycle ledger (symbols, commits, gate results)
   - `BACKLOG.md` — triaged P0–P3 parity gaps and status
   - `LENS-STATE.md` — 11-lens audit ledger (explicitly listing any unswept lenses)
   - `REFLECTION-MAP.md` — TPipe reflection sites and GraalVM native registration status
   - `cycles/REVIEW-cycle-<N>.md` — per-cycle critic findings and verification evidence

---

## Phase 1 — Catch Up with `main` First

Skip only if `git merge-base --is-ancestor main HEAD` is already true.

1. Check divergence: `git log --oneline HEAD..main`.
2. Merge `main` into the worktree branch (`git merge main`). Resolve conflicts intelligently:
   - **Always preserve `main`'s runtime behavior, security guards, prompts, streaming/SSE logic, and tests.**
   - Re-apply ABI hooks on top of `main`'s updated code rather than reverting `main` chunks.
3. Run a **mandatory non-whitespace diff audit** of every non-native `src/main` file against `main`:
   ```bash
   git diff -w main -- ':!TPipe-Native' ':!test/native' ':!Abi'
   python3 .agents/skills/tpipe-abi-dev/scripts/abi_preflight_audit.py --audit-diff main
   ```
4. Verify `./gradlew --no-daemon build -x test checkLegacyAbi` passes with **zero `.api` removals**, then commit the clean catch-up merge on the worktree branch.

---

## Phase 2 — Gap Sweep & Triage (Hybrid Orchestration)

Choose mode based on the request:
- **Targeted slice mode** (user named specific classes/features): inspect the target Kotlin API directly, verify gaps, and proceed to Phase 3.
- **Full parity / deep-dive mode**: run all **11 lenses** from [11-lenses-and-critic.md](./references/11-lenses-and-critic.md) using bounded-parallel `research` subagents (**3–4 concurrent subagents per batch**).
  - Always re-run any lenses listed as unswept in `LENS-STATE.md` first.
  - Cover **core modules first**, then expand across **every provider module** (`TPipe-Bedrock`, `TPipe-Ollama`, `TPipe-OpenRouter`, `TPipe-Codex`, `TPipe-GenericOpenAI`, `TPipe-MCP`, `TPipe-Defaults`, `TPipe-Tuner`, `TPipe-TraceServer`, `TPipe-AgentCore`).
  - Record any failed/empty subagent lens by name in `LENS-STATE.md` as **UNSWEPT**—never count it as clean.
  - Triage all confirmed gaps into `BACKLOG.md` grouped into cohesive vertical slices (P0 crashes/regressions → P1 missing core surfaces/reflection/callbacks → P2 provider surfaces/feature toggles → P3 edge cases/harness gaps).

---

## Phase 3 — Implement Slices Sequentially in the Worktree

Execute code edits sequentially (avoid concurrent edits to `NativeBridge.kt`, `TPipeBootstrap.java`, or `graalvm_abi.h`). Follow [guardrails-and-patterns.md](./references/guardrails-and-patterns.md) strictly:

1. **C-wrapper vs TPipe-internal boundary:**
   - Keep function/method bindings, C callbacks, and host-allocated buffers on the C-wrapper / callback-bridge side (`CallbackRegistry` / `NativeCallbackDispatcher`).
   - Bridge TPipe-owned objects via opaque handles (`HandleRegistry` / `HandleTypes`) calling the real Kotlin/JVM implementation—never fork or approximate TPipe business logic in the bridge.
2. **Reflection parity:**
   - For every newly bridged feature, check whether TPipe uses `KClass.memberProperties`, `declaredFields`, `Class.forName`, annotations, or `kotlinx.serialization` runtime lookup.
   - Register required classes/annotations/serializers in `TpipeAbiReflectionRegistrationFeature.java` and/or `META-INF/native-image/` reachability metadata, update `REFLECTION-MAP.md`, and add a native C test exercising the reflection path.
3. **Feature toggles (`tpipeAbi.include` / `tpipeAbi.exclude`):**
   - Assign every new `@CEntryPoint` symbol to its exact feature group in `TpipeAbiFeature.kt` and Gradle bootstrap filtering so users can include as much or as little of TPipe as they want.
4. **Tests & header parity:**
   - Add matching prototypes in `test/native/c/graalvm_abi.h`, unit tests in `TPipe-Native/src/test/`, C test assertions in `test/native/c/`, and LLDB harness verification in `test/native/lldb/`.
5. **Fast Inner-Loop Gate (after EVERY slice):**
   - Run the Tier-1 gate in [build-and-test-gates.md](./references/build-and-test-gates.md): JVM compile + `checkLegacyAbi` + targeted JVM tests + `:TPipe-Native:test` + bootstrap generation + `compare_native_symbols.py` (Java == header) + `abi_preflight_audit.py --audit-diff main`.
   - Once green, **auto-commit the verified slice locally** on the worktree branch and append a short entry to `~/.local/share/tpipe-abi/<worktree-slug>/PROGRESS.md`.

---

## Phase 4 — Cycle-Boundary Full Native Gate & Critic Loop

At the end of each cycle (and before declaring completion):

1. **Run the Tier-2 Full Native Gate** ([build-and-test-gates.md](./references/build-and-test-gates.md)):
   - Build all-groups `.so` (`TPIPE_NATIVE_IMAGE_HEAP=20g TPIPE_NATIVE_IMAGE_PROCESSORS=4`).
   - Verify exact 3-way symbol parity (`compare_native_symbols.py`: Java == header == ELF, 0 duplicates).
   - Run broad C suite + new slice C fixtures + LLDB harness (`< /dev/null`).
   - Build reduced feature-selection `.so` (`core,handle,callbacks,pipe`), verify 0 leaked disabled-group symbols and `test-feature-selection`, then **restore full bootstrap** (`generateTpipeAbiBootstrap --rerun-tasks`).
   - Run full offline JVM suites + `:aggregateDependencyBoundaryCheck` + `compare_kotlin_api.py` (0 JVM API removals).
2. **Run an independent adversarial Critic pass** via a read-only `research` subagent using the checklist in [11-lenses-and-critic.md](./references/11-lenses-and-critic.md).
   - Write findings to `~/.local/share/tpipe-abi/<worktree-slug>/cycles/REVIEW-cycle-<N>.md`.
   - Fix every confirmed P0–P3 critic finding and re-gate until the critic reports clean.
3. **Auto-commit** any critic fixes on the worktree branch and update `PROGRESS.md`, `BACKLOG.md`, and `LENS-STATE.md`.

---

## Phase 5 — Iterate to True 100% Parity

Repeat Phases 2–4 until **all** exit criteria hold simultaneously:
- `11/11` sweep lenses completed with **0 unswept holes** across core + all provider modules.
- **0 confirmed open gaps** in `BACKLOG.md`.
- **100% reflection parity** verified in native mode (not just JVM).
- **1:1 symbol parity** (`Java == header == ELF`, 0 duplicates) + **100% C & LLDB coverage** on newly added surfaces + verified reduced feature-toggle pruning.
- **0 JVM API removals**, **0 source-compat warnings/ambiguities**, **0 dead/unwired JVM fields**, clean POM/shadow boundary, and clean git status (no tracked `.so`/`.hprof`/`__pycache__`/review logs).
- Ask honestly: *Would a human engineer consider this a true, perfect 1:1 native ABI of TPipe with zero compromises?* If anything falls short, triage it and run another cycle.

---

## References & Helpers

- 11 sweep lenses, subagent fan-out rules, and critic checklist: [11-lenses-and-critic.md](./references/11-lenses-and-critic.md)
- Anti-regression guardrails, compat-bridge rules, reflection & TTT style: [guardrails-and-patterns.md](./references/guardrails-and-patterns.md)
- Exact Tier-1 & Tier-2 build/test/LLDB/feature-toggle commands: [build-and-test-gates.md](./references/build-and-test-gates.md)
- Preflight discovery, state init, and diff-audit script: [abi_preflight_audit.py](./scripts/abi_preflight_audit.py)
