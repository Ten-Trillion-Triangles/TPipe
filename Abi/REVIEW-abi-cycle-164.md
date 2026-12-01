# Cycle 164 — Manifold currentTaskProgress cross-handle getter

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-163)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point (1 cross-handle getter)

---

## Goal

Close the deferred `currentTaskProgress` field on `com.TTT.Pipeline.Manifold`
(deferred from cycle 153).

`currentTaskProgress: TaskProgress` is `private var` (line 399 in
Manifold.kt). The TaskProgress class is a simple data class with 4
fields (taskDescription, nextTaskInstructions, taskProgressStatus,
isTaskComplete).

Cycle 153 added the HandleKind `TRACING_CONFIG` for a similar
private `traceConfig` field on Manifold. Cycle 164 follows the
same pattern: add a new HandleKind `MANIFOLD_TASK_PROGRESS` and
expose the field as a cross-handle getter.

## Implementation

### New HandleKind (HandleTypes.kt)

Added `MANIFOLD_TASK_PROGRESS` enum value.

### Kotlin bridge (NativeBridge.kt)

One new bridge function added in a new cycle-164 section:

- `manifoldGetCurrentTaskProgressHandle` — cross-handle getter

The bridge uses `getDeclaredField` + `setAccessible(true)` to
access the `private var` field. The field is non-null
(default-constructed TaskProgress), so the bridge always returns
a valid handle (or -6 on registry failure).

`HandleRegistry.findByTarget` is used to preserve handle identity
across multiple calls. Same pattern as the cycle 159
JunctionBinding getters.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

One new static method:

- `TPipe_Manifold_getCurrentTaskProgressHandle`

### C header (graalvm_abi.h)

One new declaration.

### AOT reflection (reachability-metadata.json)

Added one new entry:

- `com.TTT.Pipeline.TaskProgress` (`allDeclaredFields: true`, `allDeclaredMethods: true`)

This ensures the TaskProgress class is reachable for the
HandleRegistry allocation and the future per-field accessors.

### C test (test_tpipe_abi.c)

`test_manifold_current_task_progress_cycle164_lifecycle` exercises
the new function in 3 phases:

1. **Default** — a fresh Manifold has a non-null
   currentTaskProgress, so the getter returns a valid handle.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.
3. **Identity preservation** — calling the getter twice returns
   the same handle (proving the `findByTarget` identity
   preservation works).

## Design decisions

1. **Same pattern as cycle 156's traceConfig.** Manifold has two
   private cross-handle fields (traceConfig, currentTaskProgress).
   Both use the same getter pattern: cross-handle getter returns
   a handle, no per-field accessors. The C side can hold the
   handle for identity tracking.

2. **Did not add per-field accessors for TaskProgress.** The
   standard TPipe_*_get*Json pattern would work, but requires
   4 more bridge functions + 4 more @CEntryPoint wrappers + 4
   more C declarations. The current cycle is minimal: just the
   cross-handle getter. Per-field accessors can be added in a
   future cycle if needed.

3. **Did not add a JSON getter for the whole TaskProgress.**
   Same reasoning as above. The cross-handle getter is the
   minimum useful surface.

## Build verification

Same OOM situation as cycles 157-163. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **TaskProgress per-field accessors** — taskDescription,
  nextTaskInstructions, taskProgressStatus (strings), isTaskComplete
  (bool). Would follow the standard JSON round-trip pattern.
- **TraceConfig per-field accessors** — same pattern, TraceConfig
  has fields like enabled, exporterType, exporterConfigJson, etc.
- **P2PAgentListing.factory** — see cycle 163 deferred
- **PumpStation.revealWhen** — see cycle 162 deferred
- **KillSwitch interface lambdas** — see cycle 161 deferred
- **JunctionBinding setters** — see cycle 159 deferred
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 164 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new bridge
  function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_manifold_current_task_progress_cycle164_lifecycle`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` —
  1 new AOT entry (TaskProgress)
- `Abi/REVIEW-abi-cycle-164.md` — this document
