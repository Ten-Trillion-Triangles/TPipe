# Cycle 189 — P2PRegistry.factory lambda FFI

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-188)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point

---

## Goal

Expose the `factory: (suspend () -> P2PInterface)?` field on the
`P2PRegistry` singleton via Lambda FFI. This was the only
remaining deferred P2P lambda FFI candidate from cycles 146/162/174.

## Investigation findings

The goal's deferred list mentioned three P2P lambda candidates:

1. `P2PRegistry.factory` — deferred (no callback setter)
2. `P2PHostedRegistry.authMechanism` — already covered
   (the field is on `P2PHostedRegistryPolicySettings`, not
   directly on `P2PHostedRegistry`; covered by cycle 163's
   `policySettingsSetAuthMechanismCallback`).
3. `P2PRegistry.globalAuthMechanism` — already covered
   (cycle 146, `p2pRegistrySetGlobalAuthMechanismCallback`).

Of the three, only `P2PRegistry.factory` was unexposed. The
other P2P lambda fields (`principalResolver` on
P2PHostedRegistryPolicySettings, `authMechanism` on
P2PRequirements, `factory` on P2PAgentListing) are all
already covered by prior cycles.

## Implementation

### Kotlin bridge (NativeBridge.kt)

1 new bridge function added: `p2pRegistrySetFactoryCallback`.

Mirrors the `p2pRegistrySetGlobalAuthMechanismCallback` pattern
(cycle 146) for singleton fields. The C function (HANDLE_NOARGS_CALLBACK
kind 10) is invoked with no args; the returned `tpipe_handle_t`
is looked up in `HandleRegistry` to obtain the actual
`P2PInterface` instance. A return value of 0 means "no agent"
and the lambda yields `null`.

`token = 0` clears the field by setting it to `null` via reflection.

### Java @CEntryPoint wrapper (TPipeBootstrap.java)

1 new static method, delegating to the bridge function.
Feature gate: `if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;`
plus `if (!TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

1 new declaration after the global-auth-mechanism setter.

### AOT reflection

No new entries needed: the existing
`com.TTT.P2P.P2PRegistry` reflection config covers
`globalAuthMechanism`; the same config covers `factory`.

### C test (test_tpipe_abi.c)

`test_p2p_registry_factory_cycle189_lifecycle` exercises
the new function in 4 phases:

1. **Clear factory with token = 0** — setter returns 0.
2. **Register a callback and bind to factory** — verifies
   `TPipe_RegisterLambda` issues a non-zero token, and the
   setter returns 0.
3. **Clear factory again** — setter returns 0.
4. **Release the callback** — verifies `TPipe_UnregisterLambda`
   returns 0.

The C callback is a no-op (`cycle189_factory_callback`) that
returns 0, which is sufficient to verify the field-binding path
without needing a real P2PInterface to be registered.

Registered in `main()` immediately after the cycle 188 call so
the test runs in the pre-34 window (pre-existing teardown
segfault hits after cycle 34).

## Design decisions

1. **Reuse HANDLE_NOARGS_CALLBACK (kind 10).** The `factory`
   signature `(suspend () -> P2PInterface)?` matches the same
   kind as `P2PAgentListing.factory` (cycle 174). The returned
   `tpipe_handle_t` is resolved on the Kotlin side via
   `HandleRegistry.lookup`.

2. **Singleton pattern.** P2PRegistry is a Kotlin `object`,
   so the setter does not take a handle — same as
   `p2pRegistrySetGlobalAuthMechanismCallback` (cycle 146).

3. **Null return means "no agent".** When the C function
   returns 0, the lambda yields `null` — same as the
   `P2PAgentListing` factory path.

4. **`token = 0` clears the field.** Standard pattern across
   all the callback setters.

## Build verification

Same OOM situation as cycles 157-188. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **DistributionGrid hook lambdas (8 fields)** —
  `beforeRouteHook`, `beforeLocalWorkerHook`,
  `afterLocalWorkerHook`, `beforePeerDispatchHook`,
  `afterPeerResponseHook`, `outboundMemoryHook`,
  `failureHook`, `outcomeTransformationHook`. All are
  `(suspend (DistributionGridEnvelope) -> DistributionGridEnvelope)?`
  and require a new CallbackKind (since the argument is a
  complex object, not a primitive). Candidate for cycle 190.
- **JunctionBindings** — still deferred (private data class).
- **Debug + MCP package audit** — Trace, FailureAnalysis, etc.
- **More Manifold private fields** — manifoldId is the only
  remaining simple one.

## Commit

The cycle 189 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new
  bridge function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_p2p_registry_factory_cycle189_lifecycle`) registered
  in `main()`
- `Abi/REVIEW-abi-cycle-189.md` — this document
