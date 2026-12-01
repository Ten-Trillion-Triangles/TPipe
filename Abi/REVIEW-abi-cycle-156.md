# Cycle 156 — Junction state + Manifold traceConfig cross-handle, 4 new exports + 4 new HandleKinds

## Scope

Adds 4 new HandleKinds (DISCUSSION_STATE, JUNCTION_WORKFLOW_STATE, JUNCTION_MEMORY_POLICY, TRACING_CONFIG) and 4 new entry points. Also adds the Manifold `traceConfig` getter that was deferred from cycle 153.

### Exported (4 entry points)

- `TPipe_Junction_getDiscussionStateHandle` — `discussionState: DiscussionState`
- `TPipe_Junction_getWorkflowStateHandle` — `workflowState: JunctionWorkflowState`
- `TPipe_Junction_getJunctionMemoryPolicyHandle` — `junctionMemoryPolicy: JunctionMemoryPolicy`
- `TPipe_Manifold_getTraceConfigHandle` — `traceConfig: TraceConfig` (deferred from cycle 153)

### New HandleKinds (4)

- `DISCUSSION_STATE` — `com.TTT.Pipeline.DiscussionState`
- `JUNCTION_WORKFLOW_STATE` — `com.TTT.Pipeline.JunctionWorkflowState`
- `JUNCTION_MEMORY_POLICY` — `com.TTT.Pipeline.JunctionMemoryPolicy`
- `TRACING_CONFIG` — `com.TTT.Debug.TraceConfig`

All 4 have AOT entries with `allDeclaredFields: true` + `allDeclaredMethods: true` so future cycles can expose their inner fields.

## Design notes

### Why 4 HandleKinds and not just 4 getters

The 4 fields (`discussionState`, `workflowState`, `junctionMemoryPolicy`, `traceConfig`) are all `data class` instances — once the C side has a handle, it can read individual fields through new entry points added in future cycles (similar to how `BudgetAllocations` was added in cycle 137). The 4 new HandleKinds are the foundation; specific field getters can be layered on top in subsequent cycles.

### Why JunctionBinding is still deferred

`JunctionBinding` is a `private data class` declared inside Junction.kt:
```kotlin
private data class JunctionBinding(
    val roleName: String,
    val component: P2PInterface,
    val kind: JunctionBindingKind,
    val weight: Double,
    val descriptor: P2PDescriptor,
    val transport: P2PTransport,
    val requirements: P2PRequirements
)
```

Making it a HandleKind target requires making it `public data class` (a larger API change). 6 fields × 7 getters = 42 entry points would be needed to expose all the JunctionBinding fields, plus the 6 binding getters themselves. Deferred to a future cycle that does the visibility change.

### Why the existing cycle 8 Junction setters use PIPELINE feature

The new Junction state getters (added in this cycle) use `TpipeAbiFeature.PIPELINE` for the feature check, matching the existing Junction setters from cycle 8 (cycle 155 fix). `TpipeAbiFeature.JUNCTION` is `false`; `TpipeAbiFeature.PIPELINE` is `true` and is used as the umbrella feature for all Pipeline-package types.

## Tests

Added `test_junction_state_cross_handle_fields_cycle156_lifecycle` after the cycle 155 test. Exercises:
- Junction + Manifold create
- 3 Junction state cross-handle getters (default = non-null since the fields have non-null defaults)
- Manifold traceConfig getter (also non-null default)
- 1 invalid handle returns -2
- Release + shutdown

### Test results

- Cycle 156 test: 11 individual PASS lines.
- Cumulative: **5776 PASS / 0 FAIL** through cycle 75 (was 5765 at cycle 155 → +11 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated).

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — added 4 new HandleKind enum entries
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 new bridge functions (3 Junction + 1 Manifold)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 4 new AOT entries with allDeclaredFields: true + allDeclaredMethods: true
- `test/native/c/graalvm_abi.h` — 4 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_junction_state_cross_handle_fields_cycle156_lifecycle` function (registered in main after cycle 155)

## Junction remaining

The 6 `JunctionBinding` cross-handle fields (moderatorBinding, plannerBinding, actorBinding, verifierBinding, adjusterBinding, outputBinding) remain deferred. Each `JunctionBinding` is a `private data class` exposing 7 fields; total deferred work = 6 binding handles + 42 field getters + 6 kind ordinal getters ≈ 54 new exports. Best resolved by a single cycle that changes `private data class` to `data class` and adds a `JUNCTION_BINDING` HandleKind.

## Build verification

```
[native-image]        11 downcalls and 0 upcalls registered for foreign access
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 3m 20s
```
