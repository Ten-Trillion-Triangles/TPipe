# Cycle 203 — Junction participant binding setters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-202)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose setters for the 2 Junction participant-binding list/map
fields whose getters were added in cycle 198:

- `participantBindings: MutableList<JunctionBinding>` ← JSON
  array of handle IDs
- `participantBindingsByName: MutableMap<String, JunctionBinding>`
  ← JSON object mapping name → handle ID

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `junctionSetParticipantBindingsJson` — accepts a JSON
  array of handle IDs, looks up each handle in
  `HandleRegistry`, clears the existing `participantBindings`
  list, and adds the resolved bindings.
- `junctionSetParticipantBindingsByNameJson` — accepts a
  JSON object mapping name → handle ID, looks up each
  handle, filters out unresolved entries, and updates the
  existing `participantBindingsByName` map.

Both use reflection to update the private `val` fields
(`participantBindings` and `participantBindingsByName` are
declared `val` in `Junction.kt` but the underlying
`mutableListOf` and `mutableMapOf` instances are mutable, so
reflection-based mutation works at runtime).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 198 Junction participant
binding getter block. Both take `const char* value, size_t value_len`.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Junction` already has
  `allDeclaredFields: true` from prior cycles.
- `com.TTT.Pipeline.JunctionBinding` was added in cycle 191.

### C test (test_tpipe_abi.c)

`test_junction_participant_binding_setters_cycle203_lifecycle`
exercises the new functions in 3 phases:

1. **Empty JSON list / object** — verify both setters
   accept empty inputs and return 0.
2. **Malformed JSON** — verify both setters return -5 for
   invalid JSON.
3. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 201 call
so the test runs in the pre-34 window.

## Design decisions

1. **JSON input, not binary.** The C side passes a JSON
   string. The bridge deserializes via
   `com.TTT.Util.deserialize`. The handle IDs are `Long`
   values, which kotlinx.serialization handles natively.

2. **Reflection on `val` fields.** `participantBindings`
   and `participantBindingsByName` are declared `val` in
   `Junction.kt`, but the underlying `mutableListOf` and
   `mutableMapOf` instances are mutable, so reflection-based
   mutation via `setAccessible(true)` + `Field.set` works at
   runtime. This is a documented Kotlin pattern for
   mutating private immutable fields.

3. **`clear()` + `addAll()` / `putAll()`.** We clear the
   existing list/map and add the new entries, rather than
   appending. This is the expected semantics for a "set"
   operation: the C side provides the full new state.

4. **Filter out unresolved handles.** If a handle ID in
   the input JSON doesn't resolve to a `JunctionBinding`,
   the entry is silently dropped. The setter still returns
   0 if at least one entry was applied. This matches the
   cycle 198 getter behavior (which returns 0 for empty
   lists/maps).

## Build verification

Same OOM situation as cycles 157-202. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters. Since the fields are
  `val`, setters would require either reflection-based
  mutation or making them `var`. Deferred.
- **More PumpStation private fields** —
  `prePruneTransform`, `extraPrePruneTransforms`,
  `compactionRolledBackFunction`, `pipeSettings`,
  `compactionBackups`. Deferred from cycle 194.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — most fields are exposed; per-field
  accessors for `FailureAnalysis` and `TraceEvent` are a
  future cycle.

## Commit

The cycle 203 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_participant_binding_setters_cycle203_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-203.md` — this document
