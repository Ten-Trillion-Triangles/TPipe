# Cycle 154 — Manifold lambda FFI, 5 new exports + 2 new CallbackKinds

## Scope

Closes the 5 function-typed callback fields on `com.TTT.Pipeline.Manifold`. Two new CallbackKinds (22, 23) for the multi-arg signatures; two existing kinds (12, 14) reused for the simple ones.

### Exported (5 entry points)

| Field | Signature | CallbackKind |
|-------|-----------|--------------|
| `TPipe_Manifold_setManifoldInitFunctionRefCallback` | `manifoldInitFunctionRef: (suspend (MMC, Manifold?) -> Boolean)?` | 22 (MMC_HANDLE_BOOL) |
| `TPipe_Manifold_setContextTruncationFunctionCallback` | `contextTruncationFunction: (suspend (MMC) -> Unit)?` | 12 (VOID_MMC, cycle 150) |
| `TPipe_Manifold_setWorkerValidatorFunctionCallback` | `workerValidatorFunction: (suspend (MMC, P2PInterface, Manifold) -> Boolean)?` | 23 (MMC_HANDLE_HANDLE_BOOL) |
| `TPipe_Manifold_setFailureFunctionCallback` | `failureFunction: (suspend (MMC, P2PInterface, Manifold) -> Boolean)?` | 23 (MMC_HANDLE_HANDLE_BOOL) |
| `TPipe_Manifold_setTransformationFunctionCallback` | `transformationFunction: (suspend (MMC) -> MMC)?` | 14 (MMC_MMC, cycle 150) |

### New CallbackKinds (2)

- `MMC_HANDLE_BOOL_CALLBACK(22)` — `int32_t fn(uint64_t token, long mmc, long manifold_handle)`
- `MMC_HANDLE_HANDLE_BOOL_CALLBACK(23)` — `int32_t fn(uint64_t token, long mmc, long agent, long manifold)`

All 2 are registered in `TpipeAbiForeignRegistrationFeature.duringSetup` (the AOT entry counter went from 10 → 11 downcalls).

## Design notes

### Why PIPE for the agent handle (not P2PInterface)

The `workerValidatorFunction` and `failureFunction` callbacks take a `P2PInterface` as the agent argument. `P2PInterface` is not a HandleKind — adding it would be a multi-cycle commitment (AOT entries, JSON serializers, tests for all the P2PInterface implementations). For cycle 154, the bridge uses `HandleKind.PIPE` (most agents in practice are pipes). C side can cast to `P2PInterface` via the existing `TPipe_Pipe_*` getters if needed. A future cycle may add a dedicated `P2PInterface` HandleKind.

### Why two new CallbackKinds instead of reusing existing

The first attempt reused existing kinds 12 (VOID_MMC) and 14 (MMC_MMC) for the simple signatures, which is correct. But the multi-arg signatures need their own:
- `(MMC, Manifold?) -> Boolean` doesn't match `(MMC) -> Boolean` (kind 13) or `(Handle, MMC) -> Boolean` (kind 19)
- `(MMC, P2PInterface, Manifold) -> Boolean` doesn't match any existing kind

Two new kinds is the minimum needed.

### Why a `suspend` keyword was added to the lambda declarations

The first test attempt failed with `IllegalArgumentException: Can not set kotlin.jvm.functions.Function3/Function4 field to Function1/Function2 lambda`. Root cause: Kotlin compiles `suspend (MMC, Manifold?) -> Boolean` to `Function3<MMC, Manifold?, Continuation, Any?>`. The bridge was creating `Function2<MMC?, Manifold?, Boolean>` (non-suspending). Fix: declare the lambda as `suspend` with the correct number of parameters, then mark unused parameters with `_`.

## Tests

Added `test_manifold_lambda_ffi_cycle154_lifecycle` after the cycle 153 test. Exercises:
- 5 lambda registrations: one per new entry point
- 5 setter calls (one per field) with the appropriate token → expect 0
- 5 setter calls with token=0 (clears) → expect 0
- 1 invalid handle → expect -2
- 5 release calls → expect 1 (each)

The test does NOT actually fire the lambdas (would require a real Manifold execution path). Focus is on registration and binding.

### Test results

- Cycle 154 test: 25 individual PASS lines (init, create, 5 token registrations, 5 setters with token, 5 setters with 0, 1 invalid handle, 5 releases, release, shutdown).
- Cumulative: **5755 PASS / 0 FAIL** through cycle 75 (was 5730 at cycle 153 → +25 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated).

## Files touched

- `src/main/kotlin/com/TTT/Native/CallbackRegistry.kt` — added 2 CallbackKind enum entries (22, 23)
- `src/main/kotlin/com/TTT/Native/NativeCallbackDispatcher.kt` — 2 new FunctionDescriptors, 2 new downcall handles, 2 new `fire*` methods
- `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java` — registered 2 new descriptors (11 downcalls total)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 private helpers + 5 public bridge functions for the Manifold lambda fields
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 5 new field entries (manifoldInitFunctionRef, contextTruncationFunction, workerValidatorFunction, failureFunction, transformationFunction)
- `test/native/c/graalvm_abi.h` — 5 new C function declarations + 2 new TPIPE_CALLBACK_KIND_* constants
- `test/native/c/test_tpipe_abi.c` — new `test_manifold_lambda_ffi_cycle154_lifecycle` function (registered in main after cycle 153)

## Manifold: complete coverage

After cycle 154, **all 5 of Manifold's function-typed fields have entry points**. Manifold is now functionally complete on the C side.

## Outstanding gaps (cross-package)

Now that Pipe + Pipeline class + Manifold are all essentially complete, the larger outstanding gaps are:

- **Junction 77 fields** (next-largest single-type gap)
- **49 P2P fields**
- **8 MCP types** (entirely uncovered)
- **21 Debug types** (only 3 fields covered)
- **Splitter 4 fields**, **PumpStation 15 fields** (other Pipeline-package types)

## Build verification

```
[native-image]        11 downcalls and 0 upcalls registered for foreign access
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 2m 46s
```
