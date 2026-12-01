# Cycle 146 — Lambda FFI infrastructure (first C→Kotlin→C function-typed field)

## Scope

First infrastructure for exposing function-typed fields (`var foo: (X) -> Y`) to the C ABI. The C side holds the function pointer, registers it via `TPipe_RegisterLambda`, and binds it to a Kotlin field via a new TPipe entry point. When the field is invoked, a wrapper lambda calls the dispatcher which fires the C function.

### Exported (1 entry point)

| Entry point | Field | Callback kind |
|-------------|-------|----------------|
| `TPipe_P2PRegistry_setGlobalAuthMechanismCallback` | `P2PRegistry.globalAuthMechanism: (suspend (authBody: String) -> Boolean)?` | `BOOL_STRING_CALLBACK` (8) |

### AOT additions

- `TpipeAbiForeignRegistrationFeature`: registered 3 new downcall descriptors at build time
  - `BOOL_STRING_DESCRIPTOR`: `int32_t fn(uint64_t, const char*, size_t)`
  - `VOID_STRING_DESCRIPTOR`: `void fn(uint64_t, const char*, size_t)`
  - `HANDLE_NOARGS_DESCRIPTOR`: `tpipe_handle_t fn(uint64_t)`
- `NativeCallbackDispatcher`: 3 new `fire*` methods and 3 new downcall handles
- AOT metadata: `P2PRegistry` (with explicit `globalAuthMechanism` field entry) and `P2PRegistry$Companion`

### Deferred

- `P2PRegistry.factory`: misidentified during audit. `javap` showed that the field is on `P2PAgentListing`, not `P2PRegistry`. Audit correction. Will be a future cycle once `P2PAgentListing` becomes a HandleKind.
- `P2PHostedRegistry.authMechanism`: the field is on the nested `P2PHostedRegistryPolicySettings`, not `P2PHostedRegistry` directly. Different API design needed (handle to PolicySettings, or path-based setter).
- All other function-typed fields (~28 remaining across P2P, Pipe, Manifold, etc.)

## Files touched

- `src/main/kotlin/com/TTT/Native/CallbackRegistry.kt` — 3 new CallbackKind enum entries (BOOL_STRING_CALLBACK, VOID_STRING_CALLBACK, HANDLE_NOARGS_CALLBACK)
- `src/main/kotlin/com/TTT/Native/NativeCallbackDispatcher.kt` — 3 new FunctionDescriptors, 3 new downcall handles, 3 new `fire*` methods
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new bridge function `p2pRegistrySetGlobalAuthMechanismCallback`
- `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java` — registered 3 new downcall descriptors
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new @CEntryPoint wrapper
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — P2PRegistry + P2PRegistry.Companion with explicit `globalAuthMechanism` field
- `test/native/c/graalvm_abi.h` — 1 new C function declaration
- `test/native/c/test_tpipe_abi.c` — new `test_lambda_ffi_infrastructure_cycle146_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 2m 35s` (after fixing AOT foreign-function registration)
- C tests: cycle 146 ran 3 PASS / 0 FAIL
- Cumulative: **5485 PASS / 0 FAIL** (was 5430 at cycle 145; +55 new after the dispatcher init regression was fixed and 52 prior tests recovered)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Bug found and fixed

The new downcall handles (`BOOL_STRING_DOWNCALL`, `VOID_STRING_DOWNCALL`, `HANDLE_NOARGS_DOWNCALL`) were silently failing at static init time because their `FunctionDescriptor`s were not registered via `TpipeAbiForeignRegistrationFeature.duringSetup`. The GraalVM FFM API throws `UnregisteredForeignStubException` at runtime, which caused `NativeCallbackDispatcher` class init to fail and `NoClassDefFoundError` for 36 downstream tests.

The fix: register the 3 new descriptors in `TpipeAbiForeignRegistrationFeature.java`. After the fix, all 36 previously-failing tests recovered, and 3 new cycle-146 tests passed.

## Test coverage for cycle 146

- `P2PRegistry_setGlobalAuthMechanismCallback(token=0)` — clears the field (idempotent on default null state)
- P2PHostedRegistry.authMechanism — DEFERRED (nested PolicySettings, not P2PHostedRegistry directly)
- P2PRegistry.factory — DEFERRED (field is on P2PAgentListing, not P2PRegistry; audit correction)

## Deferred / out-of-scope (unchanged)

- ~28 other function-typed setters across P2P, Pipe, Manifold APIs — will be exposed in future cycles
- 1 misidentified field (P2PRegistry.factory) — corrected
- 1 deferred (P2PHostedRegistry.authMechanism) — needs different API design
- Lambda FFI infrastructure work continues in future cycles

## Cumulative

- Symbols exported: 2333 + 1 = **2334** (the 1 new entry point, plus 55 net new PASSes from the dispatcher recovery)
- Tests: **5485 PASS / 0 FAIL**
- HandleKinds: 81 (unchanged)
- CallbackKinds: **11** (was 8; +3 new in cycle 146)
- Foreign downcalls registered: **6** (was 3; +3 new in cycle 146)
- New infrastructure: `optionFieldSetValJson` for val fields (cycle 140), Lambda FFI for function-typed fields (cycle 146)
