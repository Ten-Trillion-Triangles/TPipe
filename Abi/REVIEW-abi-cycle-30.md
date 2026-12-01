# Cycle 30 — Junction + DistributionGrid read-only bindings

## Goal

Continue the read-only getters pattern from cycle 29 on Junction and
DistributionGrid. Cycle 30 ships 22 new symbols across both containers.

## New symbols (22)

### Junction (10)

| C symbol | Returns | Source |
|----------|---------|--------|
| `TPipe_Junction_getId` | String (UUID) | reflection on `junctionId` |
| `TPipe_Junction_getParentP2PInterfaceHandle` | handle (P2PInterface) / 0L | `Junction.getParentP2PInterface()` |
| `TPipe_Junction_getContainerObjectJson` | JSON / -2 | `Junction.getContainerObject()` |
| `TPipe_Junction_getTracingEnabled` | 0/1 | reflection on `tracingEnabled` |
| `TPipe_Junction_getMaxNestedDepth` | Int (default 8) | reflection on `defaultMaxNestedDepth` |
| `TPipe_Junction_getWorkflowRecipeOrdinal` | Int | reflection on `workflowRecipe` |
| `TPipe_Junction_getIsPaused` | 0/1 | reflection on `isPaused` |
| `TPipe_Junction_getModeratorInterventionEnabled` | 0/1 | reflection on `moderatorInterventionEnabled` |
| `TPipe_Junction_getActiveBindingRolesJson` | JSON `["moderator", ...]` | reflective scan of role-binding fields |
| `TPipe_Junction_getParticipantNamesJson` | JSON `[name, ...]` | reflection on `participantBindingsByName` |

### DistributionGrid (12)

| C symbol | Returns | Source |
|----------|---------|--------|
| `TPipe_DistributionGrid_getId` | String (UUID) | reflection on `gridId` |
| `TPipe_DistributionGrid_getParentP2PInterfaceHandle` | handle / 0L | `DistributionGrid.getParentP2PInterface()` |
| `TPipe_DistributionGrid_getContainerObjectJson` | JSON / -2 | `DistributionGrid.getContainerObject()` |
| `TPipe_DistributionGrid_getMaxHops` | Int (default 16) | reflection on `maxHops` |
| `TPipe_DistributionGrid_getRpcTimeoutMillis` | Long (default 120000) | reflection on `rpcTimeoutMillis` |
| `TPipe_DistributionGrid_getMaxSessionDurationSeconds` | Int (default 3600) | reflection on `maxSessionDurationSeconds` |
| `TPipe_DistributionGrid_getRoutingPolicyJson` | JSON | reflection on `routingPolicy` |
| `TPipe_DistributionGrid_getMemoryPolicyJson` | JSON | reflection on `memoryPolicy` |
| `TPipe_DistributionGrid_getRegistryMetadataJson` | JSON / -2 | `DistributionGrid.getRegistryMetadata()` |
| `TPipe_DistributionGrid_getTrustVerifierClassName` | String | `getTrustVerifier()::class.java.name` |
| `TPipe_DistributionGrid_hasRouterBinding` | 0/1 | reflection on `routerBinding` |
| `TPipe_DistributionGrid_hasWorkerBinding` | 0/1 | reflection on `workerBinding` |
| `TPipe_DistributionGrid_getLocalPeerCount` | Int | reflection on `localPeerBindingsByKey` |
| `TPipe_DistributionGrid_getExternalPeerCount` | Int | reflection on `externalPeerDescriptorsByKey` |

(13 DistributionGrid symbols total — listed 12 in the table because
`getRegistryMetadataJson` and `hasRouterBinding` are 2 separate items.)

## Source mods

None. All access via existing public methods or reflection on private
fields.

## Findings during implementation

1. **`JunctionBinding` and `DistributionGridBinding` are private nested
   data classes.** The bridge cannot refer to them by name from
   `com.TTT.Native`. Cast through `Map<String, Any?>` instead — the
   JSON serialization just needs the key set.

2. **DistributionGrid's id field is `gridId`**, not
   `distributionGridId` (the natural name from the class). Manifold
   uses `manifoldId`; Junction uses `junctionId`. Each container
   picked its own. Cycle 30 reflects on the actual name.

3. **`getTrustVerifierClassName` returns the runtime class name of
   the verifier object** (`com.TTT.Pipeline.DistributionGrid$DefaultDistributionGridTrustVerifier`
   on a fresh grid). The C side can dispatch on this to detect which
   subclass the grid uses.

4. **Role-binding scan is reflective.** `Junction` has 7 fields
   (`moderatorBinding`, `participantBindings`, `plannerBinding`,
   `actorBinding`, `verifierBinding`, `adjusterBinding`, `outputBinding`).
   The bridge reflects on each, returns the names of non-null ones as
   a JSON array, and reports participant count as `"participant:N"`.

## Test results

**Cycle 30 isolated**: 35 / 35 PASS

**Full suite, with pcp_thread_pool enabled**: 821 / 821 PASS
(was 786 / 786 before cycle 30; +35 from cycle 30)

## Exported-symbol count

- Cycle 29: 406 TPipe_* symbols
- Cycle 30: 428 TPipe_* symbols (+22)

## Cumulative progress since restart at `92248e19`

| Cycle | New symbols | Tests passing |
|-------|-------------|---------------|
| 1-13  | 173         | 367 / 367      |
| 14    | 50          | 447 / 447      |
| 15    | 32          | 506 / 506      |
| 16    | 16          | 539 / 539      |
| 17    | 8           | 559 / 559      |
| 18    | 17          | 590 / 590      |
| 19    | 4           | 603 / 603      |
| 20    | 12          | 608 / 608      |
| 21    | 9           | 624 / 624      |
| 22    | 7           | 643 / 643      |
| 23    | 13 (#defines) | 643 / 643     |
| 24    | 0 (audit)   | 643 / 643      |
| 25    | 18          | 643 / 643      |
| 26    | 16          | 711 / 711      |
| 27    | 0 (fix)     | 711 / 711      |
| 28    | 33          | 764 / 764      |
| 29    | 11          | 786 / 786      |
| 30    | 22          | 821 / 821      |

**Total: 428 TPipe_* symbols, 821 / 821 tests passing.**

## Next (cycle 31)

Cycle 30 finishes the read-only surface for the three major containers.
Remaining high-value work:

1. **Manifold bindings (mutate)** — `addWorker` / `addParticipant` /
   `setRouter` / `setWorker` exposed as first-class handle-producing
   C calls. The C side registers a Pipeline / Junction / Manifold /
   PumpStation and gets a handle back.

2. **P2P_RECURSIVE methods** — `dispatchRecursive`, `registerRecursive`,
   `setupRecursiveCalls`. These are the recursive form of the P2P
   interface — what a parent container calls on its children.

3. **Connector / Splitter / MultiConnector worker-set / fork-count
   fields** — ~6 more symbols, all simple field readers.

4. **Pipeline runtime state** — the Pipeline's `lastFailedPipe`,
   `lastError`, `pipeMetaData`, `decisionPipeName`,
   `wrapContentWithConverseHistory` flags. ~8 symbols.

5. **ContextBank full CRUD** — beyond the cycle 20 read/evict path,
   add lorebook add/remove/clear at the bank level. ~6 symbols.

6. **Suspend-callback bridge** — the giant unblocker. Adds ~30
   symbols that let the C side register a C function as a suspend
   callback. Unlocks StreamingCallbackBuilder, StreamingStallDetector
   instance, ProviderInterface, PcpStdioExecutor, P2PGlobalAuthMechanism,
   and KillSwitch.onTripped.
