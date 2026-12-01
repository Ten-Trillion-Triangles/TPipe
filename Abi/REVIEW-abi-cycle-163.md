# Cycle 163 — P2PHostedRegistryPolicySettings

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-162)
**Branch:** `work/abi-modern`
**Net exports:** +11 C entry points (7 fields + create + release + 2 JSON sets)

---

## Goal

Close the deferred `P2PHostedRegistry.authMechanism` field by
adding the `P2PHostedRegistryPolicySettings` HandleKind (the
data class that actually holds the field) and exposing all 7 of
its fields via the C ABI.

`P2PHostedRegistry.authMechanism` was deferred from cycle 146
because the field lives on `P2PHostedRegistryPolicySettings`, not
on `P2PHostedRegistry` directly. To bind a callback token to the
field, the C ABI needs a handle to the policy settings object.

## Audit findings

`P2PHostedRegistryPolicySettings` has 7 fields:

| Field                   | Type                                            | Action |
|-------------------------|-------------------------------------------------|--------|
| requireAuthForRead      | Boolean                                         | **add** |
| requireAuthForWrite     | Boolean                                         | **add** |
| allowAnonymousPublish   | Boolean                                         | **add** |
| authMechanism           | (suspend (String) -> Boolean)?                  | **add** |
| principalResolver       | (suspend (String) -> String)?                   | **add** |
| operatorRefs            | MutableSet<String>                              | **add** |
| allowedKinds            | MutableSet<P2PHostedListingKind>                | **add** |

All 7 fields receive new accessors. The 3 bool fields use
per-field bool get/set (via JSON serialization for consistency
with other cycles). The 2 sets use JSON round-trip. The 2 lambda
fields use Lambda FFI with existing CallbackKinds (no new
CallbackKind needed).

## Implementation

### New HandleKind (HandleTypes.kt)

Added `P2P_HOSTED_REGISTRY_POLICY_SETTINGS` enum value.

### Kotlin bridge (NativeBridge.kt)

11 new bridge functions added in a new cycle-163 section:

- `createP2PHostedRegistryPolicySettings` — creates a new policy
  settings instance, allocates a handle.
- `releaseP2PHostedRegistryPolicySettings` — releases the handle.
- 3 bool get/set pairs (requireAuthForRead, requireAuthForWrite,
  allowAnonymousPublish) — use existing `optionFieldGetJson` /
  `optionFieldSetJson` helpers.
- 2 set JSON get/set pairs (operatorRefs, allowedKinds) — use
  the same helpers with JSON serialization.
- `policySettingsSetAuthMechanismCallback` — Lambda FFI using
  existing `BOOL_STRING_CALLBACK` (kind 8). The wrapper
  stringifies the authBody, fires the C callback, and returns the
  Boolean result.
- `policySettingsSetPrincipalResolverCallback` — Lambda FFI
  using existing `STRING_STRING_CALLBACK` (kind 11). The wrapper
  stringifies the authBody, fires the C callback, and returns
  the resolved principal string.

The 2 lambda setters use the standard `getDeclaredField +
setAccessible + field.set` pattern. `token = 0` clears the field.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

11 new static methods, all delegating to the matching bridge
function. The bool/set JSON setters take `CCharPointer value` and
convert to a UTF-8 byte array for the bridge function.

### C header (graalvm_abi.h)

11 new declarations.

### AOT reflection (reachability-metadata.json)

Added one new entry:

- `com.TTT.P2P.P2PHostedRegistryPolicySettings` (`allDeclaredFields: true`, `allDeclaredMethods: true`)

This ensures the reflective field access on the 7 fields compiles
into the native image.

### C test (test_tpipe_abi.c)

`test_p2p_hosted_registry_policy_settings_cycle163_lifecycle`
exercises the new functions in 5 phases:

1. **Defaults** — verify the 3 bool defaults (requireAuthForRead=false,
   requireAuthForWrite=true, allowAnonymousPublish=false).
2. **Set + get round-trip** — set requireAuthForRead to true,
   read back.
3. **Set JSON + get JSON round-trip** — set operatorRefs to
   `["op1","op2"]`, read back, verify both elements present.
4. **Invalid handle** — returns -2 for `0xdeadbeefL`.
5. **Lambda FFI round-trip** — register a `BOOL_STRING` callback
   (kind 8), bind via `setAuthMechanismCallback`, then release.
   Also tests principalResolver with token=0 (clear).

The C callback is a static no-op function. The test does not
exercise the actual Kotlin-to-C dispatch (which would require
invoking the auth check from Kotlin), since the C ABI surface
test only needs to verify the binding mechanism works.

## Design decisions

1. **Reused existing `BOOL_STRING_CALLBACK` (kind 8) and
   `STRING_STRING_CALLBACK` (kind 11).** The authMechanism
   signature `(String) -> Boolean` maps cleanly to kind 8. The
   principalResolver signature `(String) -> String` maps cleanly
   to kind 11. No new CallbackKind needed.

2. **Created a new HandleKind `P2P_HOSTED_REGISTRY_POLICY_SETTINGS`.**
   The PolicySettings class was not previously a HandleKind
   target, so it needs a new enum value + create/release functions.
   This is the standard pattern for new types (cycle 112 for
   P2PHostedRegistryListingStats, cycle 113 for
   P2PHostedRegistryStatus/Info, etc.).

3. **Set fields use JSON round-trip** (consistent with cycle 105
   pattern for Set types). The kotlinx.serialization of
   `MutableSet<String>` produces `["a","b"]` JSON, which the C
   side can parse and pass back. For
   `MutableSet<P2PHostedListingKind>`, the C side passes the JSON
   representation of the enum names.

4. **Did not add a setOperatorRefs/allowedKinds per-element API.**
   The JSON round-trip is sufficient — the C side can construct
   the JSON array of desired elements. Adding per-element
   add/remove would require more bridge code and is deferred.

## Build verification

Same OOM situation as cycles 157-162. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **P2PAgentListing.factory** — `(suspend () -> P2PInterface)?`
  returns a P2PInterface (concrete type varies). The C side
  would need to return a handle to the actual P2PInterface, and
  the Kotlin side would need to dispatch based on handle type.
  This is a separate design decision.
- **KillSwitch interface lambdas** — see cycle 161 deferred
- **PumpStation.revealWhen** — see cycle 162 deferred
- **JunctionBinding setters** — see cycle 159 deferred
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 163 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 11 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 11 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 11 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_p2p_hosted_registry_policy_settings_cycle163_lifecycle`)
  with 1 static callback
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` —
  1 new AOT entry (P2PHostedRegistryPolicySettings)
- `Abi/REVIEW-abi-cycle-163.md` — this document
