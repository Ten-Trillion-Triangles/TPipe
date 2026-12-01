# Cycle 15 — TPipeConfig + StreamingCallbackManager

## Scope

Three loosely-related public surfaces from `com.TTT.Config` and `com.TTT.Pipe`:

1. **`com.TTT.Config.TPipeConfig`** — the process-wide singleton that holds
   paths, instance ID, and remote-memory flags. Cycle 15 exposes the full
   read/write surface to the C ABI.
2. **`com.TTT.Pipe.StreamingCallbackManager`** — the per-pipe callback
   multiplexer that fans streaming chunks out to multiple consumers. Cycle
   15 adds a handle kind + constructor/release/mode/count/clear surface.
3. **`com.TTT.Pipe.ProviderInterface`** — *deferred*. The interface is used
   internally by Bedrock/OpenRouter/etc. providers; there is no public
   setter on `Pipe` to attach a custom `ProviderInterface` instance, and a
   C-supplied implementation requires reflection-driven class loading or a
   C-typed function-ptr shim. Both are out of scope for cycle 15. The
   `Pipe.setProvider(ProviderName)` / `getProviderEnum()` (the
   `ProviderName` enum, not `ProviderInterface`) was already covered by
   earlier cycles via the Pipe handle.

## Symbols added (32)

### TPipeConfig (22 symbols, no handle — singleton access via thread only)

