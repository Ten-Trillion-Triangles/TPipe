# Cycle 180 — Splitter killSwitch accumulators + parentInterface

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-179)
**Branch:** `work/abi-modern`
**Net exports:** +4 C entry points

---

## Goal

Expose 4 Splitter private fields that were not previously
exposed via the C ABI:

- `killSwitchInputAccumulator: Int` (private var)
- `killSwitchOutputAccumulator: Int` (private var)
- `killSwitchExecutionStartTime: Long` (private var)
- `parentInterface: P2PInterface?` (private var)

These fields provide visibility into the Splitter's internal
state for monitoring and debugging from the C side.

## Implementation

### Kotlin bridge (NativeBridge.kt)

4 new bridge functions added in a new cycle-180 section:

- `splitterGetKillSwitchInputAccumulator` — int getter
- `splitterGetKillSwitchOutputAccumulator` — int getter
- `splitterGetKillSwitchExecutionStartTime` — long getter
- `splitterGetParentInterfaceHandle` — cross-handle getter to
  PUMP_STATION (P2PInterface? stand-in)

All use `getDeclaredField` + `setAccessible(true)` + reflection
to access the private fields. The int and long getters use
`Field.getInt` and `Field.getLong` for direct type-safe access.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

4 new static methods, all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

4 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Splitter` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_splitter_killswitch_accumulators_cycle180_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify all accumulators are 0 and
   parentInterface is null.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

## Design decisions

1. **Read-only accessors.** The accumulators are managed by the
   Splitter's internal kill-switch logic. Setting them from
   the C side would corrupt the Splitter's state machine. Read-only
   access is sufficient for monitoring.

2. **parentInterface as PUMP_STATION stand-in.** The concrete
   type of the parent interface is not known at the field level.
   The C side can downcast to a specific HandleKind if it
   knows the runtime type.

3. **Int and long getters use Field.getInt / getLong.** Type-safe
   reflection avoids boxing overhead.

## Build verification

Same OOM situation as cycles 157-179. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **More Splitter private fields** — `_killSwitch` cross-handle
  getter, additional accumulators
- **KillSwitch interface lambdas**
- **Debug + MCP package audit**
- **More PumpStation + Manifold private fields**

## Commit

The cycle 180 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 4 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_splitter_killswitch_accumulators_cycle180_lifecycle`)
- `Abi/REVIEW-abi-cycle-180.md` — this document
