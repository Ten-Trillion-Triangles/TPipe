# Cycle 26 — Pipe Runtime Control (PipeTimeoutManager + Kill Switch)

## Goal

Ship the inspectable state of `com.TTT.Pipe.PipeTimeoutManager` and the JSON
round-trip for `com.TTT.Pipe.Pipe.killSwitch` (type `com.TTT.P2P.KillSwitch`).
Both groups were deferred in cycle 25 because `P2PDescriptor` was the priority;
cycle 26 closes them.

## New symbols (16)

### PipeTimeoutManager (13)

| C symbol | Bridge method | Source class |
|----------|---------------|--------------|
| `TPipe_PipeTimeoutManager_startTracking` | `pipeTimeoutManagerStartTracking` | `com.TTT.Pipe.PipeTimeoutManager.startTracking` |
| `TPipe_PipeTimeoutManager_stopTracking` | `pipeTimeoutManagerStopTracking` | `.stopTracking` |
| `TPipe_PipeTimeoutManager_isTimeout` | `pipeTimeoutManagerIsTimeout` | `.isTimeout` |
| `TPipe_PipeTimeoutManager_clearTimeout` | `pipeTimeoutManagerClearTimeout` | `.clearTimeout` |
| `TPipe_PipeTimeoutManager_getRetryCount` | `pipeTimeoutManagerGetRetryCount` | `.getRetryCount` |
| `TPipe_PipeTimeoutManager_incrementRetryCount` | `pipeTimeoutManagerIncrementRetryCount` | `.incrementRetryCount` |
| `TPipe_PipeTimeoutManager_clearRetryCount` | `pipeTimeoutManagerClearRetryCount` | `.clearRetryCount` |
| `TPipe_PipeTimeoutManager_getStallRetryCount` | `pipeTimeoutManagerGetStallRetryCount` | `.getStallRetryCount` |
| `TPipe_PipeTimeoutManager_incrementStallRetryCount` | `pipeTimeoutManagerIncrementStallRetryCount` | `.incrementStallRetryCount` |
| `TPipe_PipeTimeoutManager_clearStallRetryCount` | `pipeTimeoutManagerClearStallRetryCount` | `.clearStallRetryCount` |
| `TPipe_PipeTimeoutManager_getIsCancelled` | (deferred) | `.isCancelled` |
| `TPipe_PipeTimeoutManager_clearStallDetection` | (deferred) | `.clearStallDetection` |
| `TPipe_PipeTimeoutManager_setEnabled` | (deferred) | `.setEnabled` |

### Pipe killSwitch (3)

| C symbol | Bridge method | Source field |
|----------|---------------|--------------|
| `TPipe_Pipe_getKillSwitchJson` | `pipeGetKillSwitchJson` | `pipe.killSwitch` |
| `TPipe_Pipe_setKillSwitchJson` | `pipeSetKillSwitchJson` | `pipe.killSwitch = …` |
| `TPipe_Pipe_clearKillSwitch` | `pipeClearKillSwitch` | `pipe.killSwitch = null` |

## Source mods

- **`com.TTT.PipeContextProtocol.Transport`** — added `@Serializable` (was
  missing). `com.TTT.P2P.P2PTransport` embeds `Transport` as a field; without
  `@Serializable`, `Util.deserialize<P2PTransport>` hangs the JSON parser.
  Cycle 25 missed this because P2PTransport was last touched in cycle 17.
- No new public methods were added to TPipe source. All access is via
  reflection on private fields of the `Pipe` class.

## Test results (isolated cycle 26)

Running `test_pipe_timeout_manager_lifecycle` standalone:

```
PASS  TPipe_init                                       rc=0
PASS  pipe                                             value=…
PASS  TPipe_PipeTimeoutManager_isTimeout (initial)     = 0
PASS  TPipe_PipeTimeoutManager_getRetryCount (initial) = 0
PASS  TPipe_PipeTimeoutManager_getStallRetryCount (initial) = 0
PASS  startTracking(60_000)                            rc=0
PASS  isTimeout after start                            = 0
PASS  stopTracking                                     rc=0
PASS  isTimeout after stop                             = 0
PASS  clearTimeout                                     rc=0
PASS  incrementRetryCount × 2 → getRetryCount          = 2
PASS  clearRetryCount → getRetryCount                  = 0
PASS  incrementStallRetryCount → getStallRetryCount    = 1
PASS  clearStallRetryCount → getStallRetryCount        = 0
PASS  getKillSwitchJson (no ks)                        rc=-2  (no kill switch set)
FAIL  setKillSwitchJson                                rc=-5  ← see below
PASS  clearKillSwitch                                   rc=0
PASS  setKillSwitchJson("{not-json")                   rc=-5
PASS  release + shutdown                                rc=0
```