| #  | C symbol                                                  | What it does                                  |
|----|-----------------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_TPipeConfig_setConfigDir`                          | Set the config root directory                 |
| 2  | `TPipe_TPipeConfig_getConfigDir`                          | Read the config root directory                |
| 3  | `TPipe_TPipeConfig_setInstanceID`                         | Set the unique instance identifier            |
| 4  | `TPipe_TPipeConfig_getInstanceID`                         | Read the instance ID                          |
| 5  | `TPipe_TPipeConfig_getTPipeConfigDir`                     | `configDir/instanceID` (computed)             |
| 6  | `TPipe_TPipeConfig_getMemoryDir`                          | Memory root under instance dir                |
| 7  | `TPipe_TPipeConfig_getLorebookDir`                        | Lorebook directory                            |
| 8  | `TPipe_TPipeConfig_getTodoListDir`                        | Todo list directory                           |
| 9  | `TPipe_TPipeConfig_getDebugDir`                           | Debug root                                    |
| 10 | `TPipe_TPipeConfig_getTraceDir`                           | Trace root                                    |
| 11 | `TPipe_TPipeConfig_getTodoDir`                            | Alias of todoListDir (computed)               |
| 12 | `TPipe_TPipeConfig_isRemoteMemoryEnabled`                 | Read remote-memory flag                       |
| 13 | `TPipe_TPipeConfig_setRemoteMemoryEnabled`                | Write remote-memory flag                      |
| 14 | `TPipe_TPipeConfig_getRemoteMemoryUrl`                    | Read remote URL                               |
| 15 | `TPipe_TPipeConfig_setRemoteMemoryUrl`                    | Write remote URL                              |
| 16 | `TPipe_TPipeConfig_getRemoteMemoryAuthToken`              | Read auth token                               |
| 17 | `TPipe_TPipeConfig_setRemoteMemoryAuthToken`              | Write auth token                              |
| 18 | `TPipe_TPipeConfig_isUseRemoteMemoryGlobally`             | Read global-usage flag                        |
| 19 | `TPipe_TPipeConfig_setUseRemoteMemoryGlobally`            | Write global-usage flag                       |
| 20 | `TPipe_TPipeConfig_isEnforceMemoryVersioning`             | Read versioning-enforcement flag              |
| 21 | `TPipe_TPipeConfig_setEnforceMemoryVersioning`            | Write versioning-enforcement flag             |
| 22 | `TPipe_TPipeConfig_addRemoteAuth`                         | Register an auth token for a service URL      |

### StreamingCallbackManager (9 symbols + 1 Pipe bridge)

| #  | C symbol                                                  | What it does                                  |
|----|-----------------------------------------------------------|-----------------------------------------------|
| 23 | `TPipe_StreamingCallbackManager_create`                   | Allocate a new manager handle                 |
| 24 | `TPipe_StreamingCallbackManager_release`                  | Release the handle                            |
| 25 | `TPipe_StreamingCallbackManager_setExecutionMode`         | Set SEQUENTIAL (0) / CONCURRENT (1)           |
| 26 | `TPipe_StreamingCallbackManager_getExecutionMode`         | Read mode ordinal                             |
| 27 | `TPipe_StreamingCallbackManager_callbackCount`            | Read chunk-callback count                     |
| 28 | `TPipe_StreamingCallbackManager_completeCallbackCount`    | Read completion-callback count                |
| 29 | `TPipe_StreamingCallbackManager_hasCallbacks`             | Read non-empty flag                           |
| 30 | `TPipe_StreamingCallbackManager_clearCallbacks`           | Drop all chunk callbacks                      |
| 31 | `TPipe_StreamingCallbackManager_clearCompleteCallbacks`   | Drop all completion callbacks (new method)    |
| 32 | `TPipe_Pipe_obtainStreamingCallbackManager`               | Obtain the manager attached to a Pipe         |

## Design decisions

### TPipeConfig is a singleton — no handle required

`TPipeConfig` is a Kotlin `object`, not a class. The C ABI exposes its
members as static-style accessors that take a thread but no handle. This
matches the singleton pattern and avoids the "null handle for the
singleton" sentinel problem. The C tests assert that the seven computed
path getters all return non-empty strings after a config set, which
proves the accessors route through to the live singleton (not a stub).

### `clearCompleteCallbacks` was missing — added to the source

The existing `StreamingCallbackManager` exposed `clearCallbacks` for the
chunk-callback list but had no `clearCompleteCallbacks` for the
completion-callback list. Cycle 15 adds the missing method to the Kotlin
source (with KDoc explaining the parallel). This is the only source
modification in cycle 15.

### Streaming callback *invocation* from C is deferred

`StreamingCallbackManager` takes `suspend (String) -> Unit` callbacks.
Wiring a C function pointer into a `suspend` slot requires a coroutine
dispatcher that runs the C function on the calling thread and lets the
suspend function return normally. This is non-trivial under native-image
(no virtual threads in the same sense, no easy way to marshal a
`void(*)(const char*)` into a `Continuation<Unit>`). Cycle 15 stops at
the inspectable-state surface; the invoke path lands in a later cycle
alongside the rest of the suspend-callback bridge.

### `obtainStreamingCallbackManager` returns a fresh handle

`Pipe.obtainStreamingCallbackManager()` lazy-initializes the manager and
returns it. The C bridge calls the method and allocates a fresh
`STREAMING_CALLBACK_MANAGER` handle on the resulting Kotlin object. The
host can also construct a manager standalone and use the same handle
kind. The C test confirms that a pipe-attached manager gets a *different*
handle than a standalone one.

### Error code mapping

- Feature-disabled (`TpipeAbiFeature.CORE.not()`): `-7` (FEATURE_DISABLED)
- Null handle: `-5` (INVALID_ARGUMENT)
- Wrong handle kind: `-2` (INVALID_HANDLE)
- Invalid enum ordinal: `-5` (INVALID_ARGUMENT)
- Successful operation: `0`

## Source modifications

- `src/main/kotlin/Pipe/StreamingCallbackManager.kt` — added
  `clearCompleteCallbacks()` public method (8 lines including KDoc).
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — no change needed
  (the `STREAMING_CALLBACK_MANAGER` enum entry already existed from
  an earlier cycle; the cycle-15 comment in the bridge is the only
  documentation update).
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 22 TPipeConfig
  + 9 StreamingCallbackManager + 1 Pipe bridge = 32 new functions.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 32 matching
  `@CEntryPoint` declarations + the existing `readOutBuf` /
  `writeOutResult` helpers.
- `test/native/c/graalvm_abi.h` — 32 new function declarations +
  StreamingCallbackManager enum ordinal comment.
- `test/native/c/test_tpipe_abi.c` — new `test_tpipe_config_lifecycle`
  and `test_streaming_callback_manager_lifecycle` functions; both
  wired into `main()`.

## Test results

506/506 PASS. The cycle 15 tests add 59 new assertions:

- **TPipeConfig (33):** 2 string round-trips (configDir, instanceID),
  7 read-only derived-path getters (each non-empty), 3 boolean
  round-trips (remoteMemoryEnabled with both values, useRemoteMemoryGlobally,
  enforceMemoryVersioning), 2 string round-trips (remoteMemoryUrl,
  remoteMemoryAuthToken), 1 addRemoteAuth smoke test.
- **StreamingCallbackManager (26):** create/release, default mode
  readback, mode round-trip across both ordinals + invalid-ordinal
  rejection, three count/has reads on an empty manager, clearCallbacks +
  clearCompleteCallbacks on empty, obtain-from-pipe and confirm distinct
  handle, release of bad handle.

## Deferred to future cycles

- `ProviderInterface` (interface, not class) — needs a function-ptr
  shim that compiles to a `suspend (MultimodalContent) -> MultimodalContent`
  callback on the C side. Land alongside the rest of the suspend-callback
  bridge in a future cycle (probably cycle 22).
- `StreamingCallbackManager.addCallback` / `removeCallback` /
  `emitToAll` / `addCompleteCallback` / etc. — need a coroutine
  dispatcher that bridges C function pointers into the `suspend`
  slot. Same cycle as the ProviderInterface fix.
- `Pipe.setProviderInterface(...)` — does not exist in the current
  TPipe source. The interface is implemented by `Pipe` itself (so
  `Pipe extends P2PInterface, ProviderInterface`); there is no
  "set" method. If a future TPipe release adds a setter, cycle 22+
  can wire it through.
- `AuthRegistry` — `TPipeConfig.addRemoteAuth` delegates to
  `AuthRegistry.registerToken`, but the `AuthRegistry` itself is not
  exposed as a C handle. The C side can only register tokens through
  the `addRemoteAuth` entry point. A future cycle that adds a
  `P2P` handle kind may also expose the registry directly.
