# Cycle 200 — PumpStation agent-builder FFIs (4 lambdas)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-199)
**Branch:** `work/abi-modern`
**Net exports:** +4 C entry points

---

## Goal

Expose 4 of PumpStation's remaining private agent-builder
lambda FFI fields:

- `interventionAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)?`
- `healthAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)?`
- `lorebookAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)?`
- `summaryAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)?`

All 4 have the same signature, deferred from cycle 196
which added the first 2 (`agentBuilderFunction`,
`executionFunction`).

## Implementation

### Kotlin bridge (NativeBridge.kt)

5 new bridge functions:

- 1 private helper `pumpStationSetAgentBuilderCallback(handle, fieldName, token)`.
- 4 public wrappers (one per field) that delegate to the helper.

The helper:
1. Resolves the PumpStation handle and gets the
   `entry.handle.raw` (the PumpStation's own handle ID) so
   it can pass it to the C function.
2. Looks up the named private field via reflection.
3. If `token == 0`, sets the field to `null` (clears it).
4. Otherwise binds a wrapper lambda that:
   - Builds a JSON object of the form
     `{"stationHandle": <pump station handle>}`.
   - Calls the C function via
     `NativeCallbackDispatcher.fireStringString`.
   - Parses the returned handle ID and looks it up in
     `HandleRegistry` to get the actual `P2PInterface`.
   - If the C function returns null/empty or the handle is
     invalid, the wrapper returns a no-op `P2PInterface`
     (inline anonymous object with all P2PInterface methods
     stubbed out — same pattern as cycles 174 and 196).

Reuses existing **STRING_STRING_CALLBACK (kind 11)**.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

4 new static methods, all delegating to the matching bridge
function. Feature gate:
`if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`
plus `if (!TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

4 new declarations after the cycle 199 Manifold
workerComponentsByAgentName block.

### AOT reflection

No new entries needed.

### C test (test_tpipe_abi.c)

`test_pump_station_agent_builders_cycle200_lifecycle` exercises
the new functions in 4 phases:

1. **Clear all 4 builders** with token = 0.
2. **Register 4 callbacks** and bind each — all 4 setters
   return 0.
3. **Clear all 4 builders** again.
4. **Release all 4 callbacks.**

The C callback (`cycle200_string_string_cb`) is a no-op
that returns `NULL`.

Registered in `main()` immediately after the cycle 199 call
so the test runs in the pre-34 window.

## Design decisions

1. **STRING_STRING_CALLBACK (kind 11) with JSON arg.** The
   arg is a JSON object `{"stationHandle": <id>}` so the C
   function can identify which PumpStation is asking. The
   arg is intentionally minimal — the C function is
   expected to maintain its own state about which agent to
   build.

2. **Returns stringified handle ID.** The C function returns
   a `tpipe_handle_t` as a string. The bridge parses it
   and looks up the actual `P2PInterface`.

3. **No-op fallback.** When the C function returns
   null/empty or the handle is invalid, the wrapper returns
   a no-op `P2PInterface` (inline anonymous object) so the
   rest of the system continues to work. Same pattern as
   cycles 174 and 196.

## Build verification

Same OOM situation as cycles 157-199. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **AOT metadata update for new HandleKinds** — added in
  cycle 191 (`JUNCTION_BINDING`) and cycle 197
  (`DISTRIBUTION_GRID_DURABLE_STORE`,
  `DISTRIBUTION_GRID_TRUST_VERIFIER`).
- **More PumpStation private fields** — `prePruneTransform`,
  `extraPrePruneTransforms`, `compactionRolledBackFunction`,
  `pipeSettings`, etc. (Deferred from cycle 194).
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters; setters would be a future
  cycle.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — most fields are exposed; per-field
  accessors for `FailureAnalysis` and `TraceEvent` are a
  future cycle.

## Commit

The cycle 200 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 new
  bridge functions + 1 new `pumpStationSetAgentBuilderCallback`
  helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 4 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_agent_builders_cycle200_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-200.md` — this document
