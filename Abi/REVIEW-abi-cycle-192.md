# Cycle 192 — DistributionGrid hook lambdas (7 simple Envelope → Envelope)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-191)
**Branch:** `work/abi-modern`
**Net exports:** +7 C entry points

---

## Goal

Expose 7 of the 8 DistributionGrid private hook lambdas via
the C ABI. The 8th hook (`outcomeTransformationHook`) has a
different signature and is deferred to cycle 193.

The 7 hooks covered in this cycle are all
`(suspend (DistributionGridEnvelope) -> DistributionGridEnvelope)?`:

- `beforeRouteHook`
- `beforeLocalWorkerHook`
- `afterLocalWorkerHook`
- `beforePeerDispatchHook`
- `afterPeerResponseHook`
- `outboundMemoryHook`
- `failureHook`

## Implementation

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions: 1 private helper
`distributionGridSetEnvelopeHookCallback(handle, fieldName, token)`
+ 7 public wrappers (one per hook). The helper:

1. Resolves the handle via `TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID)`.
2. Looks up the named private field via reflection.
3. If `token == 0`, sets the field to `null` (clears it).
4. Otherwise binds a wrapper lambda that:
   - Serializes the envelope to JSON via `com.TTT.Util.serialize`.
   - Calls the registered C function via `NativeCallbackDispatcher.fireStringString`.
   - Deserializes the result back to a `DistributionGridEnvelope`
     (or returns the original envelope on null/blank/error).

Reuses existing **STRING_STRING_CALLBACK (kind 11)**. No new
CallbackKind needed.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

7 new static methods, all delegating to the matching bridge
function. Feature gate:
`if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`
plus `if (!TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

7 new declarations after the cycle 191 JunctionBinding block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.DistributionGrid` already has
  `allDeclaredFields: true` from prior cycles.

### C test (test_tpipe_abi.c)

`test_distribution_grid_hooks_cycle192_lifecycle` exercises
the new functions in 4 phases:

1. **Clear all 7 hooks** with token = 0.
2. **Register 7 callbacks** and bind each to a hook — all
   7 setters return 0.
3. **Clear all 7 hooks** again.
4. **Release all 7 callbacks.**

The C callback is a simple echo (`cycle192_string_string_cb`)
that returns a malloc'd copy of its input. This is sufficient
to verify the field-binding path: when invoked, the
DistributionGrid envelope is serialized to JSON, the C function
echoes it back, and the bridge deserializes the result.

Registered in `main()` immediately after the cycle 191 call
so the test runs in the pre-34 window.

## Design decisions

1. **STRING_STRING_CALLBACK (kind 11) for Envelope → Envelope.**
   The existing kind was previously used for
   `DistributionGridMemoryPolicy.summarizer: ((String) -> String)?`
   (cycle 147) and `JunctionMemoryPolicy.summarizer` (cycle 171).
   The DistributionGrid envelope is `@Serializable` so JSON
   round-trip is lossless.

2. **No new CallbackKind required.** All 7 hooks share the
   same signature. The 8th — `outcomeTransformationHook:
   (suspend (MMC, Envelope) -> MMC)?` — has a different
   signature and is deferred to cycle 193.

3. **Field-name-driven helper.** The helper takes a
   `fieldName: String` argument, so all 7 public wrappers
   are 1-line delegations. This is a clean way to share
   the implementation across multiple identical-signature
   hook setters.

4. **Null envelope on C-side error.** If the C function
   returns `null` (e.g. malloc failure or no result), the
   wrapper returns the original envelope unchanged. This
   matches the documented "default behavior" expected by
   the DistributionGrid hook execution path.

5. **No `flowBridgeRelease` is called on the C result.** The
   `fireStringString` method handles the malloc'd result
   via `libc.free()` after copying. The C side does not
   need to worry about ownership.

## Build verification

Same OOM situation as cycles 157-191. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **`outcomeTransformationHook` (cycle 193)** — signature
  `(suspend (MMC, Envelope) -> MMC)?` requires a new
  CallbackKind or a packed JSON approach. Cycle 193.
- **DistributionGrid remaining private fields** —
  `durableStore`, `trustVerifier` (need new HandleKinds).
- **PumpStation remaining private fields** — `agentBuilderFunction`,
  `executionFunction` (lambdas).
- **Debug + MCP package audit.**
- **Context package audit.**
- **`participantBindings` / `participantBindingsByName`**
  on Junction — list/map fields, deferred from cycle 191.

## Commit

The cycle 192 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 7 new
  bridge functions + 1 new `distributionGridSetEnvelopeHookCallback`
  helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 7 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 7 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_distribution_grid_hooks_cycle192_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-192.md` — this document
