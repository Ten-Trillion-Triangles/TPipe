# Cycle 184 — Junction killSwitch accumulators

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-183)
**Branch:** `work/abi-modern`
**Net exports:** +3 C entry points

---

## Goal

Expose 3 Junction private killSwitch accumulator fields that
were not previously exposed via the C ABI:

- `killSwitchInputAccumulator: Int` (private var)
- `killSwitchOutputAccumulator: Int` (private var)
- `killSwitchExecutionStartTime: Long` (private var)

This is the third occurrence of this pattern (cycle 180 Splitter,
cycle 183 DistributionGrid). All three container types have
similar private fields for tracking killSwitch state.

## Implementation

### Kotlin bridge (NativeBridge.kt)

3 new bridge functions added in a new cycle-184 section:

- `junctionGetKillSwitchInputAccumulator` — int getter
- `junctionGetKillSwitchOutputAccumulator` — int getter
- `junctionGetKillSwitchExecutionStartTime` — long getter

All use `getDeclaredField` + `setAccessible(true)` + reflection.
The int and long getters use `Field.getInt` and `Field.getLong`
for direct type-safe access.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

3 new static methods, all delegating to the matching bridge
function. The class structure was also fixed during this
cycle — an extra `}` from a previous edit was removed.

### C header (graalvm_abi.h)

3 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Junction` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_junction_killswitch_accumulators_cycle184_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify all accumulators are 0.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

## Design decisions

1. **Read-only accessors.** All 3 fields are managed by
   Junction's internal kill-switch logic. Setting them from
   the C side would corrupt the Junction's state machine.

2. **Consistent pattern across cycles 180, 183, 184.** The
   Splitter, DistributionGrid, and Junction all have similar
   killSwitch fields. The same getter pattern is used for all
   three.

## Build verification

Same OOM situation as cycles 157-183. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **More Junction private fields** — `p2pDescriptor`, `p2pTransport`,
  `p2PRequirements`, `containerObject`, `parentInterface` (the
  `p2p*` fields are already exposed via cycle 156 cross-handle
  getters on Manifold; for Junction they may need separate work)
- **KillSwitch interface lambdas**
- **Debug + MCP package audit**
- **More Manifold + PumpStation + Splitter private fields**

## Commit

The cycle 184 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 3 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 3 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 3 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_killswitch_accumulators_cycle184_lifecycle`)
- `Abi/REVIEW-abi-cycle-184.md` — this document
