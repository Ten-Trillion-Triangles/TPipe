# Initialization and Lifecycle

**Status:** v2 spec.

## Three lifecycle phases

1. **Static** — the .so is loaded by the host process. No TPipe code has run yet. Symbols are resolvable but cannot be called yet (every call returns `TPIPE_ERR_NOT_INITIALIZED`).
2. **Initialized** — the host has called `TPipe_init`. TPipe's static state is set up. Feature symbols are callable.
3. **Shutdown** — the host has called `TPipe_shutdown`. TPipe's static state is torn down. After this point, every call returns `TPIPE_ERR_NOT_INITIALIZED`. The host should not call `TPipe_shutdown` more than once without an intervening `TPipe_init`.

The host owns the transition between phases. TPipe does not auto-init on first call; explicit init is the contract.

## init

```c
TPipe_ErrorCode TPipe_init(
    const TPipe_InitOptions* options
);
```

`options` is a host-allocated struct. The ABI does not retain the pointer. Pass `NULL` to accept all defaults.

```c
typedef struct {
    int32_t struct_version;        // Set to TPIPE_INIT_OPTIONS_VERSION (1)
    const char* process_name;      // Optional. Used by ProcessName.set on the JVM side. If null, "TPipe" is used.
    int32_t enable_remote_memory;  // 0/1. If 1, the in-process memory server is enabled.
    int32_t enable_tracing;        // 0/1. Default 0.
    int32_t max_handles;           // Default 65536.
    int64_t max_string_length;     // Default 16MB.
    int32_t reserved[16];          // Zero-fill.
} TPipe_InitOptions;

#define TPIPE_INIT_OPTIONS_VERSION 1
```

The function:

1. Checks `struct_version`. Returns `TPIPE_ERR_INVALID_ARGUMENT` if it doesn't match.
2. Idempotency check: returns `TPIPE_ERR_ALREADY_INITIALIZED` if already initialized.
3. Sets up `HandleRegistry`, `ErrorRegistry`, `CallbackRegistry`.
4. Calls `ProcessName.set(options->process_name)`.
5. If `enable_remote_memory`, registers the Ktor memory endpoints.
6. If `enable_tracing`, installs the default `TraceConfig`.
7. Returns `TPIPE_OK`.

Calling `TPipe_init` is not strictly required for every feature — most are callable after the first `TPipe_<T>_create` even without init — but it is required to set the process name, enable remote memory, and enable tracing. The recommendation is to always call `TPipe_init` early in `main`.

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
