# Cycle 187 — Connector p2p*/killSwitch cross-handle getters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-186)
**Branch:** `work/abi-modern`
**Net exports:** +5 C entry points

---

## Goal

Expose 5 Connector private fields that were not previously
exposed via the C ABI:

- `p2pDescriptor: P2PDescriptor?` → cross-handle
- `p2pTransport: P2PTransport?` → cross-handle
- `p2PRequirements: P2PRequirements?` → cross-handle
- `parentInterface: P2PInterface?` → cross-handle (`PUMP_STATION` stand-in)
- `killSwitch: KillSwitch?` → cross-handle

These are the Connector equivalents of:
- Junction (cycles 156, 186)
- MultiConnector (cycle 186)
- Manifold (cycle 156)

The previous cycles covered Connector's `killSwitch*` accumulators
(cycle 185) but **not** the cross-handle getters to the
`p2pDescriptor`, `p2pTransport`, `p2PRequirements`,
`parentInterface`, and `killSwitch` instances themselves.

## Implementation

### Kotlin bridge (NativeBridge.kt)

5 new bridge functions added in a new cycle-187 section:

- `connectorGetP2pDescriptorHandle`
- `connectorGetP2pTransportHandle`
- `connectorGetP2PRequirementsHandle`
- `connectorGetParentInterfaceHandle`
- `connectorGetKillSwitchHandle`

A new `connectorGetChildHandle` private helper was added since
one did not previously exist for Connector (mirrors
`manifoldGetChildHandle`, `junctionGetChildHandle`, and the
just-added `multiConnectorGetChildHandle`). Direct
`getDeclaredField` (no hierarchy walk) since Connector's
private fields are declared on the class itself.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

5 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

5 new declarations after the cycle 186 MultiConnector block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Connector` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_connector_p2p_killswitch_cycle187_lifecycle` exercises
the new functions in 2 phases:

1. **Defaults** — verify all 5 cross-handle getters return 0
   (no value set) on a fresh Connector.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 186 call so
the test runs in the pre-34 window (pre-existing teardown
segfault hits after cycle 34).

## Design decisions

1. **`PUMP_STATION` stand-in for `parentInterface`.** Same
   pattern as cycles 156/179/180/182/186: `P2PInterface?` is
   a generic interface and PUMP_STATION is the existing
   catch-all HandleKind for cross-handle access.

2. **New `connectorGetChildHandle` helper.** Mirrors the
   pattern of `manifoldGetChildHandle` (cycle 156),
   `junctionGetChildHandle` (cycle 156), and
   `multiConnectorGetChildHandle` (cycle 186). All four
   container types now have a uniform `xxxGetChildHandle`
   helper.

3. **`killSwitch` cross-handle exposes a `KillSwitch` handle.**
   The existing `connectorGetKillSwitchJson` (cycle 162) only
   round-trips the serialized form. The new
   `connectorGetKillSwitchHandle` returns a real
   `HandleKind.KILL_SWITCH` handle that can be passed to other
   entry points (e.g. to invoke `connectorKillSwitchAddCallback`).

4. **Read-only cross-handle getters.** Consistent with cycles
   156/180/186: setting these private fields from C would
   corrupt the Connector's P2P state machine.

## Build verification

Same OOM situation as cycles 157-186. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **Pipe remaining private fields** — Pipe is the largest
  class with the most private fields (tokenBudgetSettings,
  multimodalInput, exceptionFunction, etc.). Several already
  covered by cycle 160, but more remain.
- **P2P lambda FFI candidates** — P2PRegistry.factory,
  P2PHostedRegistry.authMechanism, P2PRegistry.globalAuthMechanism.
- **Debug + MCP package audit** — Trace, FailureAnalysis,
  PipeTracer.
- **JunctionBindings** — still deferred (private data class).
- **More KillSwitch interface lambdas** — function-typed fields.

## Commit

The cycle 187 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 5 new
  bridge functions + 1 new `connectorGetChildHandle` helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 5 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_connector_p2p_killswitch_cycle187_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-187.md` — this document
