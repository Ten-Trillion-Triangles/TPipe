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

// STRING_STRING_CALLBACK variant for hosts with a distinct allocator domain.
uint64_t TPipe_RegisterLambdaWithResultDeallocator(
    int32_t kind,
    void (*function)(void),
    void* user_data,
    void (*result_deallocator)(void*, void*)
);

// Release a previously registered callback. Returns 1 if the token was found, 0 if not.
int32_t TPipe_ReleaseLambda(uint64_t token);
```

The `function` parameter is type-erased. The host's function signature depends on the `kind`. The ABI is responsible for knowing the signature and calling correctly. Mismatches are the host's bug; the ABI does not validate at the C type level because C has no way to do so portably.

## A worked example: streaming callback

Host wants streaming text from a Pipe. The flow:

```c
// 1. Define a callback with the right signature for STREAMING_TEXT.
void my_streaming_callback(uint64_t user_data, const char* chunk, size_t len) {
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

## Callback-return string ownership

`STRING_STRING_CALLBACK` returns a malloc-allocated, null-terminated UTF-8
pointer. TPipe copies it and calls libc `free()` before dispatch returns; the
callback must therefore return memory allocated by a malloc-compatible
allocator. A static, thread-local, or stack pointer is invalid for this kind.

Hosts whose allocator domain is not the image's libc lookup (for example an
instrumented or custom allocator) may register the callback with the additive
`TPipe_RegisterLambdaWithResultDeallocator` entry point. TPipe still copies the
result synchronously, then calls the supplied `void (*)(void*, void*)` deallocator
instead of libc `free()`. The original `TPipe_RegisterLambda` behavior is
unchanged when no deallocator is supplied; the custom deallocator is valid only
for `STRING_STRING_CALLBACK`, receives the exact registration `user_data` as
its second argument, and must release the exact returned pointer.

For PCP functions whose declared return type is
`com.TTT.Pipe.MultimodalContent`, hosts may instead use
`STRING_CONTENT_CALLBACK` (kind 36), whose callback receives the converted
named-argument JSON and returns a live CONTENT handle.
Returning that handle transfers its ownership to TPipe; after retaining the
underlying Kotlin object, TPipe releases the returned handle. A zero handle is
accepted only when the function signature declares a nullable return. The
binding rejects a callback kind that does not match the declared return type.

`STRING_NOARGS_CALLBACK` and `HANDLE_HANDLE_STRING_CALLBACK` return borrowed,
null-terminated UTF-8 pointers. Those pointers must remain valid until the
synchronous callback invocation returns; the ABI copies their bytes and does
not free them. Hosts should use thread-local or otherwise reentrant storage,
never temporary stack storage.

## Context persistence backend callback protocol

The optional process-wide `ContextPersistenceRegistry` can be backed by a C
host without changing TPipe's JVM `ContextPersistenceBackend` contract. Register
a `TPIPE_CALLBACK_KIND_STRING_STRING` callback, then pass its token and a UTF-8
backend id to `TPipe_ContextPersistenceRegistry_setBackendCallback`. This
legacy registration exposes only the eight base persistence methods. To opt
into selected optional contracts, use
`TPipe_ContextPersistenceRegistry_setBackendCallbackWithCapabilities` with any
combination of `TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_RESOURCE_METADATA` (1),
`..._QUERY` (2), and `..._LOCK` (4); unknown bits are rejected. This preserves
the JVM contract that a backend may implement any subset of these interfaces.
The token remains owned by the host. Clear or replace the backend before
unregistering that token. `getBackendIdJson` returns a JSON string or JSON
`null` using the standard output-buffer size query, and `clearBackend` is
idempotent.

Each backend method makes exactly one synchronous callback with a JSON request:

```json
{"operation":"getContextWindow","key":"page-key"}
{"operation":"putContextWindow","key":"page-key","value":{}}
{"operation":"deleteContextWindow","key":"page-key"}
{"operation":"listContextWindowKeys"}
{"operation":"getTodoList","key":"todo-key"}
{"operation":"putTodoList","key":"todo-key","value":{}}
{"operation":"deleteTodoList","key":"todo-key"}
{"operation":"listTodoListKeys"}
```

