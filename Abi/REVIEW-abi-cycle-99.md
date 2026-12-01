# Cycle 99 — Junction output binding handle getter

## Goal

Expose the missing 6th binding handle getter for
Junction's private `outputBinding: JunctionBinding?`
field. Cycle 94 added 5 of the 6 binding handle
getters (moderator, planner, actor, verifier,
adjuster) but missed the output binding. The C
side can now read the output binding's component
P2PInterface handle alongside the other 5.

## New symbols (1)

| symbol | returns |
|--------|---------|
| `TPipe_Junction_getOutputHandle` | tpipe_handle_t (0L if unset, alias handle otherwise) |

## Source mods

### New bridge method (Kotlin)

1 new method in `NativeBridge.kt`, right after
`junctionGetAdjusterHandle`. The implementation is
identical to the 5 cycle 94 methods — a thin wrapper
around `junctionGetBindingHandle(j, "outputBinding")`
that reads the private field via Java reflection and
returns either a 0L handle alias for the binding's
component P2PInterface (if the binding is set), or
0L (if the binding is null or the handle is invalid).

### New C entry point (Java @CEntryPoint)

1 new `@CEntryPoint` declaration in
`TPipeBootstrap.java`, mirroring the cycle 94
pattern: feature gate, try/catch, returns 0L
on any throwable.

### C header

`graalvm_abi.h` gained 1 new function declaration
+ an updated doc comment noting that cycle 99 added
the 6th binding slot.

### C test

`test_junction_binding_handles_cycle94_lifecycle`
was extended by adding `getOutputHandle` to the
two parallel arrays (names + getters) used by the
6-entry default-check loop. The 6 assertions are:

* moderator, planner, actor, verifier, adjuster,
  output — each defaults to 0L on a fresh junction.

The negative-path check (invalid handle returns 0L)
stays on `getModeratorHandle` since all 6 follow
the same invalid-handle path and one example is
sufficient.

## AOT reachability metadata

The metadata agent re-run produced an identical
output — `outputBinding` reflection is already
covered by the metadata captured for cycle 94's
5 binding handle getters (they all hit the same
private `JunctionBinding?` field pattern, so the
AOT agent captured the pattern once and the new
field name slots in).

## Test results

2589 PASS / 0 FAIL in `test_tpipe_abi`. The exit
139 (SIGSEGV) is the pre-existing teardown segfault
from cycle 34, unchanged by this cycle.

The 21 JVM-side `NativeBridgeTest` tests all pass.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for
   the full list of function-typed setters that are
   still blocked.
2. **Junction phase-level data** —
   `phaseOrder: MutableList<JunctionWorkflowPhase>`,
   `phaseResults: MutableList<JunctionWorkflowPhaseResult>`,
   `discussionDecision: DiscussionDecision` are the
   next natural targets inside workflowState.
3. **JunctionBinding data class fields** — the
   `kind: JunctionBindingKind` enum, `roleName: String`,
   and `weight: Double` of each binding are not
   yet directly readable from C.
4. **Continue audit** — every cycle still turns up
   small sets of unused accessors.

## ABI symbol count

Before cycle 99: 990 TPipe_* function symbols.
After cycle 99:  991 TPipe_* function symbols
(990 + 1 new export).
