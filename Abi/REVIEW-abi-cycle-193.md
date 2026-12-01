# Cycle 193 — DistributionGrid outcomeTransformationHook

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-192)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point

---

## Goal

Expose the 8th (and final) DistributionGrid hook lambda:

- `outcomeTransformationHook: (suspend (MultimodalContent, DistributionGridEnvelope) -> MultimodalContent)?`

This hook has a different signature from the 7 simple
Envelope → Envelope hooks covered in cycle 192. It takes
two arguments: a `MultimodalContent` and a
`DistributionGridEnvelope`, and returns a new
`MultimodalContent`.

## Implementation

### Kotlin bridge (NativeBridge.kt)

1 new bridge function: `distributionGridSetOutcomeTransformationHookCallback`.

Approach: pack both args into a single JSON object of the
form

```json
{"content": <MMC JSON>, "envelope": <Envelope JSON>}
```

and reuse **STRING_STRING_CALLBACK (kind 11)**. The C function
returns a JSON string for the new `MultimodalContent`, which
the bridge deserializes via `com.TTT.Util.deserialize<MultimodalContent>`.

If the C function returns `null`/`""` or the deserialization
fails, the original `MultimodalContent` is returned unchanged.

### Java @CEntryPoint wrapper (TPipeBootstrap.java)

1 new static method, delegating to the bridge function.
Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`
plus `if (!TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

1 new declaration after the cycle 192 hook-setter block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.DistributionGrid` already has
  `allDeclaredFields: true` from prior cycles.

### C test (test_tpipe_abi.c)

`test_outcome_transformation_hook_cycle193_lifecycle` exercises
the new function in 4 phases:

1. **Clear with token = 0** — setter returns 0.
2. **Register a callback and bind** — verifies
   `TPipe_RegisterLambda` issues a non-zero token, and the
   setter returns 0.
3. **Clear again** — setter returns 0.
4. **Release the callback** — verifies `TPipe_UnregisterLambda`
   returns 0.

The C callback (`cycle193_string_string_cb`) returns a
constant empty `MultimodalContent` JSON. The bridge then
deserializes this back to a `MultimodalContent` instance. The
test only verifies the field-binding path; it does not
actually invoke the hook (that would require a full
DistributionGrid execution cycle, which is out of scope
for a unit test).

Registered in `main()` immediately after the cycle 192 call
so the test runs in the pre-34 window.

## Design decisions

1. **JSON packing, not a new CallbackKind.** The 2-arg
   signature `(MMC, Envelope) -> MMC` could have been
   supported by introducing a new CallbackKind. Instead,
   this cycle packs both args into a single JSON object
   and reuses STRING_STRING_CALLBACK. This avoids adding
   a new CallbackKind (which would require a new
   downcall registration in the AOT metadata, a new fire
   method, and a new entry in `CallbackRegistry`).

2. **Manual JSON concatenation.** The arg JSON is built via
   `string interpolation` rather than a `Map<String, Any>`
   because the C side receives a string. The
   `com.TTT.Util.serialize` method is used for both inner
   objects to ensure correct kotlinx.serialization output.

3. **Empty-content fallback on C-side failure.** If the
   C function returns `null`/`""` (e.g. malloc failure or
   the user explicitly returns NULL), the bridge returns
   the original `MultimodalContent` unchanged. This matches
   the "no transformation" semantic expected by the
   DistributionGrid execution path.

## Build verification

Same OOM situation as cycles 157-192. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **DistributionGrid remaining private fields** —
  `durableStore`, `trustVerifier` (need new HandleKinds).
- **PumpStation remaining private fields** — `agentBuilderFunction`,
  `executionFunction` (lambdas).
- **Debug + MCP package audit.**
- **Context package audit.**
- **`participantBindings` / `participantBindingsByName`**
  on Junction — list/map fields, deferred from cycle 191.
- **Splitter activatorKeys** (private `MutableMap<Any, ActivatorValue>`).

## Commit

The cycle 193 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new
  bridge function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_outcome_transformation_hook_cycle193_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-193.md` — this document
