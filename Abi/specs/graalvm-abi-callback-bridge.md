# Callback Bridge — C Function Pointers into the JVM

**Status:** v2 spec. Implements the user's "function and method binding held on the C side" requirement.

## The problem

TPipe's Kotlin code uses `suspend` functions, lambdas, and function references throughout. From a C host's perspective, these are "the host wants to give TPipe a callback function." But the JVM cannot directly host a C function pointer; the only way to call into the C side from the JVM is via JNI's `RegisterNatives` mechanism, which requires a Java class with native methods.

Two cases:

1. **C-to-JVM (host calls TPipe, gets a callback fired during execution).** Example: a streaming callback during pipe execution. The host registers a C function pointer, passes a token, TPipe fires the function pointer as data arrives.
2. **JVM-to-C (TPipe calls into the host).** Same surface, different direction.

Both directions share the same mechanism: a callback registry. The C side stores the function pointer + token. The Kotlin/Native side, when it needs to fire the callback, looks up the registry by token and calls.

## The registry

```kotlin
package com.TTT.Native

object CallbackRegistry {
    private val nextToken = AtomicLong(1)
    private val callbacks = ConcurrentHashMap<Long, CallbackEntry>()

    data class CallbackEntry(
        val function: Long,        // Raw C function pointer (long on 64-bit)
        val userData: Long,        // Opaque user data the host passed at registration
        val kind: CallbackKind     // For type-safety
    )

    enum class CallbackKind {
        STREAMING_TEXT,         // void fn(long token, const char* chunk, size_t len)
        STREAMING_REASONING,    // same shape
        PIPE_COMPLETION,        // void fn(long token, tpipe_handle_t pipe, tpipe_handle_t content)
        PIPELINE_COMPLETION,    // same shape, content
        P2P_REQUEST,            // tpipe_handle_t fn(long token, tpipe_handle_t request)
        VALIDATION,             // int32_t fn(long token, tpipe_handle_t content) — returns 1/0
        TRANSFORMATION,         // tpipe_handle_t fn(long token, tpipe_handle_t content)
        GENERIC                 // void fn(long token, void* data, size_t len)
    }

    fun register(function: Long, userData: Long, kind: CallbackKind): Long {
        val token = nextToken.getAndIncrement()
        callbacks[token] = CallbackEntry(function, userData, kind)
        return token
    }

    fun lookup(token: Long): CallbackEntry? = callbacks[token]
    fun release(token: Long): Boolean = callbacks.remove(token) != null
    fun size(): Int = callbacks.size
}
```

The `nextToken` starts at 1 (token 0 is the "null" sentinel). Tokens are 64-bit and never reused within a single library load. After `TPipe_shutdown`, the registry is empty and token generation restarts at 1 on next `TPipe_init`.

## The C-side surface

```c
// Register a callback. Returns a non-zero token on success, 0 on failure.
// `kind` is one of TPIPE_CALLBACK_KIND_*.
uint64_t TPipe_RegisterLambda(
    int32_t kind,
    void (*function)(void),       // Type-erased; ABI knows the kind
    void* user_data
);

// Release a previously registered callback. Returns 1 if the token was found, 0 if not.
int32_t TPipe_ReleaseLambda(uint64_t token);
```

The `function` parameter is type-erased. The host's function signature depends on the `kind`. The ABI is responsible for knowing the signature and calling correctly. Mismatches are the host's bug; the ABI does not validate at the C type level because C has no way to do so portably.

## A worked example: streaming callback

Host wants streaming text from a Pipe. The flow:

```c
// 1. Define a callback with the right signature for STREAMING_TEXT.
void my_streaming_callback(uint64_t token, const char* chunk, size_t len) {
    fwrite(chunk, 1, len, stdout);
}

// 2. Register it. Get a token back.
uint64_t token = TPipe_RegisterLambda(
    TPIPE_CALLBACK_KIND_STREAMING_TEXT,
    (void(*)(void))my_streaming_callback,
    NULL  // user_data, optional
);

// 3. Pass the token to TPipe.
TPipe_ErrorCode err = TPipe_Pipe_setStreamingCallback(my_pipe_handle, token);

// 4. Execute. The callback fires as text streams in.
TPipe_Pipe_execute(my_pipe_handle, "Hello, world.");

// 5. Release when done.
TPipe_ReleaseLambda(token);
```

Internally, when TPipe's `streamingCallback` fires, the Kotlin side looks up the token in the registry, extracts the function pointer, and calls into native code via JNI's `RegisterNatives` mechanism. The C function is called with the original `user_data` plus the chunk data.

## Thread safety of callbacks

Callbacks fire on whatever thread the underlying TPipe operation is running on. The host is responsible for thread safety in the callback function. If a callback must access host state shared with other threads, the host must synchronize.

The C side of the registry (`CallbackRegistry` in Kotlin) uses a `ConcurrentHashMap`, so registration and lookup are thread-safe. The C function pointers themselves are not marshaled; the JNI native methods use `CallVoidMethod` / `CallObjectMethod` patterns that are thread-safe.

## Callback kinds — full list

| Kind | C signature | Used by |
|---|---|---|
| `TPIPE_CALLBACK_KIND_STREAMING_TEXT` | `void fn(uint64_t token, const char* chunk, size_t len)` | Pipe streaming output |
| `TPIPE_CALLBACK_KIND_STREAMING_REASONING` | same | Reasoning pipe streaming |
| `TPIPE_CALLBACK_KIND_PIPE_COMPLETION` | `void fn(uint64_t token, tpipe_handle_t pipe, tpipe_handle_t content)` | `pipeCompletionCallback` |
| `TPIPE_CALLBACK_KIND_PIPELINE_COMPLETION` | `void fn(uint64_t token, tpipe_handle_t pipeline, tpipe_handle_t content)` | `pipelineCompletionCallBack` |
| `TPIPE_CALLBACK_KIND_P2P_REQUEST` | `tpipe_handle_t fn(uint64_t token, tpipe_handle_t request)` | P2P request handler |
| `TPIPE_CALLBACK_KIND_VALIDATION` | `int32_t fn(uint64_t token, tpipe_handle_t content)` | DITL validator (returns 1 = continue, 0 = abort) |
| `TPIPE_CALLBACK_KIND_TRANSFORMATION` | `tpipe_handle_t fn(uint64_t token, tpipe_handle_t content)` | DITL transformation (returns new content handle) |
| `TPIPE_CALLBACK_KIND_GENERIC` | `void fn(uint64_t token, void* data, size_t len)` | Escape hatch for ad-hoc use |

## Why this lives on the C side, not the Kotlin side

The user identified this correctly: function pointers are inherently a host-language concept. The C side stores the pointer; the Kotlin side never sees a function pointer value. The token is the bridge — it's just an integer that both sides can pass around.

This is also why this group is non-toggleable (`callbacks` is always on). The infrastructure is needed for many other features. If the host doesn't use it, the symbol table is slightly larger; that's the only cost.
