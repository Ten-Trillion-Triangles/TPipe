# TPipe GraalVM Native ABI

This directory contains the spec set, plan, and reports for the TPipe GraalVM Native ABI — the C-callable surface that lets native host processes use every TPipe feature when TPipe is compiled to a shared library via `native-image --shared`.

## Quick links

- **Specs:** [specs/](specs/) — 7 documents defining the contract
  - [`graalvm-abi-overview.md`](specs/graalvm-abi-overview.md) — what this is and how it's layered
  - [`graalvm-abi-capability-version.md`](specs/graalvm-abi-capability-version.md) — how hosts detect available features
  - [`graalvm-abi-symbol-export.md`](specs/graalvm-abi-symbol-export.md) — naming, error codes, type marshaling
  - [`graalvm-abi-initialization.md`](specs/graalvm-abi-initialization.md) — init, shutdown, lifecycle
  - [`graalvm-abi-host-requirements.md`](specs/graalvm-abi-host-requirements.md) — what the C host must provide
  - [`graalvm-abi-feature-toggles.md`](specs/graalvm-abi-feature-toggles.md) — the Gradle DSL for compile-time feature selection
  - [`graalvm-abi-callback-bridge.md`](specs/graalvm-abi-callback-bridge.md) — how C function pointers are bridged into the JVM
- **Cycle plan:** [REVIEW-abi-cycle-1.md](REVIEW-abi-cycle-1.md) — what cycle 1 ships, what's deferred, how to verify
- **Source layout:**
  - `TPipe-Native/src/main/kotlin/com/TTT/Native/` — Kotlin shim layer (TpipeNative, NativeBridge, TpipeAbiFeature, HandleTypes, HandleRegistry, CallbackRegistry)
  - `TPipe-Native/src/main/java/com/TTT/Native/` — Java bootstrap and hosted Native Image features (TPipeBootstrap with @CEntryPoint, reflection/foreign registration, ErrorCode)
  - `TPipe-Native/build.gradle.kts` — GraalVM Native Image build, feature-selection (`:TPipe-Native:generateTpipeAbiBootstrap`, `:TPipe-Native:tpipeAbiSharedLibrary`)
  - `test/native/c/` — C public header, smoke test, Makefile
  - `test/native/lldb/` — LLDB harness
- **Build:** [`../build-abi.sh`](../build-abi.sh) — invokes `native-image --shared`

## Status

**ABI-Modern (updated 2026-12-01):** on branch `work/abi-modern`, caught up cleanly with `main` at `8108b982` (66 commits past `0dc8d569`), with **6,170** exported `@CEntryPoint` symbols (`1:1` parity across `TPipeBootstrap.java`, `test/native/c/graalvm_abi.h`, generated bootstrap, and `libtpipe-abi.so` ELF exports; 0 duplicates on Java and ELF).

Latest verified final gate (`build/native-image-20261201-main-8108b982-slice-e/libtpipe-abi.so`, built cleanly in 12m31s):
- **ELF symbol parity (`compare_native_symbols.py`):** `6,170` unique Java = `6,170` header = `6,170` ELF (`set=exact`, `0` duplicates on Java and ELF).
- **Broad C & LLDB smoke:** `test_tpipe_abi` **12,354 PASS / 0 FAIL**; `test-smoke-lldb` **6,170 resolved / 4,850 hit**, exit `0`.
- **Main catch-up Slices A / B / C / E (C + LLDB, 238/238 new symbols exercised in C):** Slice A (Core/StateHasher/P2P/PCP/Reasoning) **157/0** + **12/12 LLDB**; Slice B (PumpStation/SuperPath/Gateway/Wait/Force/PreMemory) **73/0** + **12/12 LLDB**; Slice C (GenericOpenAI Mantle / Ollama OLL-A..I & embeddings / OpenRouter OR-A..L & `/responses` & catalog) **49/0** + **15/15 LLDB**; Slice E (MultimodalContent/PathRequest/PumpStation wait+observer+interrupt+steering/SuperPath bulk+protocol/TodoListTask/Pipe stall/GenericOpenAI streaming options/ContextBank requireAccess) **52/0** + **11/11 LLDB**.
- **Parity & sweep-gap gates:** `test-openrouter-config-extended` PASS, `test-symbol-manifest-parity` PASS, `test-sweep-gap-closure` **82/0** + `test-sweep-gap-closure-lldb` **17/17**.
- **Feature selection (`core,handle,callbacks,pipe`, `build/native-image-20261201-core-pipe-slice-e/libtpipe-abi-reduced.so`):** **1,702** ELF exports matching reduced bootstrap (`0` missing, `0` extra, `0` leaked disabled-group symbols), `test-feature-selection` **12/0**.
- **Offline JVM suites (`-PtestHeapSize=1g`):** full root `:test` (**2,868** tests, 0 failures, 17 skipped) plus `:TPipe-OpenRouter:test`, `:TPipe-Codex:test`, `:TPipe-AgentCore:test`, `:TPipe-MCP:test`, `:TPipe-Defaults:test`, `:TPipe-TraceServer:test`, `:TPipe-Tuner:test`, and offline `:TPipe-Ollama`, `:TPipe-GenericOpenAI`, and `:TPipe-Bedrock` suites all passed.

**11-lens audit & reflection:** All 11 sweep lenses audited against `main` `8108b982` ([ABI-SWEEP-LENSES.md](ABI-SWEEP-LENSES.md)). `TpipeAbiReflectionRegistrationFeature.java` additionally registers `RuntimeState`, `kotlinx.serialization.Transient`, and `kotlin.jvm.Transient` for `StateHasher.kt` reflection (`KClass.memberProperties` / `property.annotations`), verified natively by Slice A (`exclude callback invoked via Kotlin reflection in native`). See [ABI-MODERN-PROGRESS.md](ABI-MODERN-PROGRESS.md) for the full chronological ledger.
