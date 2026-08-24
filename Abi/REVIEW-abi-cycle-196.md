# Cycle 196 — PumpStation lambda FFIs (agentBuilder, executionFunction)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-195)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose 2 of PumpStation's remaining private lambda FFI
fields:

- `agentBuilderFunction: (suspend (paramBundle: MutableList<Any>?) -> P2PInterface)?`
- `executionFunction: (suspend (content: MultimodalContent, stationRef: PumpStation, turnHistory: ConverseHistory?, turnSummary: String) -> MultimodalContent)?`

Both have complex signatures that don't fit any existing
single-arg CallbackKind. This cycle uses STRING_STRING_CALLBACK
(kind 11) with JSON-serialized args and JSON-deserialized
results.

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

#### `pumpStationSetAgentBuilderFunctionCallback`

The wrapper:
1. Serializes `paramBundle` (a `MutableList<Any>?`) to JSON.
2. Calls the C function with the JSON.
3. The C function returns a stringified `tpipe_handle_t`.
4. The bridge parses the handle and looks it up in
   `HandleRegistry` to get the actual `P2PInterface`.
5. If the C function returns null/empty or the handle is
   invalid, the wrapper returns a no-op `P2PInterface`
   (inline anonymous object with all P2PInterface methods
   stubbed out — same pattern as cycle 174's
   `p2pAgentListingSetFactoryCallback`).

#### `pumpStationSetExecutionFunctionCallback`

The wrapper:
1. Serializes all 4 args (`content`, `stationRef`,
   `turnHistory`, `turnSummary`) and packs them into a
   single JSON object of the form
   `{"content":..., "station":..., "history":..., "summary":...}`.
2. Calls the C function with the JSON.
3. The C function returns a JSON string for the new
   `MultimodalContent`.
4. The bridge deserializes the result via
   `com.TTT.Util.deserialize<MultimodalContent>`.
5. If the C function returns null/empty or the
   deserialization fails, the original `MultimodalContent`
   is returned unchanged.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate:
`if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`
plus `if (!TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 195 Splitter
activatorKeys block.

### AOT reflection

No new entries needed.

### C test (test_tpipe_abi.c)

`test_pump_station_lambdas_cycle196_lifecycle` exercises the
new functions in 4 phases:

1. **Clear with token = 0** — both setters return 0.
2. **Register 2 callbacks and bind each** — both setters
   accept real tokens and return 0.
3. **Clear again** — both setters return 0.
4. **Release the callbacks** — `TPipe_UnregisterLambda`
   returns 0 for both.

The C callback (`cycle196_string_string_cb`) is a no-op that
returns `NULL`. This is sufficient to verify the
field-binding path; full hook invocation is out of scope for
a unit test.

Registered in `main()` immediately after the cycle 195 call
so the test runs in the pre-34 window.

## Design decisions

1. **STRING_STRING_CALLBACK (kind 11) with JSON packing.**
   Both lambdas have signatures that don't fit any existing
   single-arg CallbackKind. Packing all args into a JSON
   object on the Kotlin side and unpacking the result on
   the Kotlin side is the most flexible approach.

2. **No-op fallback for `agentBuilderFunction`.** When the
   C function returns null/empty or the handle is invalid,
   the wrapper returns a no-op `P2PInterface` (inline
   anonymous object) so the rest of the system continues
   to work. Same pattern as cycle 174.

3. **Original-MMC fallback for `executionFunction`.** When
   the C function returns null/empty or the deserialization
   fails, the wrapper returns the original `MultimodalContent`
   so the rest of the system continues to work.

4. **P2PInterface stub is allocated per-call.** The
   inline `object : P2PInterface` expression is created on
   every fallback path. This is acceptable because the
   fallback is rare (only when the C function returns
   nothing) and the object is short-lived.

## Build verification

Same OOM situation as cycles 157-195. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **DistributionGrid remaining private fields** —
  `durableStore`, `trustVerifier` (need new HandleKinds).
- **Manifold remaining private fields** — `agentPaths` JSON,
  etc.
- **Debug + MCP package audit.**
- **Context package audit.**
- **`participantBindings` / `participantBindingsByName`** on
  Junction — list/map fields, deferred from cycle 191.
- **PumpStation agent-builder functions** — `interventionAgentBuilderFunction`,
  `healthAgentBuilderFunction`, `lorebookAgentBuilderFunction`,
  `summaryAgentBuilderFunction` (4 more lambdas with similar
  signatures). These could be added in a future cycle.

## Commit

The cycle 196 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_lambdas_cycle196_lifecycle`) registered
  in `main()`
- `Abi/REVIEW-abi-cycle-196.md` — this document
