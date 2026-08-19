# Cycle 81 — Manifold TaskProgress field accessors

## Goal

Expose the four scalar fields on the
[com.TTT.Pipeline.TaskProgress] nested data class that's held by
the Manifold's private `currentTaskProgress` slot. The fields are
`taskDescription`, `nextTaskInstructions`, `taskProgressStatus`,
`isTaskComplete`. They drive the manager loop's progress
reporting and are a natural part of the Manifold's observable
state, but the C ABI was missing them.

## New symbols (8)

| symbol | purpose |
|--------|---------|
| `TPipe_Manifold_getTaskDescription` | round-trip with set |
| `TPipe_Manifold_setTaskDescription` | |
| `TPipe_Manifold_getNextTaskInstructions` | round-trip with set |
| `TPipe_Manifold_setNextTaskInstructions` | |
| `TPipe_Manifold_getTaskProgressStatus` | round-trip with set |
| `TPipe_Manifold_setTaskProgressStatus` | |
| `TPipe_Manifold_getIsTaskComplete` | 0/1 |
| `TPipe_Manifold_setIsTaskComplete` | setter |

## Source mods

### New bridge methods (Kotlin)

8 new methods in `NativeBridge.kt`. The private
`currentTaskProgress` field on Manifold is reached via Java
reflection (`Manifold::class.java.getDeclaredField("currentTaskProgress")`).
Once the TaskProgress instance is in hand, the four scalar
fields are accessed by direct property access (`tp.taskDescription = ...`)
because TaskProgress is a regular `data class` with public
`var` fields — no further reflection needed.

A new private helper `manifoldGetTaskProgress(m: Manifold)`:
`TaskProgress` is a top-level class in the `com.TTT.Pipeline`
package and is reachable without metadata once the agent has
captured the `currentTaskProgress` field on `Manifold`.

### AOT fix: register `currentTaskProgress`

Added a JVM test that touches the private `currentTaskProgress`
field on a freshly-built `Manifold`, then writes and reads all
four TaskProgress fields. Without this test the native-image
tracing agent does not record the field metadata, and the .so
returns -1 with "no such field: currentTaskProgress" on the
first call.

### New C entry points (Java @CEntryPoint)

8 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The
three string-out params follow the same `int[] sizeHolder +
byte[] bytes + copyBytesToCBuffer` pattern that the cycle 79/80
entry points use.

### C header

`graalvm_abi.h` gained 8 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_manifold_task_progress_cycle81_lifecycle` covering:

* `taskDescription` default + round-trip
* `nextTaskInstructions` default + round-trip
* `taskProgressStatus` default + round-trip
* `isTaskComplete` default + round-trip + reset
* 3 negative-path tests with `0xdeadbeefL` handle

## Test results

2306 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 82 will likely target Junction's
   `DiscussionState` (topic, currentRound, consensusThreshold,
   consensusReached, finalDecision, moderatorNotes) which are
   similarly nested in the Junction's `discussionState` slot.
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (see cycle 80 review).

## ABI symbol count

Before cycle 81: 892 TPipe_* function symbols.
After cycle 81:  900 TPipe_* function symbols (892 + 8 new
exports).
