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
  - `src/main/kotlin/com/TTT/Native/` — Kotlin shim layer (TpipeNative, NativeBridge, HandleTypes, HandleRegistry, CallbackRegistry)
  - `src/main/java/com/TTT/Native/` — Java bootstrap (TPipeBootstrap with @CEntryPoint, TpipeAbiFeatures, ErrorCode)
  - `test/native/c/` — C public header, smoke test, Makefile
  - `test/native/lldb/` — LLDB harness
- **Build:** [`../build-abi.sh`](../build-abi.sh) — invokes `native-image --shared`

## Status

**Cycle 1 (foundation + Pipe + Pipeline):** in progress on branch `work/abi-modern`. 24 symbols exported. Verification in progress.

**Cycles 2-4:** planned; see the cycle 1 plan doc for the roadmap.
