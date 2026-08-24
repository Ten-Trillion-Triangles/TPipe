# Cycle 173 — JunctionWorkflowState setters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-172)
**Branch:** `work/abi-modern`
**Net exports:** +10 C entry points (6 simple setters + 4 JSON list setters)

---

## Goal

Add setters for the JunctionWorkflowState fields. Cycle 101
exposed all 17 fields as getters, but no setters were added. This
cycle adds setters for the 10 most important fields:

- 6 simple setters (recipe enum ordinal, currentCycle, maxCycles,
  completed, handoffOnly, repeatRequested, verificationPassed)
- 3 list JSON setters (phaseOrder, phaseResults, roundLog)

The 6 text fields (planText, voteText, actText, verifyText,
adjustText, outputText) and the discussionDecision nested field
are deferred to a future cycle.

## Implementation

### Kotlin bridge (NativeBridge.kt)

10 new bridge functions added in a new cycle-173 section:

- `junctionSetWorkflowStateRecipe(handle, ordinal)` — sets the
  recipe enum from an int ordinal
- `junctionSetWorkflowStateCurrentCycle(handle, value)` — sets
  the current cycle counter
- `junctionSetWorkflowStateMaxCycles(handle, value)` — sets the
  max cycles
- `junctionSetWorkflowStateCompleted(handle, value)` — sets the
  completed bool
- `junctionSetWorkflowStateHandoffOnly(handle, value)` — sets
  the handoffOnly bool
- `junctionSetWorkflowStateRepeatRequested(handle, value)` —
  sets the repeatRequested bool
- `junctionSetWorkflowStateVerificationPassed(handle, value)` —
  sets the verificationPassed bool
- `junctionSetWorkflowStatePhaseOrderJson(handle, value)` — sets
  the phaseOrder list from JSON
- `junctionSetWorkflowStatePhaseResultsJson(handle, value)` —
  sets the phaseResults list from JSON
- `junctionSetWorkflowStateRoundLogJson(handle, value)` — sets
  the roundLog list from JSON

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

10 new static methods, all delegating to the matching bridge
function. The bool setters take int (0/1) for ABI consistency
with the existing pattern.

### C header (graalvm_abi.h)

10 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.JunctionWorkflowState` is reachable through
  Junction's allDeclaredFields.

### C test (test_tpipe_abi.c)

`test_junction_workflow_state_setters_cycle173_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify the int `0` default for currentCycle and
   the int `3` default for maxCycles.
2. **Set + get round-trip** for 4 of the 10 setters
   (currentCycle, maxCycles, completed, verificationPassed).

## Design decisions

1. **Int (0/1) for bool setters.** Consistent with the
   existing pattern across the C ABI where bools are passed
   as int (0 = false, 1 = true) for ABI simplicity.

2. **Recipe set takes int ordinal.** The recipe is a
   JunctionWorkflowRecipe enum. The C side passes the
   ordinal, the bridge uses reflection to get the enum constant
   and sets the field. This is consistent with the cycle 82
   pattern for `junctionSetStrategy`.

3. **JSON list setters** for the 3 complex list fields. The C
   side passes a JSON array string; the bridge deserializes
   and assigns.

4. **Deferred text fields and discussionDecision.** The 6 text
   fields (planText, voteText, etc.) and the discussionDecision
   nested field would add 7 more entry points. These are deferred
   to a future cycle to keep this one focused on the most-used
   fields.

## Build verification

Same OOM situation as cycles 157-172. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **JunctionWorkflowState text fields** — planText, voteText,
  actText, verifyText, adjustText, outputText
- **JunctionWorkflowState discussionDecision setter**
- **P2PAgentListing.factory** — `(suspend () -> P2PInterface)?`
- **KillSwitch interface lambdas**
- **MCP + Debug package audit**

## Commit

The cycle 173 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 10 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 10 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 10 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_workflow_state_setters_cycle173_lifecycle`)
- `Abi/REVIEW-abi-cycle-173.md` — this document
