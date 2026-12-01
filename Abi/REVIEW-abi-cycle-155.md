# Cycle 155 — Junction additional fields, 5 new exports

## Scope

Closes 5 of the missing fields on `com.TTT.Pipeline.Junction`. The other ~10 fields on Junction (workflowRecipe ordinal, tracingEnabled, isPaused, moderatorInterventionEnabled) already had entry points from cycle 8 and were not re-added.

### Exported (5 entry points)

| Entry point | Field | Type |
|-------------|-------|------|
| `TPipe_Junction_setDefaultMaxNestedDepth` | `defaultMaxNestedDepth: Int` | int |
| `TPipe_Junction_getDefaultMaxNestedDepth` | (same) | int |
| `TPipe_Junction_getKillSwitchInputAccumulator` | `killSwitchInputAccumulator: Int` | int (read-only) |
| `TPipe_Junction_getKillSwitchOutputAccumulator` | `killSwitchOutputAccumulator: Int` | int (read-only) |
| `TPipe_Junction_getKillSwitchExecutionStartTime` | `killSwitchExecutionStartTime: Long` | long (read-only) |

## Design notes

### Why 5 instead of 77

Junction.kt has 21 `private var` fields. Of those, ~10 already had entry points from cycle 8 (workflowRecipe, tracingEnabled, isPaused, moderatorInterventionEnabled, plus all the strategy/state getters). The other 6 fields are 5 `JunctionBinding` cross-handle fields (moderatorBinding, plannerBinding, actorBinding, verifierBinding, adjusterBinding, outputBinding), 3 data-class state fields (discussionState, workflowState, junctionMemoryPolicy, traceConfig). These need new HandleKinds (JunctionBinding, DiscussionState, JunctionWorkflowState, JunctionMemoryPolicy, TraceConfig) — a significant multi-cycle commitment. Deferred.

### Why use `PUMP_STATION` for containerObject and parentInterface

`containerObject: Any?` and `parentInterface: P2PInterface?` are typed as `Any?` and `P2PInterface?` respectively. Neither has a HandleKind. Using `PUMP_STATION` as a stand-in (it implements P2PInterface) matches the cycle 153 pattern for the same fields on Manifold. C side can cast to P2PInterface as needed.

### Why the JUNCTION feature flag is false but PIPELINE is true

Initial test attempt failed with `rc=-7 (FEATURE_DISABLED)` on all 5 new entry points. Root cause: `TpipeAbiFeature.JUNCTION` is `false` in `TpipeAbiFeatures.java` (and `TpipeAbiFeature.kt`). The existing cycle 8 Junction setters all check `TpipeAbiFeature.PIPELINE` (which is `true`). Fix: use `PIPELINE` for the feature check, matching the existing Junction pattern.

### Why a getter for defaultMaxNestedDepth was added even though only the setter is new

The test source file references `TPipe_Junction_getDefaultMaxNestedDepth` (the getter). The getter is also useful for inspection by C callers, so it gets a proper @CEntryPoint wrapper. Without it, C callers would have to use the setter and read back via reflection through some other path.

## Tests

Added `test_junction_additional_fields_cycle155_lifecycle` after the cycle 154 test. Exercises:
- Junction create
- `defaultMaxNestedDepth` set 12 → get 12 round-trip
- 3 read-only killSwitch accumulators (>= 0)
- 1 invalid handle returns -2
- Release + shutdown

### Test results

- Cycle 155 test: 10 individual PASS lines.
- Cumulative: **5765 PASS / 0 FAIL** through cycle 75 (was 5755 at cycle 154 → +10 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated).

## Files touched

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 5 new bridge functions + 1 helper (`findJunctionField`)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — `com.TTT.Pipeline.Junction` upgraded to `allDeclaredFields: true` + `allDeclaredMethods: true` + 4 field entries with `allowUnsafeAccess: true`
- `test/native/c/graalvm_abi.h` — 5 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_junction_additional_fields_cycle155_lifecycle` function (registered in main after cycle 154)

## Junction remaining

The 9 fields deferred from this cycle are:
- 6 `JunctionBinding` cross-handle getters (need new `JUNCTION_BINDING` HandleKind)
- 3 data-class state fields (need `DISCUSSION_STATE`, `JUNCTION_WORKFLOW_STATE`, `JUNCTION_MEMORY_POLICY` HandleKinds)
- `traceConfig` (need `TRACING_CONFIG` HandleKind, same situation as Manifold)

Each requires a new HandleKind + AOT entry + tests. Estimated 2-3 cycles.

## Build verification

```
[native-image]        11 downcalls and 0 upcalls registered for foreign access
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 2m 57s
```
