# Cycle 103 — P2PRequirements per-field accessors

**Branch:** `work/abi-modern` @ `b53a3b9c` (cycle 102 base)
**Date opened:** 2026-08-19
**Goal:** Add per-field accessors for the 11 simple P2PRequirements fields. P2PRequest and P2PResponse were already heavily exposed (28 symbols) but P2PRequirements had zero C ABI symbols.

## New symbols (19)

### P2PRequirements — 19 symbols
| symbol | returns |
|--------|---------|
| `TPipe_P2PRequirements_create` | `tpipe_handle_t` |
| `TPipe_P2PRequirements_release` | `int` |
| `TPipe_P2PRequirements_setRequireConverseInput` / `getRequireConverseInput` | `int` (bool 0/1) |
| `TPipe_P2PRequirements_setAllowAgentDuplication` / `getAllowAgentDuplication` | `int` |
| `TPipe_P2PRequirements_setAllowCustomContext` / `getAllowCustomContext` | `int` |
| `TPipe_P2PRequirements_setAllowCustomJson` / `getAllowCustomJson` | `int` |
| `TPipe_P2PRequirements_setAllowExternalConnections` / `getAllowExternalConnections` | `int` |
| `TPipe_P2PRequirements_setAllowMultiPageContext` / `getAllowMultiPageContext` | `int` |
| `TPipe_P2PRequirements_setMaxTokens` / `getMaxTokens` | `int` |
| `TPipe_P2PRequirements_setMaxBinarySize` / `getMaxBinarySize` | `int` |
| `TPipe_P2PRequirements_getAcceptedContentJson` | `int` (string, JSON array of `SupportedContentTypes` names; "null" if unset) |

**Total cycle-103 exports: 19 symbols.**
**Cumulative after cycle 103: 1037 symbols.**

## Source mods

### New HandleKind

Added `P2P_REQUIREMENTS` to `HandleTypes.kt` (it was missing — only P2P_REQUEST and P2P_RESPONSE were defined for the P2P family).

### New bridge methods (Kotlin)

17 new methods in `NativeBridge.kt`:

- 1 create / 1 release (2)
- 6 bool set/get pairs (12)
- 2 Int set/get pairs for maxTokens and maxBinarySize (4)
- 1 string JSON getter for the `acceptedContent: MutableList<SupportedContentTypes>?` list

All fields are public `var` on the P2PRequirements data class so the bridge accesses them directly with no reflection needed.

The `authMechanism: (suspend (authBody: String) -> Boolean)?` field is a function-typed setter that requires the Kotlin lambda FFI work (a future cycle) — it's deliberately excluded from cycle 103.

### New C entry points (Java @CEntryPoint)

17 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The 12 bool/Int accessors use direct return; the 1 string-out access (`getAcceptedContentJson`) uses the `readOutBuf` / `writeOutResult` helper.

### C header

`graalvm_abi.h` gained 17 new function declarations with a doc comment noting that `authMechanism` is deferred to the lambda FFI work.

### C test

One new test function: `test_p2p_requirements_cycle103_lifecycle` — 27 assertions (6 default bools + 1 round-trip + 1 batch round-trip + 3 maxTokens default+round-trip + 3 maxBinarySize default+round-trip + 1 acceptedContent default null + 1 invalid handle + 2 release).

Total test count: 2661 → 2688 (27 new assertions).

## Test results

**2688 PASS / 0 FAIL** in `test_tpipe_abi`.

## Coverage status

After 103 cycles, the abi-modern worktree has exposed:

- P2PRequest: 17 symbols (create/release + set/get × 8 fields + 1 prompt set/get)
- P2PResponse: 5 symbols (create/release + getOutput/setOutput + getRejectionJson/setRejectionJson)
- P2PRequirements: 19 symbols (this cycle)

Total P2P-family symbols: 41. The remaining P2P types are:
- **KillSwitch** — 0 symbols (need a focused cycle)
- **P2PStdioHost** — 2 symbols (`create`/`release` for the singleton; the `runOnce` method is `suspend` and not easily bridgeable)
- **P2PHost** — 0 symbols (similar to P2PStdioHost — `suspend`-based singleton)
- **P2PStdioHostSession** — likely 0 (the P2P stm host session class)

The P2PStdioHost and P2PHost are mostly `suspend`-based singletons. The C ABI doesn't have a great story for `suspend` functions (the existing pattern is `runBlocking` for one-shot calls, like the cycle 1 `pipeExecute`). Future cycles can wire up P2PStdioHost.runOnce / similar as blocking-entry points.

## Next step

Cycle 104 will continue the gap audit. Next highest-impact targets are:
1. **KillSwitch** — the missing P2P type. It's a data class with 3 fields (inputTokenLimit, outputTokenLimit, onTripped callback). The data fields can be exposed; the callback is lambda FFI.
2. **P2PStdioHost + P2PHost** — suspend singletons; bridge via `runBlocking`.
3. **PumpStation scalars batch 4** — more unexposed private fields (e.g. `_runsInBackground`, `_suppressHistoryEmit`, `tracingEnabled`).

## ABI symbol count

Before cycle 103: 1018 TPipe_* function symbols.
After cycle 103: 1037 TPipe_* function symbols.
