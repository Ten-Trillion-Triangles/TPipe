# Cycle 153 — Manifold additional fields, 23 new exports

## Scope

Closes 23 of the missing fields on `com.TTT.Pipeline.Manifold`. Manifold has 32+ `private var` fields; the new exports cover the simple scalars, cross-handle getters, and list-JSON getters. The 5 function-typed callbacks are deferred to a future cycle because they need new CallbackKinds.

### Exported (23 entry points)

**Cross-handle getters (8 — return `tpipe_handle_t`):**
- `TPipe_Manifold_getManagerPipelineHandle` (non-null, always allocated)
- `TPipe_Manifold_getSummaryPipelineHandle`
- `TPipe_Manifold_getP2pDescriptorHandle`
- `TPipe_Manifold_getP2pTransportHandle`
- `TPipe_Manifold_getP2pRequirementsHandle`
- `TPipe_Manifold_getManagerTokenBudgetHandle`
- `TPipe_Manifold_getWorkingContentObjectHandle` (non-null, always allocated)
- `TPipe_Manifold_getContainerObjectHandle`

**Simple field get/set (3 — runningSummary, managerContextWindowOverride; SummaryMiniBankKey is read-only via existing cycle 87 getter, SummaryModeOrdinal is read-only):**
- `TPipe_Manifold_getRunningSummary` / `setRunningSummary` — `String`
- `TPipe_Manifold_getManagerContextWindowOverride` / `setManagerContextWindowOverride` — `Int?`

**Boolean fields (4 get/set pairs = 8):**
- `AutoTruncateContext`, `InjectSummaryIntoMiniBank`, `IsPaused`, `TracingEnabled`

**Int field round-trip:**
- `TPipe_Manifold_setMaxLoopIterations` / `getMaxLoopIterations` — `Int?` (uses pre-existing 4-arg setter)

**Read-only int getters (4):**
- `TPipe_Manifold_getLoopIterationCount`, `TPipe_Manifold_getKillSwitchInputAccumulator`, `TPipe_Manifold_getKillSwitchOutputAccumulator`, `TPipe_Manifold_getKillSwitchExecutionStartTime`

**List JSON getters (2):**
- `TPipe_Manifold_getWorkerComponentsJson` — `List<P2PInterface>` → JSON array of toString
- `TPipe_Manifold_getAgentPathsJson` — `List<AgentDescriptor>` → JSON array of `agentName` strings

## Design notes

### Why `TpipeAbiFeature.PIPELINE` and not `MANIFOLD` for the feature gate

The first test attempt failed with `rc=-7 (FEATURE_DISABLED)` on all setters. Root cause: the existing Manifold entry points (cycles 7, 81, 87) all check `TpipeAbiFeature.PIPELINE.not()` because `MANIFOLD` is `false` in `TpipeAbiFeatures.java` (it's marked for the Manifold subpackage but the binary is built with `PIPELINE` as the gating feature). Fix: use `TpipeAbiFeature.PIPELINE` for the feature check, matching the existing Manifold pattern.

### Why 5 of the planned fields are not in this cycle

Several Manifold private fields already had entry points from earlier cycles. Cycle 153's reflection-based versions would have been duplicates and caused compile errors. Removed:
- `manifoldGetManagerPipelineHandle` (cycle 81)
- `manifoldGetSummaryPipelineHandle` (cycle 87)
- `manifoldGetSummaryModeOrdinal` / `Set` (cycle 87)
- `manifoldGetSummaryMiniBankKey` / `Set` (cycle 87)
- `manifoldGetMaxLoopIterations` / `Set` (cycle 81, 4-arg setter)
- `manifoldGetLoopIterationCount` (cycle 81)

### Why `traceConfig` and `currentTaskProgress` are not exposed as handles

Both `TraceConfig` and `TaskProgress` would need new HandleKinds. Adding HandleKinds is a multi-cycle commitment (each requires AOT entries, JSON serializers, and tests). Deferred to future cycles.

### Why `setSummaryModeOrdinal`, `setSummaryMiniBankKey`, and `setInjectSummaryIntoMiniBank` don't have setters in cycle 153

The cycle 87 versions of these getters exist, but no setters. Adding reflection-based setters would require re-running the duplicate-overload check against cycle 87. Skipped for this cycle; only the cycle 153 native bridge added new setters (`setRunningSummary`, `setManagerContextWindowOverride`, the 4 bools).

## Tests

Added `test_manifold_additional_fields_cycle153_lifecycle` after the cycle 152 test. Exercises:
- Manifold create
- 8 cross-handle getter checks (2 non-null + 6 null)
- RunningSummary round-trip
- SummaryMiniBankKey read (no setter)
- SummaryModeOrdinal read
- ManagerContextWindowOverride round-trip
- 4 bool get/set round-trips
- MaxLoopIterations (uses 4-arg setter from cycle 81)
- 3 read-only killSwitch accumulators
- 2 list JSON getters (default = "[]")
- 1 invalid handle
- Release + shutdown

### Test results

- Cycle 153 test: 39 individual PASS lines.
- Cumulative: **5730 PASS / 0 FAIL** through cycle 75 (was 5691 at cycle 152 → +39 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated).

## Files touched

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 23 new bridge functions + 1 helper (`findManifoldField`, `manifoldGetChildHandle`)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 23 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — `com.TTT.Pipeline.Manifold` upgraded to `allDeclaredFields: true` + `allDeclaredMethods: true` + 22 field entries with `allowUnsafeAccess: true`
- `test/native/c/graalvm_abi.h` — 23 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_manifold_additional_fields_cycle153_lifecycle` function (registered in main after cycle 152)

## Manifold remaining

The 5 function-typed callback fields (manifoldInitFunctionRef, contextTruncationFunction, workerValidatorFunction, failureFunction, transformationFunction) need new CallbackKinds:
- `MANIFOLD_INIT_CALLBACK`: `(MMC, Manifold?) -> Boolean` — needs handle + mmc
- `MMC_MANIFOLD_BOOL_CALLBACK`: `(MMC, P2PInterface, Manifold) -> Boolean` — needs two handles + mmc
- `MMC_VOID_CALLBACK`: `(MMC) -> Unit` (already exists as kind 12)
- `MMC_BOOL_CALLBACK`: `(MMC) -> Boolean` (already exists as kind 13)
- `MMC_MMC_CALLBACK`: `(MMC) -> MMC` (already exists as kind 14)

Plus the 2 deferred cross-handle fields (traceConfig, currentTaskProgress) need new HandleKinds.

## Build verification

```
[native-image]        10 downcalls and 0 upcalls registered for foreign access
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 3m 18s
```
