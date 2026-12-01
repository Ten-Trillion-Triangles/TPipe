# Cycle 98 — Junction workflowState field getters

## Goal

Expose 13 read-only accessors for the Junction's private
`workflowState: JunctionWorkflowState` data class. The C
side can now inspect the live workflow execution state
(current cycle, completion flags, per-phase text caches,
and the round log) without round-tripping through JSON
or rerunning the workflow.

## New symbols (13)

| symbol | returns |
|--------|---------|
| `TPipe_Junction_getWorkflowStateCurrentCycle` | int (Int) |
| `TPipe_Junction_getWorkflowStateMaxCycles` | int (Int) |
| `TPipe_Junction_getWorkflowStateCompleted` | int (0/1) |
| `TPipe_Junction_getWorkflowStateHandoffOnly` | int (0/1) |
| `TPipe_Junction_getWorkflowStateRepeatRequested` | int (0/1) |
| `TPipe_Junction_getWorkflowStateVerificationPassed` | int (0/1) |
| `TPipe_Junction_getWorkflowStatePlanText` | string (size query + copy) |
| `TPipe_Junction_getWorkflowStateVoteText` | string (size query + copy) |
| `TPipe_Junction_getWorkflowStateActText` | string (size query + copy) |
| `TPipe_Junction_getWorkflowStateVerifyText` | string (size query + copy) |
| `TPipe_Junction_getWorkflowStateAdjustText` | string (size query + copy) |
| `TPipe_Junction_getWorkflowStateOutputText` | string (size query + copy) |
| `TPipe_Junction_getWorkflowStateRoundLogJson` | string (JSON array of strings) |

The bool-as-int convention follows cycles 79 and 82.

## Source mods

### New bridge methods (Kotlin)

13 new methods in `NativeBridge.kt`, all routed through
`junctionGetWorkflowState(handle)` which reads the private
field once via Java reflection (`getDeclaredField("workflowState")`
+ `setAccessible(true)`) and returns the
`JunctionWorkflowState` instance. Each individual getter
accesses the matching data class field directly (no
reflection on the inner data class — the data class
property accessors are already part of the AOT
reachability metadata because the rest of the Junction
code uses them directly via `workflowState.currentCycle`,
`workflowState.completed`, etc.).

The 12 string-returning accessors use the standard
`copyStringOut` helper (NULL bufferSize returns the
required size; otherwise copy up to `bufferSize.read()`
bytes and write back the actual length).

The `roundLogJson` accessor hand-rolls a JSON array
serialization because `roundLog: MutableList<String>`
is not annotated `@Serializable` and the field is
private. The hand-rolled path escapes `\\` and `\"`
in each string before emitting `"$s"`, joined by
commas inside `[...]`. Empty list emits `[]` directly
to avoid building a single-element array.

### Skipped fields

The data class has two more fields that this cycle
deliberately did not expose:

* `recipe: JunctionWorkflowRecipe` — already exposed
  via `getWorkflowRecipeOrdinal` / `setWorkflowRecipe`
  (cycle 14).
* `phaseOrder: MutableList<JunctionWorkflowPhase>` —
  derived from `recipe.phases()`; not yet a C symbol
  but a future cycle can expose `phaseOrderJson`.
* `phaseResults: MutableList<JunctionWorkflowPhaseResult>`
  — a list of nested data class instances with
  `passed`, `repeatRequested`, `text`, `instructions`,
  `notes`, `phase`, `cycleNumber`, `actorName`,
  `bindingRole`, `tags`. Worth a dedicated cycle.
* `discussionDecision: DiscussionDecision` — a
  DiscussionDecision is itself a complex data class
  with nested maps and a DiscussionStateVote array.
  Same comment.

### New C entry points (Java @CEntryPoint)

13 new `@CEntryPoint` declarations in
`TPipeBootstrap.java`, following the standard
`readOutBuf` + `writeOutResult` helper pattern with
explicit `bufferSize.isNull()` guard for the 7
string-out entry points and direct int return for
the 6 scalar entry points.

### C header

`graalvm_abi.h` gained 13 new function declarations +
a doc comment block describing the field semantics.

### C test

`test_asymmetric_getters_cycle95_lifecycle` was
extended with 13 checks for the new workflowState
getters, covering all 6 scalar defaults
(currentCycle=0, maxCycles=3, completed=0,
handoffOnly=0, repeatRequested=0,
verificationPassed=1) and all 7 string/JSON defaults
(planText, voteText, actText, verifyText, adjustText,
outputText = ""; roundLogJson = "[]").

### JVM bridge test

`NativeBridgeTest.kt` gained a new test
(`Junction workflowState fields are reachable through
Java reflection for native-image`) that touches
`Junction::class.getDeclaredField("workflowState")`
and reads all 13 fields. This is the JVM-side
exercise the AOT tracing agent needs to register
the new reflection patterns.

### AOT reachability metadata

The `tpipeAbiReachabilityMetadata` agent re-run
captured the new `Junction.workflowState` field
name. The diff also incidentally re-added two
fields that were missing from a previous metadata
pass — `MultiConnector.executionMode` and
`Splitter.splitterCompleted` — so the cycle 83
private-field reflection paths are now properly
registered too.

## Pre-existing test bug fix (incidental)

The JVM test for the Splitter runtime state (added
in cycle 83) had a latent bug:

```kotlin
val cp = splitterCls.getDeclaredField("completedPipelines")
    .apply { isAccessible = true; get(s) }   // apply returns the Field, not the value
(cp as java.util.concurrent.atomic.AtomicInteger).get()  // ClassCastException
```

`apply` always returns the receiver (the Field
object), not the result of its block. The test
had been silently broken since cycle 83. Fixed
by splitting the field acquisition and the value
extraction into separate statements. Now the JVM
test suite is 21/21 passing (was 20/21).

## Test results

2588 PASS / 0 FAIL in `test_tpipe_abi`. The exit
139 (SIGSEGV) is the pre-existing teardown segfault
from cycle 34, unchanged by this cycle.

The 21 JVM-side `NativeBridgeTest` tests now all
pass (was 20/21 because of the Splitter test bug
above).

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
3. **Continue audit** — every cycle still turns up
   small sets of unused accessors.

## ABI symbol count

Before cycle 98: 977 TPipe_* function symbols.
After cycle 98:  990 TPipe_* function symbols
(977 + 13 new exports).
