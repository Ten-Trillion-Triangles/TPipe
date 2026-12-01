# Initialization and Lifecycle

**Status:** v2 spec.

## Three lifecycle phases

1. **Static** — the .so is loaded by the host process. No TPipe feature code has run yet. The supported host contract is to initialize before feature calls; the implementation does not reject that condition uniformly for every pure factory path, so pre-init feature use is unsupported rather than a portable capability. The documented metadata/lifecycle queries (`TPipe_getVersion`, `TPipe_getCapabilities`, `TPipe_isInitialized`, and `TPipe_errorString`) are the pre-init-safe exceptions.
2. **Initialized** — the host has called `TPipe_init`. TPipe's static state is set up. Feature symbols are callable.
3. **Shutdown** — the host has called `TPipe_shutdown`. TPipe's static state is torn down. After this point, feature calls return `TPIPE_ERR_NOT_INITIALIZED`; the documented metadata/lifecycle queries remain callable. The host should not call `TPipe_shutdown` more than once without an intervening `TPipe_init`.
4. **Finalized** — the host has called `TPipe_finalize` after `TPipe_shutdown`. Shared coroutine dispatcher workers are permanently stopped so the host may tear down the GraalVM isolate. `TPipe_init` cannot be called again in that process.

The host owns the transition between phases. TPipe does not auto-init on first call; explicit init is the contract.

## init

```c
TPipe_ErrorCode TPipe_init(
    const char* options_json
);
```

`options_json` is a UTF-8 JSON object owned by the host for the duration of the
call. The ABI does not retain the pointer. Pass `NULL` to accept all defaults.
The stable C header is the canonical declaration; this JSON form is used so the
entrypoint remains portable across the generated GraalVM isolate ABI.

```c
/* All fields are optional. */
{"processName":"TPipe-Embed-A","enableRemoteMemory":false,
 "enableTracing":false,"maxHandles":65536,"maxStringLength":16777216}
```

`maxStringLength` limits the UTF-8 byte length returned by one ABI string-output
operation, including callback-return strings. It is not an input-buffer limit;
input arguments are bounded by their host-provided C storage and the individual
entrypoint's validation contract.

The function:

1. Parses the JSON object. Malformed JSON or a wrong field type returns `TPIPE_ERR_INVALID_ARGUMENT`.
2. Idempotency check: returns `TPIPE_ERR_ALREADY_INITIALIZED` if already initialized.
3. Sets up `HandleRegistry`, `ErrorRegistry`, `CallbackRegistry`.
4. Calls `ProcessName.set(processName)`.
5. If `enableRemoteMemory`, registers the loopback Ktor memory endpoints on `TPIPE_HTTP_PORT` (default 8080).
6. If `enable_tracing`, installs the default `TraceConfig`.
7. Returns `TPIPE_OK`.

Calling `TPipe_init` is required by the supported embedding contract before feature operations, including handle creation and provider/container operations. A subset of pure factory routes currently permits pre-init allocation because initialization is not enforced uniformly at every internal bridge layer; those calls are not portable ABI behavior and do not receive init options. Only the documented metadata/lifecycle queries are supported before initialization. The recommendation is to call `TPipe_init` early in `main`.

## isInitialized

```c
int32_t TPipe_isInitialized(void);
```

Returns 1 if initialized, 0 if not. Cheap; safe to call before or after init.

## shutdown

```c
TPipe_ErrorCode TPipe_shutdown(void);
```

The function:

1. Iterates all live handles. Calls `release()` on each.
2. Flushes tracing, if enabled.
3. Closes the Ktor memory server, if enabled.
4. Returns `TPIPE_OK`.
5. Idempotency: if not initialized, returns `TPIPE_ERR_NOT_INITIALIZED` and is otherwise a no-op.

After `TPipe_shutdown`, the host may call `TPipe_init` again to bring the library back up. This is intended for test harnesses and dynamic-reload scenarios.

## finalize

```c
TPipe_ErrorCode TPipe_finalize(void);
```

`TPipe_finalize` is a terminal native-host lifecycle operation. It must be called only after
`TPipe_shutdown`, immediately before `graal_tear_down_isolate` (or
`graal_detach_all_threads_and_tear_down_isolate`). It stops the shared Kotlin coroutine
dispatchers used by provider servers such as TraceServer/Ktor. Unlike `TPipe_shutdown`, it is
not reversible and the host must not call `TPipe_init` again afterward.

## main

```c
int32_t TPipe_main(int32_t argc, char** argv);
```

Convenience entry point that wraps the standard library-mode `Application.main`. Parses args and dispatches to one of the stdio/http modes. Returns the process exit code. The host can call this if it wants to embed TPipe as a subprocess controller; most hosts will not need it.

## Process name and `ps` visibility

The process name set via `TPipe_init` flows into the `ProcessName.set` call at the top of `Application.main`. On Linux this is bounded to 15 bytes (TASK_COMM). The label should describe the embedding — e.g. `TPipe-Embed-A` for an embedding labeled "A". This makes the running process identifiable in `ps`, `top`, `htop`, and `killall`.

## Thread safety of lifecycle calls

`TPipe_init` and `TPipe_shutdown` are NOT thread-safe. The host must serialize them. Concurrent calls from multiple threads are undefined behavior; the recommended pattern is to call them from `main` before any other threads are spawned, and from a single shutdown handler at process exit.

## Error reporting during init

If `TPipe_init` fails partway, it cleans up after itself before returning. The host can call `TPipe_getLastError` to find out what failed.
