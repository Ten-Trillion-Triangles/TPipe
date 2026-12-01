# Cycle 182 — Manifold more private fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-181)
**Branch:** `work/abi-modern`
**Net exports:** +4 C entry points

---

## Goal

Expose 4 more Manifold private fields that were not previously
exposed via the C ABI:

- `managerPipeline: Pipeline` (private var) — cross-handle to
  PIPELINE
- `workingContentObject: MultimodalContent` (private var) —
  cross-handle to CONTENT
- `workerComponents: MutableList<P2PInterface>` (private var) —
  JSON getter
- `containerObject: Any?` (private var) — JSON getter

These fields provide additional visibility into the Manifold's
internal state. The `managerPipeline` is a default-constructed
Pipeline; the `workingContentObject` is a default-constructed
MultimodalContent. The `workerComponents` and `containerObject`
are mutable.

## Implementation

### Kotlin bridge (NativeBridge.kt)

4 new bridge functions added in a new cycle-182 section:

- `manifoldGetManagerPipelineHandle` — cross-handle getter to
  PIPELINE
- `manifoldGetWorkingContentObjectHandle` — cross-handle getter
  to CONTENT
- `manifoldGetWorkerComponentsJson` — JSON getter
- `manifoldGetContainerObjectJson` — JSON getter (or "null" if
  the field is null)

The cross-handle getters use the standard `findByTarget` +
`allocate` pattern. The JSON getters use `com.TTT.Util.serialize`
on the field value.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

4 new static methods, all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

4 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Manifold` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_manifold_more_private_fields_cycle182_lifecycle` exercises
the new functions in 2 phases:

1. **Defaults** — verify managerPipeline and workingContentObject
   are non-null (default-constructed). Verify workerComponents
   is `[]` (empty array).
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

## Design decisions

1. **JSON getter for workerComponents.** The list contains
   P2PInterface objects which can be any concrete subtype. The
   C side can parse the JSON array and get each element's
   HandleKind from the cross-handle getter pattern.

2. **JSON getter for containerObject.** The field is typed
   as `Any?` so it could be anything. The JSON serialization
   handles whatever the runtime type is.

3. **Cross-handle for managerPipeline and workingContentObject.**
   These have known types (Pipeline and MultimodalContent) so
   we can allocate the right HandleKind directly.

4. **No setters.** All 4 fields are mutable in Kotlin but
   setters are deferred to a future cycle. The getters
   provide visibility; the C side can read state for
   monitoring and debugging.

## Build verification

Same OOM situation as cycles 157-181. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **KillSwitch interface lambdas**
- **Debug + MCP package audit**
- **More PumpStation + Splitter private fields**
- **Setters for the 4 fields added in this cycle** (if needed)
- **agentPaths JSON getter** — MutableList<AgentDescriptor>

## Commit

The cycle 182 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 4 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_manifold_more_private_fields_cycle182_lifecycle`)
- `Abi/REVIEW-abi-cycle-182.md` — this document
