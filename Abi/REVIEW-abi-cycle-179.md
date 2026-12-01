# Cycle 179 — PumpStation agent cross-handle getters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-178)
**Branch:** `work/abi-modern`
**Net exports:** +4 C entry points

---

## Goal

Expose 4 P2PInterface-typed agent fields on PumpStation that
were not previously exposed via the C ABI:

- `interventionAgent: P2PInterface?`
- `healthAgent: P2PInterface?`
- `lorebookAgent: P2PInterface?`
- `summaryAgent: P2PInterface?`

These are private fields on PumpStation that hold optional
P2P agents used for various PumpStation lifecycle tasks. Each
field is null by default.

## Implementation

### Kotlin bridge (NativeBridge.kt)

4 new bridge functions added in a new cycle-179 section:

- `pumpStationGetInterventionAgentHandle` — cross-handle getter
- `pumpStationGetHealthAgentHandle` — cross-handle getter
- `pumpStationGetLorebookAgentHandle` — cross-handle getter
- `pumpStationGetSummaryAgentHandle` — cross-handle getter

All use the `PUMP_STATION` stand-in HandleKind (cycle 153 pattern)
since the concrete type is not known at the field level. The
fields are read via reflection (`getDeclaredField` +
`setAccessible(true)`). `HandleRegistry.findByTarget` is used
to preserve handle identity.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

4 new static methods, all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

4 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.PumpStation` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_pump_station_agent_handles_cycle179_lifecycle` exercises
the new functions in 2 phases:

1. **Defaults** — verify all 4 agent fields are null (returns 0)
2. **Invalid handle** — returns -2 for `0xdeadbeefL`

## Design decisions

1. **PUMP_STATION as HandleKind stand-in.** The concrete type
   of the agent is not known at the field level (could be
   Pipeline, Manifold, Junction, etc.). The C side receives a
   PUMP_STATION handle and can downcast to the specific type
   if it knows the runtime type. This is consistent with the
   cycle 153 JunctionBinding pattern.

2. **Handle identity preserved.** `HandleRegistry.findByTarget`
   returns the existing handle if the agent is already registered
   (e.g. from a cross-handle getter on Manifold or P2PDescriptor).
   This prevents duplicate handle allocation.

3. **No setters.** These are private fields; setting them from
   the C side would require the Kotlin side to perform a complex
   re-binding of the agent. Setters are deferred to a future
   cycle if needed.

## Build verification

Same OOM situation as cycles 157-178. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **KillSwitch interface lambdas** — many function-typed fields
- **Debug + MCP package audit**
- **PumpStation setters for these 4 agent fields** (if needed)
- **More PumpStation private fields** — parentInterface,
  internalAgent, additionalHarnessAgentSlots, etc.

## Commit

The cycle 179 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 4 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_agent_handles_cycle179_lifecycle`)
- `Abi/REVIEW-abi-cycle-179.md` — this document
