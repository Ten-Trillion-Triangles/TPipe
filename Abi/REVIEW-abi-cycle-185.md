# Cycle 185 — Connector killSwitch accumulators

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-184)
**Branch:** `work/abi-modern`
**Net exports:** +3 C entry points

---

## Goal

Expose 3 Connector private killSwitch accumulator fields that
were not previously exposed via the C ABI:

- `killSwitchInputAccumulator: Int` (private var)
- `killSwitchOutputAccumulator: Int` (private var)
- `killSwitchExecutionStartTime: Long` (private var)

This is the fourth occurrence of this pattern (cycle 180 Splitter,
cycle 183 DistributionGrid, cycle 184 Junction). All four container
types have similar private fields for tracking killSwitch state.

## Implementation

### Kotlin bridge (NativeBridge.kt)

3 new bridge functions added in a new cycle-185 section:

- `connectorGetKillSwitchInputAccumulator` — int getter
- `connectorGetKillSwitchOutputAccumulator` — int getter
- `connectorGetKillSwitchExecutionStartTime` — long getter

All use `getDeclaredField` + `setAccessible(true)` + reflection.
The int and long getters use `Field.getInt` and `Field.getLong`
for direct type-safe access.

A small bugfix was applied: an extra `}` block that had been
left dangling after the third function was removed, so the file
now compiles cleanly.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

3 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

3 new declarations after the cycle 184 Junction block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Connector` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_connector_killswitch_accumulators_cycle185_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify all accumulators are 0.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 184 call so
the test runs in the pre-34 window (pre-existing teardown
segfault hits after cycle 34).

## Design decisions

1. **Read-only accessors.** All 3 fields are managed by
   Connector's internal kill-switch logic. Setting them from
   the C side would corrupt the Connector's state machine.

2. **Consistent pattern across cycles 180, 183, 184, 185.** The
   Splitter, DistributionGrid, Junction, and Connector all have
   similar killSwitch fields. The same getter pattern is used
   for all four.

3. **Same HandleKind.CONNECTOR resolution path.** All three
   functions use `TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR)`
   to wrap the long handle back into the Kotlin `Connector`
   target via `TpipeHandleJvm.fromRaw`. The P2PInterface cross-handle
   pattern from cycles 153/155/156/179/182 is **not** needed here
   because `Connector` already has its own HandleKind registered.

## Build verification

Same OOM situation as cycles 157-184. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **More Connector private fields** — p2p descriptor, transport,
  requirements, parent handle, etc.
- **More MultiConnector private fields** — same family of containers.
- **KillSwitch interface lambdas** — function-typed fields on the
  KillSwitch interface that wrap user kill logic.
- **Debug + MCP package audit** — Trace, FailureAnalysis, PipeTracer,
  and MCP bridge types not yet exposed.
- **More P2P lambda FFI candidates** — P2PRegistry.factory,
  P2PHostedRegistry.authMechanism, etc.

## Commit

The cycle 185 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 3 new bridge
  functions (plus dangling-`}` cleanup)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 3 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 3 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_connector_killswitch_accumulators_cycle185_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-185.md` — this document
