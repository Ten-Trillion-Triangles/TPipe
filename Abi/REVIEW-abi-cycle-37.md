# Cycle 37 — P2P recursive methods (non-callback)

## Goal

Ship the `P2PInterface` recursive mutators that don't need the
suspend-callback bridge. Two contracts land here:

1. `enablePipeTimeoutRecursive(applyRecursively, duration, autoRetry, retryLimit)`
   — drills through every leaf pipe in a container and calls
   `Pipe.enablePipeTimeout(...)` on each. Non-suspend, no callback.
2. `setConverseRoleRecursive(role)` — only `Pipeline` overrides this
   in the base hierarchy. Non-suspend, no callback.

The recursive callback variants (`setStreamingCallbackRecursive`,
`enableStallDetectorRecursive` w/ `StallCallback`, `abortRecursive`)
remain blocked on the suspend-callback bridge and ship in a later
cycle.

## New symbols (10)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Pipe_enablePipeTimeoutRecursive` | `pipeEnablePipeTimeoutRecursive` | `Pipe.enablePipeTimeoutRecursive(...)` |
| `TPipe_Pipeline_enablePipeTimeoutRecursive` | `pipelineEnablePipeTimeoutRecursive` | `Pipeline.enablePipeTimeoutRecursive(...)` |
| `TPipe_Manifold_enablePipeTimeoutRecursive` | `manifoldEnablePipeTimeoutRecursive` | `Manifold.enablePipeTimeoutRecursive(...)` |
| `TPipe_Junction_enablePipeTimeoutRecursive` | `junctionEnablePipeTimeoutRecursive` | `Junction.enablePipeTimeoutRecursive(...)` |
| `TPipe_DistributionGrid_enablePipeTimeoutRecursive` | `distributionGridEnablePipeTimeoutRecursive` | `DistributionGrid.enablePipeTimeoutRecursive(...)` |
| `TPipe_Connector_enablePipeTimeoutRecursive` | `connectorEnablePipeTimeoutRecursive` | `Connector.enablePipeTimeoutRecursive(...)` |
| `TPipe_MultiConnector_enablePipeTimeoutRecursive` | `multiConnectorEnablePipeTimeoutRecursive` | `MultiConnector.enablePipeTimeoutRecursive(...)` |
| `TPipe_Splitter_enablePipeTimeoutRecursive` | `splitterEnablePipeTimeoutRecursive` | `Splitter.enablePipeTimeoutRecursive(...)` |
| `TPipe_PumpStation_enablePipeTimeoutRecursive` | `pumpStationEnablePipeTimeoutRecursive` | `PumpStation.enablePipeTimeoutRecursive(...)` |
| `TPipe_Pipeline_setConverseRoleRecursive` | `pipelineSetConverseRoleRecursive` | `Pipeline.setConverseRoleRecursive(role)` |

## Source mods

None. All access is via the public `P2PInterface` methods on each
container type. The `P2PInterface.enablePipeTimeoutRecursive` and
`Pipeline.setConverseRoleRecursive` are public (declared in
`P2PInterface.kt:184` and `Pipeline.kt:479` respectively), so no
reflection is needed.

## Findings during implementation

1. **9 container types override `enablePipeTimeoutRecursive`.** The
   base `P2PInterface` default is a no-op; each container
   (Pipeline, Manifold, Junction, DistributionGrid, Connector,
   MultiConnector, Splitter, PumpStation) overrides it to drill
   through its children and call `Pipe.enablePipeTimeout(...)` on
   every leaf. Pipe itself has an override that delegates to its
   `containerPtr` (so calling it on a Pipe nested in a container
   still propagates). One symbol per container type. Each
   delegates to a shared private helper
   (`callEnablePipeTimeoutRecursive<T : P2PInterface>`) that handles
   the int→bool translation and the try/catch around
   `setLastError(t)`.

