# Cycle 195 — Splitter activatorKeys JSON dump

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-194)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose Splitter's private `activatorKeys` map
(`MutableMap<Any, ActivatorValue>`) via the C ABI. This map
is used internally to start up and activate any pipelines
that are connected to the splitter, but was not previously
observable from the C side.

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `splitterGetActivatorKeyCount` — returns the map size.
- `splitterGetActivatorKeysJson` — serializes each key to
  a JSON-safe string and returns a JSON array.

The keys are serialized individually via
`com.TTT.Util.serialize(key)`. Most keys are `String` so
this is straightforward; for non-String keys the serializer
will use the key's `@Serializable` shape.

`ActivatorValue` is a `private data class` and not exposed.
The C side gets the keys (which is what's typically useful
for diagnostic purposes) but not the values.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 194 PumpStation block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Splitter` already has
  `allDeclaredFields: true` from prior cycles.

### C test (test_tpipe_abi.c)

`test_splitter_activator_keys_cycle195_lifecycle` exercises
the new functions in 3 phases:

1. **Count defaults to 0** — verify the empty-map default.
2. **JSON output is a valid empty array** — verify the JSON
   starts with `[`.
3. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 194 call
so the test runs in the pre-34 window.

## Design decisions

1. **Keys only, not values.** `ActivatorValue` is `private`.
   The C side gets the keys (which is the more useful piece
   for diagnostic / hot-reload tooling) but not the values.
   Adding the values would require making `ActivatorValue`
   public and exposing 2 more fields × N entries, which is
   out of scope for this cycle.

2. **JSON serialization, not cross-handle.** Map keys are
   rarely used as cross-handle targets. JSON is the most
   flexible wire format for the C side.

3. **`@Suppress("UNCHECKED_CAST")` is safe** because the
   field is declared `MutableMap<Any, ActivatorValue>` in
   `Splitter.kt` line 313.

## Build verification

Same OOM situation as cycles 157-194. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **PumpStation lambda FFIs** — `agentBuilderFunction` and
  `executionFunction` (cycle 196). Both have complex
  signatures involving `MutableList<Any>?` and
  `ConverseHistory?` which need new CallbackKinds or JSON
  packing.
- **DistributionGrid remaining private fields** —
  `durableStore`, `trustVerifier` (need new HandleKinds).
- **Manifold remaining private fields** — `agentPaths` JSON,
  `manifoldId`, etc.
- **Debug + MCP package audit.**
- **Context package audit.**
- **`participantBindings` / `participantBindingsByName`** on
  Junction — list/map fields, deferred from cycle 191.

## Commit

The cycle 195 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_splitter_activator_keys_cycle195_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-195.md` — this document
