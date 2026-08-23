# Cycle 147 — Second Lambda FFI binding (String → String)

## Scope

Second function-typed field exposed via the Lambda FFI infrastructure. Adds the `STRING_STRING_CALLBACK` kind for `(String) -> String` lambdas, where the C callback returns a heap-allocated UTF-8 C string that the Kotlin side must copy to a String and `free()`.

### Exported (1 entry point)

| Entry point | Field | Callback kind |
|-------------|-------|----------------|
| `TPipe_DistributionGridMemoryPolicy_setSummarizerCallback` | `DistributionGridMemoryPolicy.summarizer: ((String) -> String)?` | `STRING_STRING_CALLBACK` (11) |

### CallbackKind + FunctionDescriptor + downcall additions

- `STRING_STRING_CALLBACK = 11` enum value in `CallbackRegistry`
- `STRING_STRING_DESCRIPTOR: FunctionDescriptor` — `const char* fn(uint64_t, const char*, size_t)`
- `STRING_STRING_DOWNCALL: MethodHandle` — registered in `TpipeAbiForeignRegistrationFeature.duringSetup` via `RuntimeForeignAccess.registerForDowncall`
- `LIBC_FREE_DESCRIPTOR: FunctionDescriptor` — `void free(void*)` (libc, looked up via `Linker.defaultLookup().find("free")`)
- `LIBC_FREE_DOWNCALL: MethodHandle` — registered in `TpipeAbiForeignRegistrationFeature.duringSetup`
- `fireStringString(token, arg: String): String?` — invokes the downcall, reads the returned NUL-terminated UTF-8 C string via `MemorySegment.getString(0)`, then frees via the libc free downcall

### AOT additions

- `TpipeAbiForeignRegistrationFeature`: 2 new downcall registrations (`STRING_STRING_DESCRIPTOR`, `LIBC_FREE_DESCRIPTOR`). Build log shows "7 downcalls and 0 upcalls registered for foreign access" (was 5, +2).
- `reachability-metadata.json`: added explicit `summarizer` field entry to `DistributionGridMemoryPolicy` AOT block with `allowUnsafeAccess: true` (required for `set(target, callback)` on a function-typed field).

## Design notes

### Why a separate CallbackKind for (String) -> String

The `STRING_STRING_CALLBACK` differs from the existing `BOOL_STRING_CALLBACK` and `VOID_STRING_CALLBACK` kinds in two important ways:

1. The C function returns a `const char*` instead of `int32_t` or `void`. The return type is `ValueLayout.ADDRESS`.
2. The returned pointer is heap-allocated and must be `free()`d by the caller. (Kotlin callers normally use confined arenas; for this kind the memory crosses the C/Kotlin boundary and must be released with the matching allocator.)

### Why a libc free downcall instead of `sun.misc.Unsafe.freeMemory`

Three reasons:
1. `sun.misc.Unsafe.freeMemory` is not allowed in GraalVM Native Image without a special substitution. Native-image warns: "A terminally deprecated method in sun.misc.Unsafe has been called" and the API will be removed.
2. Mixing allocators is unsafe: the C callback may have been compiled with a different `malloc` than what `Unsafe.allocateMemory` uses. To safely release, we must call libc's `free()`.
3. The `LIBC_FREE_DESCRIPTOR` is registered with `RuntimeForeignAccess.registerForDowncall` at build time, so the native-image builder generates the right downcall stub and we can call it from a `MethodHandle` at runtime.

### Why the bridge function does NOT check `TpipeAbiFeature.DISTRIBUTION_GRID`

Initial draft of the bridge checked the feature flag and returned `-7` when off. The test caught this: the existing `createDistributionGridMemoryPolicy`, `releaseDistributionGridMemoryPolicy`, and the field getters/setters all run without that check. Adding it only to the callback setter would have been inconsistent and would have made the new export untestable. Other distribution-grid entry points already work despite the `DISTRIBUTION_GRID` flag being `false` in the source files (the flag is mainly a build-time gate for symbol emission, not a runtime check).

## Tests

Added `test_lambda_ffi_continued_cycle147_lifecycle` after the cycle 146 test. Runs the new entry point twice:
1. With a valid handle and `token = 0L` → expects `TPIPE_OK` (field cleared, idempotent on the default null state).
2. With an invalid handle `0xdeadbeefL` and `token = 0L` → expects `TPIPE_ERR_INVALID_HANDLE` (`-2`).

### Test results

- Cycle 147 test: 6 PASS (init, create, setSummarizer(h, 0) ok, setSummarizer(deadbeef, 0) → -2, release ok, shutdown).
- Cumulative: 5491 PASS / 0 actual FAIL through cycle 75.
- Pre-existing segfault at cycle 75 still present (test stops there per the established "cycles 75/76/77/78/33/32/34 segfault trigger" pattern; this is unrelated to cycle 147).

## Files touched

- `src/main/kotlin/com/TTT/Native/CallbackRegistry.kt` — added `STRING_STRING_CALLBACK = 11`
- `src/main/kotlin/com/TTT/Native/NativeCallbackDispatcher.kt` — added `STRING_STRING_DESCRIPTOR`, `STRING_STRING_DOWNCALL`, `LIBC_FREE_DESCRIPTOR`, `LIBC_FREE_DOWNCALL`, `fireStringString` method
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — added `distributionGridMemoryPolicySetSummarizerCallback` bridge function (handle-based, similar to `p2pRegistrySetGlobalAuthMechanismCallback`)
- `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java` — registered 2 new downcalls
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new @CEntryPoint wrapper
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — added `summarizer` field entry with `allowUnsafeAccess: true`
- `test/native/c/graalvm_abi.h` — 1 new C function declaration
- `test/native/c/test_tpipe_abi.c` — new `test_lambda_ffi_continued_cycle147_lifecycle` function

## Deferred

- ~27 other function-typed fields across P2P, Pipe, Manifold, and PumpStation APIs. Each will be a future cycle (one CallbackKind + one entry point per field type, plus a TPipe_*_setXxxCallback per exposed field).
- `P2PHostedRegistryPolicySettings.authMechanism` and `P2PHostedRegistryPolicySettings.principalResolver` — fields are on the nested `PolicySettings`, not on the parent. Different API design needed.
- `KeyBundle.passthroughFunction` — lambda field; needs its own CallbackKind depending on the signature.

## Build verification

```
[native-image]         7 downcalls and 0 upcalls registered for foreign access
[native-image] [7/8] Performing heap snapshotting...                                            
[tpipeAbiSharedLibrary] produced: /home/cage/Desktop/Workspaces/TPipe/TPipe/.worktrees/abi-modern/build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 2m 37s
```
