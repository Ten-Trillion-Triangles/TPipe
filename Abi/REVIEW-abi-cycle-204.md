# Cycle 204 — FailureAnalysis per-field accessors

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-203)
**Branch:** `work/abi-modern`
**Net exports:** +12 C entry points

---

## Goal

Expose the 6 fields of `com.TTT.Debug.FailureAnalysis`
individually via the C ABI. Previously the only way to
access a FailureAnalysis from C was via
`pipelineGetFailureAnalysis` / `manifoldGetFailureAnalysis`,
which returns the entire object as one JSON string. This
cycle adds per-field accessors so the C side can pull
individual fields without parsing the full JSON.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions:

- 2 private helpers (`pipelineFaField`, `manifoldFaField`).
- 12 public wrappers (6 per container type).

The helpers:
1. Resolve the handle to the underlying `Pipeline` /
   `Manifold` instance.
2. Call `getFailureAnalysis()` to get the
   `FailureAnalysis?` (may be null).
3. If null, return the string `"null"`.
4. Otherwise, return the JSON for the requested field via
   `com.TTT.Util.serialize`. The complex types
   (`TraceEvent?`, `ContextWindow?`) are serialized
   recursively; nullable types return `"null"` when the
   underlying value is null.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

12 new declarations after the cycle 203 Junction participant
binding setter block.

### AOT reflection

No new entries needed:
- `com.TTT.Debug.FailureAnalysis` is reachable through the
  existing `pipelineGetFailureAnalysis` / `manifoldGetFailureAnalysis`
  path. The data class itself is `@Serializable` and the
  fields are public `val`s, so the serializer can access
  them without additional AOT entries.

### C test (test_tpipe_abi.c)

`test_failure_analysis_per_field_cycle204_lifecycle` exercises
the new functions in 2 phases:

1. **All 12 accessors return "null" on a fresh Pipeline/Manifold**
   — the default `getFailureAnalysis()` returns null, so all
   per-field accessors should also return `"null"`.
2. **Invalid handle returns -2**.

Registered in `main()` immediately after the cycle 203 call
so the test runs in the pre-34 window.

## Design decisions

1. **JSON output, not typed C output.** All 12 accessors
   return JSON strings. The C side can deserialize via any
   JSON library. This is consistent with the existing
   `pipelineGetFailureAnalysis` / `manifoldGetFailureAnalysis`
   pattern.

2. **Null handling.** When `getFailureAnalysis()` returns
   null, the per-field accessors return the string `"null"`.
   When the field itself is nullable (e.g. `failurePoint`),
   the per-field accessors also return `"null"`. This gives
   the C side a consistent way to detect "no value".

3. **Field-name-driven helper.** The 12 public wrappers are
   1-line delegations to a private helper that takes a
   `field` string. This reduces code duplication.

4. **No new HandleKind.** `FailureAnalysis` doesn't need a
   new HandleKind because the accessors operate on the
   existing `Pipeline` / `Manifold` handles.

## Build verification

Same OOM situation as cycles 157-203. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **More PumpStation private fields** —
  `prePruneTransform`, `extraPrePruneTransforms`,
  `compactionRolledBackFunction`, `pipeSettings`,
  `compactionBackups`. Deferred from cycle 194.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters. Since the fields are
  `val`, setters would require either reflection-based
  mutation or making them `var`. Deferred.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.

## Commit

The cycle 204 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12 new
  bridge functions + 2 new helpers
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_failure_analysis_per_field_cycle204_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-204.md` — this document
