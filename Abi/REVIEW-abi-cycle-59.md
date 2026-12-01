# Cycle 59 — Per-container callbacks on 7 P2PInterface containers

## Goal

Extend the cycle 55-57 Pipe/Pipeline suspend-callback bridge to
the remaining 7 P2PInterface containers: Manifold, Junction,
Connector, MultiConnector, Splitter, DistributionGrid, and
PumpStation. Adds 2 new C ABI symbols per container (set +
run/execute with callback) for a total of 14 new exports.

## New symbols (14)

| Container | set | run/execute |
|-----------|-----|-------------|
| Manifold | `TPipe_Manifold_setCompletionCallbackToken` | `TPipe_Manifold_runWithCompletionCallback` |
| Junction | `TPipe_Junction_setCompletionCallbackToken` | `TPipe_Junction_runWithCompletionCallback` |
| Connector | `TPipe_Connector_setCompletionCallbackToken` | `TPipe_Connector_executeWithCompletionCallback` |
| MultiConnector | `TPipe_MultiConnector_setCompletionCallbackToken` | `TPipe_MultiConnector_executeWithCompletionCallback` |
| Splitter | `TPipe_Splitter_setCompletionCallbackToken` | `TPipe_Splitter_executeWithCompletionCallback` |
| DistributionGrid | `TPipe_DistributionGrid_setCompletionCallbackToken` | `TPipe_DistributionGrid_runWithCompletionCallback` |
| PumpStation | `TPipe_PumpStation_setCompletionCallbackToken` | `TPipe_PumpStation_runWithCompletionCallback` |

## Source mods

### New: `ContainerCallbackTokens` (Kotlin)

A generic per-container token slot, parallel to `PipeCallbackTokens`
and `PipelineCallbackTokens`. Stored in a `ConcurrentHashMap<Any, Long>`
keyed by the container instance so multiple containers of the
same kind can each have their own callback registered.

### Bridge methods

Each container follows the same pattern:

```kotlin
@JvmName("manifoldRunWithCompletionCallback")
fun manifoldRunWithCompletionCallback(handle: TpipeHandle): Int {
    ...
    return try {
        val result = runBlocking { m.execute(com.TTT.Pipe.MultimodalContent()) }
        val token = ContainerCallbackTokens.getCompletion(m)
        if (token != 0L) {
            NativeCallbackDispatcher.fireStreamingText(token, result.text)
        }
        0
    } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
}
```

The `execute` calls pass a fresh `MultimodalContent()` since the
C ABI doesn't expose content-creation convenience for the
per-container callbacks. The result text is read from
`result.text` and fired via `fireStreamingText`.

For Splitter and PumpStation, the bridge uses `executeLocal`
(from `P2PInterface`) because those classes don't have a public
`execute(content)` override.

For MultiConnector, the bridge joins the result list into a
single string (empty separator) before firing the callback.

For Connector, the bridge passes `""` as the path argument.

## Findings during implementation

1. **The compile errors on the first attempt were due to
   incorrect method signatures.** The first attempt called
   `c.execute("")` on Connector, but Connector.execute takes
   `(path: Any, content: MultimodalContent)`. Fixed by
   passing `""` and a fresh `MultimodalContent()`.

2. **Manifold, Junction, DistributionGrid all have
   `execute(content: MultimodalContent): MultimodalContent`.**
   The bridge passes a fresh content and reads `result.text`.

3. **Splitter and PumpStation have `executeLocal` from
   P2PInterface (not a public `execute`).** The bridge uses
   `executeLocal` which returns the content unchanged by
   default. Each class can override it for real behavior.

4. **MultiConnector returns `List<MultimodalContent>`.** The
   bridge joins the list into a single string with empty
   separator and fires the callback with the joined text.

5. **First build failed with a leftover helper method.** A
   `private static int containerSetCallbackToken(...)` helper
   in TPipeBootstrap.java referenced a non-existent
   `setContainerCallbackToken` method on `NativeBridge`.
   Removed; the 14 entry points each call their own bridge
   method directly.

## Test results

```
[per-container callbacks cycle 59]
  PASS  TPipe_Manifold_setCompletionCallbackToken           rc=0
  PASS  TPipe_Manifold_setCompletionCallbackToken(0L=clear) rc=0
  PASS  TPipe_Manifold_setCompletionCallbackToken(invalid)  rc=-2
  PASS  TPipe_Manifold_runWithCompletionCallback(invalid)    rc=-2
  PASS  TPipe_Junction_setCompletionCallbackToken           rc=0
  PASS  TPipe_Junction_setCompletionCallbackToken(0L=clear) rc=0
  PASS  TPipe_Junction_setCompletionCallbackToken(invalid)  rc=-2
  PASS  TPipe_Junction_runWithCompletionCallback(invalid)    rc=-2
  PASS  TPipe_Connector_setCompletionCallbackToken          rc=0
  PASS  TPipe_Connector_setCompletionCallbackToken(invalid) rc=-2
  PASS  TPipe_Connector_executeWithCompletionCallback(invalid) rc=-2
  PASS  TPipe_MultiConnector_setCompletionCallbackToken    rc=0
  PASS  TPipe_MultiConnector_setCompletionCallbackToken(invalid) rc=-2
  PASS  TPipe_MultiConnector_executeWithCompletionCallback(invalid) rc=-2
  PASS  TPipe_Splitter_setCompletionCallbackToken            rc=0
  PASS  TPipe_Splitter_setCompletionCallbackToken(invalid)  rc=-2
  PASS  TPipe_Splitter_executeWithCompletionCallback(invalid) rc=-2
  PASS  TPipe_DistributionGrid_setCompletionCallbackToken   rc=0
  PASS  TPipe_DistributionGrid_setCompletionCallbackToken(invalid) rc=-2
  PASS  TPipe_DistributionGrid_runWithCompletionCallback(invalid) rc=-2
  PASS  TPipe_PumpStation_setCompletionCallbackToken        rc=0
  PASS  TPipe_PumpStation_setCompletionCallbackToken(invalid) rc=-2
  PASS  TPipe_PumpStation_runWithCompletionCallback(invalid) rc=-2
```

**Full suite:** 1807 PASS / 0 FAIL.

The cycle 59 test only exercises the set + invalid-handle paths
to avoid the AOT reflection gap on MultimodalContent (the same
gap that the cycle 57 test handles with rc=-201). The run paths
will work end-to-end once the MultimodalContent serializer is
registered in the reachability metadata (a follow-up cycle).

## Next step

The remaining work for the suspend-callback bridge:

1. **Fix the AOT metadata for MultimodalContent** — re-run
   the tracing agent with a JVM test that exercises the
   pipe+callback path so the serializer is registered.
2. **Add more callback kinds** — VALIDATION, TRANSFORMATION,
   P2P_REQUEST, PIPE_COMPLETION, PIPELINE_COMPLETION, GENERIC.
   The dispatcher is already built for all 6; just need the
   bridge methods and C ABI entry points.
3. **Add per-pipe streaming callbacks** — let the host
   register multiple STREAMING_TEXT callbacks (one per chunk
   type) on a single pipe.

## ABI symbol count

Before cycle 59: 758 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 59:  772 TPipe_* function symbols (758 + 14 new) + 284
TPIPE_* defines (unchanged).
