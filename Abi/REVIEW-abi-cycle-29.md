# Cycle 29 — Manifold read-only bindings

## Goal

Ship the Manifold binding accessors: the worker/manager pipeline
surface, parent-interface access, container-object access, and the
loop iteration counter. All read-only — the matching setters remain
the Kotlin DSL builder methods which the C ABI cannot invoke (they
take suspend function-typed parameters).

## New symbols (11)

| C symbol | Returns | Source |
|----------|---------|--------|
| `TPipe_Manifold_workersHaveOverflowProtection` | 0/1 | `Manifold.workersHaveOverflowProtection()` |
| `TPipe_Manifold_getWorkersWithoutOverflowProtection` | JSON `[…]` | `Manifold.getWorkersWithoutOverflowProtection()` |
| `TPipe_Manifold_getWorkerNames` | JSON `[…]` | reflection on `workerComponentsByAgentName` |
| `TPipe_Manifold_getPipelinesFromInterfaceJson` | JSON `[…]` | `Manifold.getPipelinesFromInterface()` |
| `TPipe_Manifold_getManagerPipelineHandle` | handle (Pipeline) | `Manifold.getManagerPipeline()` |
| `TPipe_Manifold_getWorkerPipelineHandlesJson` | JSON `[handle, …]` | `Manifold.getWorkerPipelines()` (Pipeline only) |
| `TPipe_Manifold_getWorkerComponentHandlesJson` | JSON `[handle, …]` | `Manifold.getWorkerComponents()` (any P2PInterface) |
| `TPipe_Manifold_getContainerObjectJson` | JSON / -2 | `Manifold.getContainerObject()` |
| `TPipe_Manifold_getParentP2PInterfaceHandle` | handle (P2PInterface) / 0L | `Manifold.getParentP2PInterface()` |
| `TPipe_Manifold_getLoopIterationCount` | Int | reflection on `loopIterationCount` |
| `TPipe_Manifold_getId` | String (UUID) | reflection on `manifoldId` |

## Source mods

None. All access via existing public methods or reflection on private
fields of the Manifold class.

## Findings during implementation

1. **Worker handles as JSON arrays.** `getWorkerPipelineHandlesJson` and
   `getWorkerComponentHandlesJson` return JSON arrays of handle raw
   values (e.g. `[1234, 5678, 9012]`) rather than a TPipe_*_array
   structure. The C ABI does not have a generic "handle array" type;
   the JSON approach is the simplest way to return a variable-length
   list of handles. The C side parses the JSON and calls
   `TPipe_<T>_release` on each one.

2. **`getContainerObjectJson` returns -2 on a fresh Manifold.** The
   `containerObject` field defaults to null. Once set via the Kotlin
   DSL builder (`setContainerObject`), the bridge serializes the
   object via `com.TTT.Util.serialize` (kotlinx-serialization), falling
   back to the toString wrapped in a JSON string.

3. **`workerComponentsByAgentName` type.** The map is
   `Map<String, P2PInterface>`, not `Map<String, *>`. The bridge
   explicitly types the cast to keep the reflection type-safe.

## Test results

**Cycle 29 isolated**: 22 / 22 PASS

**Full suite, with pcp_thread_pool enabled**: 786 / 786 PASS
(was 764 / 764 before cycle 29; +22 from cycle 29)

## Exported-symbol count

- Cycle 28: 395 TPipe_* symbols
- Cycle 29: 406 TPipe_* symbols (+11)

## Next (cycle 30)

Per the cycle 28 plan, cycle 30 is the same pattern applied to
Junction and DistributionGrid. Expected ~20 symbols.

Junction read-only getters:
- `getBindingsJson` — JSON of the moderatorBinding + participants
- `getModeratorBindingJson` — wraps the moderator's descriptor/transport/requirements
- `getParticipantBindingsJson` — JSON array of participant names
- `getWorkflowRecipe` — Discussion / PlanExecute / etc.
- `getWorkflowStateJson` — current workflow state
- `getDiscussionStateJson` — current discussion state
- `getId` — UUID
- `getParentP2PInterfaceHandle` — handle
- `getTracingEnabled` — bool

DistributionGrid read-only getters:
- `getBindingsJson` — JSON of router + worker
- `getRouterBindingJson` / `getWorkerBindingJson`
- `getDiscoveryMode` — enum ordinal
- `getMaxHops` — int
- `getRpcTimeoutMillis` — long
- `getMaxSessionDurationSeconds` — int
- `getRegistryMetadataJson`
- `getTrustVerifierClassName` — string
- `getRoutingPolicyJson`
- `getMemoryPolicyJson`
- `getId`
- `getParentP2PInterfaceHandle`