The `value` is the normal TPipe JSON representation of `ContextWindow` or
`TodoList`. A successful callback returns
`{"ok":true,"result":...}`. Gets return the serialized object or JSON `null`
for a missing key; puts return JSON `null`; deletes return a boolean; key lists
return arrays of strings. A failure returns
`{"ok":false,"error":"description"}`. A null callback pointer, invalid JSON,
missing/wrongly typed result, or failure envelope throws through TPipe's normal
persistence path; it is never converted into an empty value, a cache miss, or a
successful delete. The returned C string must follow the registered
`STRING_STRING_CALLBACK` allocator/deallocator contract because TPipe copies
and releases it synchronously.

When opted in, metadata requests use enum-name `kind` and storage `key`:

```json
{"operation":"getResourceMetadata","kind":"CONTEXT_WINDOW","key":"page-key"}
{"operation":"putResourceMetadata","kind":"CONTEXT_WINDOW","key":"page-key","value":{}}
{"operation":"deleteResourceMetadata","kind":"CONTEXT_WINDOW","key":"page-key"}
{"operation":"resourceExists","kind":"CONTEXT_WINDOW","key":"page-key"}
{"operation":"queryLorebook","key":"page-key","query":"...","minWeight":0,"requiredKeys":[],"aliasKeys":[],"extractRegex":""}
{"operation":"simulateLorebookTrigger","key":"page-key","text":"..."}
{"operation":"getLockKeys"}
{"operation":"isKeyLocked","key":"lore-key"}
{"operation":"isPageLocked","key":"page-key"}
{"operation":"addLock","request":{"key":"lore-key","pageKeys":"page-key","isPageKey":false,"lockState":true}}
{"operation":"removeLock","key":"lore-key"}
{"operation":"updateLockState","key":"lore-key","lockState":false}
```

Metadata get returns object or `null`; put returns `null`; delete returns
boolean; `resourceExists` returns `true`, `false`, or `null` (unknown). Query
returns an array of `LoreBookQueryResult` objects; trigger and lock-key queries
return string arrays. Lock checks and mutations return booleans, except
`addLock`, which returns `null`. Wrongly typed or malformed results still throw
instead of being coerced. If a capability is not selected, the adapter does
not implement its JVM interface: query falls back to TPipe's existing local
query path, lock operations retain their existing local-only behavior, and
scoped remote metadata operations fail closed as they do for any backend
without metadata support.

## Callback kinds — full list

| Kind | C signature | Used by |
|---|---|---|
| `TPIPE_CALLBACK_KIND_STREAMING_TEXT` | `void fn(uint64_t user_data, const char* chunk, size_t len)` | Pipe streaming output |
| `TPIPE_CALLBACK_KIND_STREAMING_REASONING` | same | Reasoning pipe streaming |
| `TPIPE_CALLBACK_KIND_PIPE_COMPLETION` | `void fn(uint64_t user_data, tpipe_handle_t pipe, tpipe_handle_t content)` | `pipeCompletionCallback` |
| `TPIPE_CALLBACK_KIND_PIPELINE_COMPLETION` | `void fn(uint64_t user_data, tpipe_handle_t pipeline, tpipe_handle_t content)` | `pipelineCompletionCallBack` |
| `TPIPE_CALLBACK_KIND_P2P_REQUEST` | `tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t request)` | P2P request handler |
| `TPIPE_CALLBACK_KIND_VALIDATION` | `int32_t fn(uint64_t user_data, tpipe_handle_t content)` | DITL validator (returns 1 = continue, 0 = abort) |
| `TPIPE_CALLBACK_KIND_TRANSFORMATION` | `tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t content)` | DITL transformation (returns new content handle) |
| `TPIPE_CALLBACK_KIND_STRING_CONTENT` | `tpipe_handle_t fn(uint64_t user_data, const char* arguments_json, size_t len)` | PCP callback returning structured `MultimodalContent` (owned CONTENT handle) |
| `TPIPE_CALLBACK_KIND_GENERIC` | `void fn(uint64_t user_data, void* data, size_t len)` | Escape hatch for ad-hoc use |

## Why this lives on the C side, not the Kotlin side

The user identified this correctly: function pointers are inherently a host-language concept. The C side stores the pointer; the Kotlin side never sees a function pointer value. The token is the bridge — it's just an integer that both sides can pass around.

This is also why this group is non-toggleable (`callbacks` is always on). The infrastructure is needed for many other features. If the host doesn't use it, the symbol table is slightly larger; that's the only cost.
