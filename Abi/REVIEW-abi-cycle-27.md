# Cycle 27 — KillSwitch @Serializable + test-suite hang fix

## Goal

Two changes that ship together:

1. Make `com.TTT.P2P.KillSwitch` round-trippable through JSON so the
   `TPipe_Pipe_setKillSwitchJson` ABI call can return `TPIPE_OK` instead of
   `-5` (INVALID_ARGUMENT).
2. Diagnose and fix the perceived "hang" between
   `test_container_p2p_interface_lifecycle` and `test_pipe_timeout_manager_lifecycle`.

## Source change

### `com.TTT.P2P.KillSwitch` — `@Serializable` + `@Transient onTripped`

```kotlin
@Serializable
data class KillSwitch(
    val inputTokenLimit: Int? = null,
    val outputTokenLimit: Int? = null,
    @Transient
    val onTripped: (KillSwitchContext) -> Nothing = { ctx -> throw KillSwitchException(ctx) }
)
```

`onTripped` is a function type — kotlinx-serialization cannot serialize
function references. `@Transient` makes the JSON wire format only carry
`inputTokenLimit` and `outputTokenLimit`. On deserialization, `onTripped`
resets to the default that throws `KillSwitchException` (the safe behaviour for
C-side callers that cannot supply a callback).

A future cycle that lands the suspend-callback bridge will add a parallel
`TPipe_Pipe_setKillSwitchWithCallback(handle, json, cb)` entry that wires
the C side's callback through to the on-tripped hook.

## Test-suite "hang" — was a buffer problem, not a hang

The full suite appeared to hang between
`TPipe_DistributionGrid_setP2pTransportJson` and
`TPipe_DistributionGrid_setP2pRequirementsJson`. The log would stop at the
"ScriptEngineManager providers.next(): … could not be instantiated" stderr
line and not produce more output.

**Root cause**: stdout was being block-buffered when redirected to a file
(default Linux libc behaviour). The native test was making slow but real
progress (the `Util.deserialize<P2PRequirements>` + reflectionBasedReconstruct
fallback path is heavy), but the ~4KB of buffered output never reached the
log before the 90s timeout fired.

**Fix** (`test/native/c/test_tpipe_abi.c`):

```c
int main(void) {
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IOLBF, 0);
    ...
}
```

After the fix the full suite completes in ~25 seconds. Re-enabling
`test_pcp_thread_pool_lifecycle` is now safe — it does not actually corrupt
`Dispatchers.Default`; it was just slow and looked hung.

## Test results

**Full suite, with pcp_thread_pool re-enabled**:

```
Pass: 711   Fail: 0
```

All 711 checks pass. The breakdown:

- 643 checks from cycles 1-25
- 29 checks from cycle 26 (PipeTimeoutManager + kill switch)
- 5 extra checks from the cycle 27 kill-switch round-trip
- 34 checks across pcp_thread_pool_lifecycle (cycle 17 + the pool/shutdown path)

## Re-enabled tests

- `test_pcp_thread_pool_lifecycle()` — re-enabled; the prior disable was a
  misdiagnosis caused by the same stdout-buffering issue. All 6 cycle-17
  PcpThreadPool checks pass.

Still disabled (real issues, not buffer-related):

- `test_context_lock_lifecycle()` — in-sequence segfault on `KeyBundle`
  constructor's function-typed field. The Ktor AtomicReferenceFieldUpdater
  add-opens from cycle 24 do not cover this. Deferred to a future cycle
  that fixes the KeyBundle AOT class-init blocker.

## Next (cycle 28+)

Per the cycle 24 audit, after cycle 26/27 close the kill switch:

1. **Suspend-callback bridge** — the largest unblocker. ~30 symbols that
   cover:
   - `StreamingCallbackBuilder` (per-pipe callback registration)
   - `StreamingStallDetector` (instance, not the static)
   - `ProviderInterface` (host-side Pipe factory)
   - `PcpStdioExecutor` (Kotlin executor stdin/stdout)
   - `P2PGlobalAuthMechanism` (host-side global auth callback)
   - `KillSwitch.onTripped` (parallel `setKillSwitchWithCallback`)

2. **P2P_RECURSIVE methods** on containers
   (Manifold/Junction/DistributionGrid) — `dispatchRecursive`,
   `registerRecursive`, `setupRecursiveCalls`.

3. **Full ContextBank CRUD** beyond the cycle 20 read path.

4. **P2P_INTERFACE handle kind** — container addWorker/addParticipant/
   setRouter/setWorker methods exposed as first-class handles.

The suspend-callback bridge is the single largest unlock. Once it ships,
most of the remaining deferred C symbols can be exported.