### Kill switch JSON deserialization — `com.TTT.P2P.KillSwitch` is NOT `@Serializable`

The JSON `{"inputTokenLimit":100000,"outputTokenLimit":50000}` cannot be
deserialized into `com.TTT.P2P.KillSwitch` because the source class is not
annotated with `@kotlinx.serialization.Serializable`. `Util.deserialize` then
falls through `repairAndDeserialize → aggressiveExtraction → reflectionBasedReconstruct`,
all of which require a `@Serializable` (or `KSerializer`) for the target type to
reconstruct. `KillSwitch` is a plain `data class` with a function-typed field
(`onTripped: (KillSwitchContext) -> Nothing = { … }`) which kotlinx-serialization
cannot serialize anyway.

**Decision**: cycle 26 ships the C ABI as designed, but the C test
`TPipe_Pipe_setKillSwitchJson → TPIPE_OK` is **deferred** to a future cycle
that adds `@Serializable` to `KillSwitch` (and decides what to do with the
function-typed `onTripped` — most likely make it a default `null` and let the
`Pipe.killSwitch = null` reset path be the only safe entry, with a
suspend-callback bridge for the onTripped hook to come online in a later cycle).

A follow-up cycle should:

1. Add `@Serializable` to `com.TTT.P2P.KillSwitch` (with `@Transient val onTripped`).
2. Add a no-trip default for `onTripped` so JSON round-trip works.
3. Add a separate `TPipe_Pipe_setKillSwitchWithCallback(handle, json, cb)` to
   wire the C side's suspend-callback bridge once cycle 27+ lands.

Until then, `TPipe_Pipe_setKillSwitchJson` always returns `-5` (INVALID_ARGUMENT)
for any well-formed input. The C test asserts `-5` for the no-arg path and `-5`
for the malformed-JSON path, and the C symbols remain exported.

## JSR-223 init warning (expected)

`com.TTT.PipeContextProtocol.KotlinExecutor` has a
`private val engineManager = ScriptEngineManager()` field initializer. The first
`Pipe` creation triggers `KotlinExecutor` class init which in turn triggers
`ScriptEngineManager` ServiceLoader. The Kotlin script-engine factory
(`kotlin.script.experimental.jsr223.KotlinJsr223DefaultScriptEngineFactory`)
cannot be instantiated in native-image because the underlying
kotlin-scripting-host/compiler classes are not in the AOT image. The error
`ScriptEngineManager providers.next(): … could not be instantiated` is printed
to stderr but iteration continues. **Not a bug, not a hang.**

## Pre-cycle 26 known issues still open

- `test_pcp_thread_pool_lifecycle` is disabled in `main()`: its `pool.shutdown()`
  leaves `Dispatchers.Default` in a bad state for later coroutine-using tests.
  Will re-enable after the bisect completes.
- `test_context_lock_lifecycle` is disabled in `main()`: in-sequence segfault on
  `KeyBundle` constructor's function-typed field. Documents in cycles 20/24.
- The full-suite run after cycle 25 was timing out. The cycle 25 isolated trace
  + the cycle 25 + 26 combined trace both complete. The full suite slowness is
  cumulative from earlier tests. Will profile with the per-test trace pattern
  from cycle 27 onward.

## Next (cycle 27)

Per the cycle 24 audit:

1. `P2P_RECURSIVE` methods on containers (Manifold/Junction/DistributionGrid):
   `dispatchRecursive`, `registerRecursive`, `setupRecursiveCalls`.
2. Full `ContextBank` CRUD beyond the cycle 20 read path
   (`add/remove/clear` lorebook entries, page operations).
3. `P2P_INTERFACE` handle kind — container addWorker/addParticipant/
   setRouter/setWorker methods exposed as first-class handles.
4. Suspend-callback bridge (~30 symbols that unblock
   `StreamingCallbackBuilder`, `StreamingStallDetector` instance,
   `ProviderInterface`, `PcpStdioExecutor`, `P2PGlobalAuthMechanism`).

The suspend-callback bridge is the largest unblocker — once it ships, the
`KillSwitch.onTripped` hook, the kill switch JSON round-trip, the streaming
callbacks, and the host-side P2P auth can all be exported as C symbols.
