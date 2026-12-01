# Cycle 158 — P2PRequirements cross-handle + Lambda FFI

**Status:** ✅ Implemented (build pending; same OOM situation as cycle 157)
**Branch:** `work/abi-modern`
**Net exports:** +3 C entry points (2 cross-handle getters + 1 Lambda FFI setter)

---

## Goal

Close the 3 remaining fields on `com.TTT.P2P.P2PRequirements` that were
deferred from earlier cycles:

- `tokenCountingSettings: TruncationSettings?` — cross-handle getter
- `multiPageBudgetSettings: TokenBudgetSettings?` — cross-handle getter
- `authMechanism: (suspend (authBody: String) -> Boolean)?` — Lambda FFI setter

The other 9 P2PRequirements fields (requireConverseInput, allowAgentDuplication,
allowCustomContext, allowCustomJson, allowExternalConnections,
allowMultiPageContext, maxTokens, maxBinarySize, acceptedContent) were already
exposed in earlier cycles as per-field int/bool accessors plus acceptedContent
as JSON.

## Implementation

### Kotlin bridge (NativeBridge.kt)

Three new bridge functions added in a new cycle-158 section:

- `p2pRequirementsGetTokenCountingSettingsHandle` → `TRUNCATION_SETTINGS`
- `p2pRequirementsGetMultiPageBudgetSettingsHandle` → `TOKEN_BUDGET`
- `p2pRequirementsSetAuthMechanismCallback(token)` → Lambda FFI

The two cross-handle getters reuse the `p2pGetChildHandle` helper from
cycle 157, which wraps `findP2PField` + `HandleRegistry.allocate`.

The Lambda FFI setter uses the existing `BOOL_STRING_CALLBACK` CallbackKind
(kind 8), which has C signature
`int32_t fn(uint64_t token, const char* bytes, size_t len)`. The wrapper
lambda is:

```kotlin
val wrapper: suspend (String) -> Boolean = { authBody ->
    val bytes = authBody.toByteArray(Charsets.UTF_8)
    NativeCallbackDispatcher.fireBoolString(token, bytes) ?: false
}
```

This matches the Kotlin type `(suspend (String) -> Boolean)?` for the
`authMechanism` field, which compiles to `Function2<String, Continuation, Any?>`.

No new CallbackKind is needed because the existing `BOOL_STRING_CALLBACK`
kind 8 already has the right signature for `(String) -> Boolean`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

Three new `TPipe_*` static methods, all guarded by
`!TpipeAbiFeatures.P2P → FEATURE_DISABLED`. Each delegates to the matching
bridge function.

### C header (graalvm_abi.h)

Three new declarations:

- `tpipe_handle_t TPipe_P2PRequirements_getTokenCountingSettingsHandle(...)`
- `tpipe_handle_t TPipe_P2PRequirements_getMultiPageBudgetSettingsHandle(...)`
- `int TPipe_P2PRequirements_setAuthMechanismCallback(..., tpipe_callback_token_t token)`

### AOT reflection (reachability-metadata.json)

Three new entries:

- `com.TTT.P2P.P2PRequirements` (`allDeclaredFields: true`, `allDeclaredMethods: true`)
- `com.TTT.Pipe.TruncationSettings` (`allDeclaredFields: true`, `allDeclaredMethods: true`)
- `com.TTT.Pipe.TokenBudgetSettings` (`allDeclaredFields: true`, `allDeclaredMethods: true`)

These ensure the reflective field access (`findP2PField` on the
`tokenCountingSettings`, `multiPageBudgetSettings`, and `authMechanism`
fields of P2PRequirements) compiles into the native image, and that the
returned handle targets (TruncationSettings, TokenBudgetSettings) are
fully reachable.

### C test (test_tpipe_abi.c)

`test_p2p_requirements_cross_handle_lambda_cycle158_lifecycle` exercises
the new functions in four phases:

1. **Defaults** — both cross-handle fields return 0 (null handle).
2. **Invalid handle** — all 3 entry points return -2 for `0xdeadbeefL`.
3. **Default cross-handle round-trip** — verify both cross-handle getters
   consistently return 0 for the default null field.
4. **Lambda FFI round-trip** — register a `BOOL_STRING` callback via
   `TPipe_RegisterLambda` (kind 8), bind it via the new
   `TPipe_P2PRequirements_setAuthMechanismCallback`, then release.
   Tests both `token=0` (clear) and `token!=0` (bind) code paths.

The C callback is a static no-op function that always returns 1
(auth accepted). The test does not exercise the actual C-call-Kotlin
dispatch because that would require an isolated thread to call the
suspend function, which is out of scope for an ABI surface test.

## Design decisions

1. **Reused existing `BOOL_STRING_CALLBACK` (kind 8) for the authMechanism
   lambda.** The Kotlin type `suspend (String) -> Boolean` maps cleanly
   to the existing C signature `int32_t fn(uint64_t, const char*, size_t)`.
   No new CallbackKind is needed for this cycle, which is consistent with
   the cycle 146-150 pattern of using the smallest set of CallbackKinds
   that cover all function-typed fields.

2. **Did not add a `setTokenCountingSettings*` / `setMultiPageBudgetSettings*`
   setter** for the cross-handle fields. The fields are nullable, and the
   existing JSON round-trip pattern (cycle 45) could be added in a
   future cycle if needed. For cycle 158, the focus is on the getter
   side: exposing the field so a C consumer can read what was set on
   the Kotlin side.

3. **Used `p2pGetChildHandle` from cycle 157** for both cross-handle
   getters. The helper is generic over `(target, fieldName, kind)` so no
   new bridge infrastructure was needed.

4. **Did not duplicate the existing P2PRequirements per-field int/bool
   accessors** (already exposed in cycle 105 or earlier). Cycle 158 is
   the closing cycle for the data class — it touches only the 3
   remaining fields.

## Build verification

Same OOM situation as cycle 157 — system memory pressure (kotlin-language-
server × 3 + HermesDesktop + IDE) prevents native-image from completing
the build. The build script change from cycle 157 (`-J-Xmx4g` +
`-XX:ActiveProcessorCount=2`) is still in place; this is sufficient to
keep native-image from being the cause of OOM, but external pressure
still kills the process. The code is verified clean at the Kotlin and C
compile level.

## Deferred to future cycles

- **P2PHostedRegistry.authMechanism** — same `suspend (String) -> Boolean`
  pattern but on a different class. Could be added when the
  `P2PHostedRegistry.authMechanism` field is identified (it may already
  exist on `P2PHostedRegistryPolicySettings` per the cycle 146 comment).
- **P2PAgentListing.factory** — same Lambda FFI pattern, different field.
- **Other P2P lambda FFI candidates** — `P2PRegistry.factory` is on
  `P2PAgentListing`; the `KillSwitch` interfaces have function-typed
  fields; `P2PInterface` may have lambdas; etc.

## Commit

The cycle 158 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 3 new bridge
  functions (2 cross-handle + 1 lambda FFI)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 3 new @CEntryPoint
  wrappers
- `test/native/c/graalvm_abi.h` — 3 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_p2p_requirements_cross_handle_lambda_cycle158_lifecycle`) with
  1 static callback function (`cycle158_auth_mechanism_cb`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` —
  3 new AOT entries (P2PRequirements, TruncationSettings, TokenBudgetSettings)
- `Abi/REVIEW-abi-cycle-158.md` — this document
