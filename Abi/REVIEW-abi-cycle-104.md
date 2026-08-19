# Cycle 104 — KillSwitch per-field accessors

**Branch:** `work/abi-modern` @ `4355022d` (cycle 103 base)
**Date opened:** 2026-08-19
**Goal:** Add per-field accessors for the KillSwitch data class. KillSwitch had 0 C ABI symbols despite being a critical P2P type used as an emergency safety mechanism.

## New symbols (6)

| symbol | returns |
|--------|---------|
| `TPipe_KillSwitch_create` | `tpipe_handle_t` |
| `TPipe_KillSwitch_release` | `int` |
| `TPipe_KillSwitch_getInputTokenLimit` | `int` (outValue + outHasValue) |
| `TPipe_KillSwitch_setInputTokenLimit` | `int` (hasValue=0 to clear) |
| `TPipe_KillSwitch_getOutputTokenLimit` | `int` (outValue + outHasValue) |
| `TPipe_KillSwitch_setOutputTokenLimit` | `int` (hasValue=0 to clear) |

**Total cycle-104 exports: 6 symbols.**
**Cumulative after cycle 104: 1043 symbols.**

## Source mods

### New HandleKind

Added `KILL_SWITCH` to `HandleTypes.kt`.

### New bridge methods (Kotlin)

6 new methods in `NativeBridge.kt`:
- 1 create / 1 release (2)
- 2 nullable Int accessors for `inputTokenLimit: Int?` with the cycle 84 hasValue flag pattern (4)
- 2 nullable Int accessors for `outputTokenLimit: Int?` (already exposed via the cycle 84 pattern)

The KillSwitch fields are `val` (immutable), so the setters use Java reflection (`getDeclaredField` + `setAccessible`) to mutate the field in place. This is the same pattern used elsewhere in the ABI for immutable data class fields.

The `onTripped: (KillSwitchContext) -> Nothing` field is a function-typed setter (lambda) and is deferred to the Kotlin lambda FFI work — the C ABI cannot supply a Kotlin function without that infrastructure.

### New C entry points (Java @CEntryPoint)

6 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The 4 nullable accessors use two out-parameter pointers (`outValue`, `outHasValue`); the create/release use direct types.

### C header

`graalvm_abi.h` gained 6 new function declarations with a doc comment noting that `onTripped` is deferred to the lambda FFI work.

### C test

One new test function: `test_kill_switch_cycle104_lifecycle` — 18 assertions (2 default-null checks + 1 set/get round-trip + 1 set/get round-trip + 1 back-to-null + 1 invalid handle + 1 release + 2 release/error path).

Total test count: 2688 → 2706 (18 new assertions).

## Test results

**2706 PASS / 0 FAIL** in `test_tpipe_abi`.

## Coverage status

After 104 cycles, the abi-modern worktree has exposed:

- P2PRequest: 17 symbols
- P2PResponse: 5 symbols
- P2PRequirements: 19 symbols
- KillSwitch: 6 symbols

Total P2P-family symbols: 47. The remaining P2P types are:
- **P2PStdioHost** — 2 symbols (`create`/`release` for the singleton). The `runOnce` method is `suspend`; bridge via `runBlocking` in a future cycle.
- **P2PHost** — 0 symbols. Similar to P2PStdioHost; `suspend`-based singleton.
- **P2PStdioHostSession** — likely 0 (the P2P stm host session class).

The P2PStdioHost and P2PHost singletons are mostly `suspend`-based. The C ABI doesn't have a great story for `suspend` functions (the existing pattern is `runBlocking` for one-shot calls, like the cycle 1 `pipeExecute`). Future cycles can wire up P2PStdioHost.runOnce / similar as blocking-entry points.

## Next step

Cycle 105 will continue the gap audit. The next impact targets are:
1. **PumpStation scalars batch 4** — `_runsInBackground`, `_suppressHistoryEmit`, `tracingEnabled`, plus a few more unexposed private fields.
2. **P2PStdioHost + P2PHost** — the suspend singletons.
3. **PcpContext / PcpRequest / PcpResponse / PcpRegistry / PcpThreadPool** — the PCP family. The C ABI has 1 PcpThreadPool symbol already (max concurrency); the rest of the PCP types need a focused cycle.
4. **TPipeConfig** — the runtime configuration class with 50+ fields. Most are simple scalars; some are objects.

## ABI symbol count

Before cycle 104: 1037 TPipe_* function symbols.
After cycle 104: 1043 TPipe_* function symbols.