2. **Only `Pipeline` overrides `setConverseRoleRecursive`.** The
   `P2PInterface` default at `P2PInterface.kt:207` is a no-op.
   `Pipeline.kt:479` is the only override in the codebase. So this
   is a single-symbol cycle addition. The ordinal is mapped to
   `com.TTT.Context.ConverseRole.entries[ordinal]`; out-of-range
   ordinals return `-5` (INVALID_ARGUMENT).

3. **No `setPipeSettingsRecursively` symbol in this cycle.**
   `PipeSettings` is a 50+-field data class without `@Serializable`,
   and adding it would require `@Serializable` on the enums it
   references (`ProviderName`, `PromptMode`, `PipeRole`,
   `ContextWindowSettings`) plus extensive reachability metadata.
   That scope is reserved for a later cycle. The non-recursive
   `applyPipeSettings(settings: PipeSettings)` on Pipe remains
   Kotlin-only for now.

## Test results

```
[p2p recursive methods cycle 37]
  PASS  TPipe_init(g_thread, NULL)                         rc=0
  PASS  pipe                                               value=10415673649922048
  PASS  TPipe_Pipe_setEnablePipeTimeout(g_thread, pipe, 0) rc=0
  PASS  TPipe_Pipe_enablePipeTimeoutRecursive(g_thread, pipe, 1, 60000, 0, 3) rc=0
  PASS  TPipe_Pipe_enablePipeTimeoutRecursive              after recursive enable
  PASS  child1                                             value=10415673649922049
  PASS  child2                                             value=10415673649922050
  PASS  pl                                                 value=10416773161549827
  PASS  TPipe_Pipeline_add(g_thread, pl, child1)           rc=0
  PASS  TPipe_Pipeline_add(g_thread, pl, child2)           rc=0
  PASS  TPipe_Pipe_setEnablePipeTimeout(g_thread, child1, 0) rc=0
  PASS  TPipe_Pipe_setEnablePipeTimeout(g_thread, child2, 0) rc=0
  PASS  TPipe_Pipeline_enablePipeTimeoutRecursive(g_thread, pl, 1, 90000, 0, 5) rc=0
  PASS  TPipe_Pipeline_enablePipeTimeoutRecursive          on pipeline children
  PASS  TPipe_Pipeline_setConverseRoleRecursive(g_thread, pl, 1) rc=0
  PASS  TPipe_Pipeline_setConverseRoleRecursive (ordinal=1) rc=0
  PASS  TPipe_Pipeline_setConverseRoleRecursive(g_thread, pl, 999) rc=-5
  PASS  TPipe_Pipeline_setConverseRoleRecursive(g_thread, pl, -1) rc=-5
  PASS  mf / jn / dg / cn / mc / sp / ps                    all 7 container handles
  PASS  TPipe_Manifold_enablePipeTimeoutRecursive(g_thread, mf, ...) rc=0
  PASS  TPipe_Junction_enablePipeTimeoutRecursive(g_thread, jn, ...) rc=0
  PASS  TPipe_DistributionGrid_enablePipeTimeoutRecursive(g_thread, dg, ...) rc=0
  PASS  TPipe_Connector_enablePipeTimeoutRecursive(g_thread, cn, ...) rc=0
  PASS  TPipe_MultiConnector_enablePipeTimeoutRecursive(g_thread, mc, ...) rc=0
  PASS  TPipe_Splitter_enablePipeTimeoutRecursive(g_thread, sp, ...) rc=0
  PASS  TPipe_PumpStation_enablePipeTimeoutRecursive(g_thread, ps, ...) rc=0
  PASS  enablePipeTimeoutRecursive on 7 container types    rc=0 (empty containers)
  PASS  TPipe_Pipe_enablePipeTimeoutRecursive(g_thread, 0xdeadbeefL, ...) rc=-2
```

**Full suite:** 984 PASS / 0 FAIL. The pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still truncates
the test log before the "Pass: 984 Fail: 0" summary line — same
Ktor-on-shutdown crash documented in `REVIEW-abi-cycle-34.md`.

## ABI symbol count

Before cycle 37: 500 TPipe_* exports.
After cycle 37:  510 TPipe_* exports (500 + 10 new).
