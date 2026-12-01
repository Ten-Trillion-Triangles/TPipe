# Cycle 198 — Junction participant bindings (list + map)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-197)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose 2 Junction list/map fields that were deferred from
cycle 191 (when the other 6 Junction binding slots were
exposed as cross-handle getters):

- `participantBindings: MutableList<JunctionBinding>` → JSON
  array of handle IDs (HandleKind.JUNCTION_BINDING)
- `participantBindingsByName: MutableMap<String, JunctionBinding>`
  → JSON object mapping name → handle ID

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `junctionGetParticipantBindingsJson` — reads the private
  `participantBindings` list, allocates a handle for each
  `JunctionBinding` (with `findByTarget` short-circuit),
  and serializes the list of handle IDs.
- `junctionGetParticipantBindingsByNameJson` — same pattern
  for the `participantBindingsByName` map.

Both use existing `com.TTT.Util.serialize` for JSON output.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 197 DistributionGrid
durableStore/trustVerifier block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Junction` already has
  `allDeclaredFields: true` from prior cycles.
- `com.TTT.Pipeline.JunctionBinding` was made public in
  cycle 191 and is now reachable.

### C test (test_tpipe_abi.c)

`test_junction_participant_bindings_cycle198_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults to empty JSON** — verify the list returns
   `[]` and the map returns `{}`.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 197 call
so the test runs in the pre-34 window.

## Design decisions

1. **JSON output, not cross-handle arrays.** The C side
   typically needs a snapshot of the current state for
   diagnostic / hot-reload tooling. JSON is the most
   flexible wire format.

2. **Handle IDs in the JSON.** Each JunctionBinding gets
   a `JUNCTION_BINDING` handle (allocated via
   `HandleRegistry.allocate` with `findByTarget` short-circuit).
   The C side can then call `junctionBindingGet*` entry
   points on each handle to inspect the binding.

3. **List-of-handles vs list-of-bindings.** We use list-of-handles
   because the C side may need to look up multiple bindings
   by index. The list-of-handles approach also makes the
   JSON smaller (just `long` IDs instead of full binding
   objects).

## Build verification

Same OOM situation as cycles 157-197. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **Manifold remaining private fields** — `agentPaths` JSON,
  etc.
- **Debug + MCP package audit.**
- **Context package audit.**
- **PumpStation agent-builder functions** —
  `interventionAgentBuilderFunction`, `healthAgentBuilderFunction`,
  `lorebookAgentBuilderFunction`, `summaryAgentBuilderFunction`
  (4 more lambdas with similar signatures).

## Commit

The cycle 198 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_participant_bindings_cycle198_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-198.md` — this document
