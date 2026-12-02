# Symbol Export Rules

**Status:** v2 spec.

## Naming

Every exported symbol has the form `TPipe_<Group>_<Method>`:

- `Group` is PascalCase. The group corresponds to a Kotlin class or set of related classes. Example groups: `Pipe`, `Pipeline`, `Context`, `Manifold`, `Junction`, `DistributionGrid`, `Splitter`, `Connector`, `P2P`, `MemoryServer`, `TPipeConfig`, `Trace`, `TruncationPreview`, `ReasoningRound`.
- `Method` is the Kotlin method name in `snake_case`. If the Kotlin method is `setSystemPrompt`, the symbol is `TPipe_Pipe_setSystemPrompt`.
- Getters are `TPipe_Foo_getBar`. If the Kotlin method is `getSystemPrompt`, the symbol is `TPipe_Pipe_getSystemPrompt`.
- Boolean getters are `TPipe_Foo_hasBar` or `TPipe_Foo_isBaz` matching the Kotlin naming. If the Kotlin method is `isReasoningEnabled`, the symbol is `TPipe_Pipe_isReasoningEnabled`. If it's `hasActiveJob`, the symbol is `TPipe_Pipe_hasActiveJob`.
- Setters are `TPipe_Foo_setBar`.
- Constructors are `TPipe_Foo_create`. Destructors are `TPipe_Foo_release`.
- Functions with a clear noun verb structure in Kotlin (like `addContextElement`) keep that order: `TPipe_Context_addContextElement`.

If a method name collides between overloaded Kotlin methods, append an `_<arity>` suffix: `TPipe_Context_addLoreBookEntry_2`, `TPipe_Context_addLoreBookEntry_3`. The C side dispatches on argument count.

## Visibility

Only public, callable-from-Java methods are exported. Private, internal, protected, and `@kotlin.PublishedApi internal` methods are not. Operator overloads, infix functions, and inline functions are not exported directly; only their conventional forms.

Companion-object methods and constants are exported as `TPipe_Foo_static_<Method>` and `TPipe_Foo_static_<NAME>`.

## Argument marshaling

| Kotlin type | C type | Notes |
|---|---|---|
| `String` (UTF-8) | `const char*` | Read-only. ABI copies. |
| `String` (mutable result) | `char*` buffer + `size_t*` capacity | See "String out parameters" below. |
| `Int` | `int32_t` | Direct. |
| `Long` | `int64_t` | Direct. |
| `Double` | `double` | Direct. |
| `Float` | `float` | Direct. |
| `Boolean` | `int32_t` (0/1) | `bool` from `<stdbool.h>` works too but `int32_t` is more portable across native ABIs. |
| `Unit` (return) | nothing | Returns are via the error code. |
| `T : Any` (object) | `tpipe_handle_t` | Opaque. |
| `List<T>` | `tpipe_array_t*` | See "Arrays" below. |
| `Map<K, V>` | `tpipe_map_t*` | See "Maps" below. |
| `enum class E` | `int32_t` ordinal | Plus a `TPipe_Foo_<EnumName>_name(int32_t ordinal)` for reverse lookup. |
| Sealed class / generic | `tpipe_handle_t` plus type info | Discriminated via runtime type. |
| `suspend` | marshaled to a callback | The ABI blocks the calling thread on the result. The callback model is described in `graalvm-abi-callback-bridge.md`. |
| `Flow<T>` | `TPipe_Stream_*` | Streaming handles. |
| Function reference / lambda | `TPipe_RegisterLambda` registration | See `graalvm-abi-callback-bridge.md`. |

## String out parameters

```c
// Get the system prompt. Buffer is host-allocated.
TPipe_ErrorCode TPipe_Pipe_getSystemPrompt(
    tpipe_handle_t pipe,
    char* buffer,
    size_t* buffer_size
);
```

- If `buffer == NULL`, `*buffer_size` is set to the required size (including null terminator). The function returns `TPIPE_OK` (the call "succeeded" — the host now knows the size).
- If `buffer != NULL` and `*buffer_size >= required_size`, the string is written and null-terminated. The function returns `TPIPE_OK`.
- If `buffer != NULL` and `*buffer_size < required_size`, `*buffer_size` is set to the required size and the function returns `TPIPE_ERR_BUFFER_TOO_SMALL`.

## Arrays

```c
typedef struct {
    void* data;           // Opaque. ABI-owned.
    size_t element_size;  // 1, 4, 8 for byte/int32/int64
    size_t length;        // Number of elements
    int32_t element_kind; // TPIPE_ARRAY_KIND_*
} tpipe_array_t;
```

The host never writes into `data`. The host reads elements by calling `TPipe_Array_get<Ty>` accessors. The array is freed by `TPipe_Array_release`.

`element_kind` is one of:

```c
#define TPIPE_ARRAY_KIND_BYTES   1
#define TPIPE_ARRAY_KIND_INT32   2
#define TPIPE_ARRAY_KIND_INT64   3
#define TPIPE_ARRAY_KIND_DOUBLE  4
#define TPIPE_ARRAY_KIND_FLOAT   5
#define TPIPE_ARRAY_KIND_STRING  6
#define TPIPE_ARRAY_KIND_HANDLE  7
```

## Maps

```c
typedef struct {
    void* data;
    size_t length;
} tpipe_map_t;
```

Maps are string-keyed for now. The host reads via `TPipe_Map_getValue(map, key) -> handle` and `TPipe_Map_getValueString(map, key) -> char*`. Iteration via `TPipe_Map_iterate` + `TPipe_MapIterator_next`.

## Error codes

```c
#define TPIPE_OK                              0
#define TPIPE_ERR_UNKNOWN                    -1
#define TPIPE_ERR_INVALID_HANDLE             -2
#define TPIPE_ERR_NULL_ARGUMENT              -3
#define TPIPE_ERR_BUFFER_TOO_SMALL           -4
#define TPIPE_ERR_INVALID_ARGUMENT           -5
#define TPIPE_ERR_OUT_OF_MEMORY              -6
#define TPIPE_ERR_FEATURE_DISABLED           -7   // The feature group is not compiled in
#define TPIPE_ERR_NOT_INITIALIZED            -8
#define TPIPE_ERR_ALREADY_INITIALIZED        -9
#define TPIPE_ERR_PROVIDER_ERROR           -100   // Underlying provider (LLM) error
#define TPIPE_ERR_TIMEOUT                  -101
#define TPIPE_ERR_RATE_LIMITED             -102
#define TPIPE_ERR_INVALID_STATE            -103   // Operation not valid in current state
#define TPIPE_ERR_NOT_SUPPORTED            -104
#define TPIPE_ERR_ACCESS_DENIED            -105   // ContextAccess denied the requested operation
#define TPIPE_ERR_PIPE_EXECUTION_FAILED    -200
#define TPIPE_ERR_PIPELINE_EXECUTION_FAILED -201
#define TPIPE_ERR_CONTEXT_OVERFLOW         -202
#define TPIPE_ERR_KILL_SWITCH_TRIPPED      -203
#define TPIPE_ERR_PCP_SECURITY_VIOLATION   -300
#define TPIPE_ERR_PCP_EXECUTION_FAILED     -301
#define TPIPE_ERR_P2P_CONNECTION_FAILED    -400
#define TPIPE_ERR_P2P_DISCOVERY_FAILED     -401
#define TPIPE_ERR_P2P_AUTH_FAILED          -402
```

The string for each error is available via `TPipe_errorString(code)`. The last error in the current thread is available via `TPipe_getLastError` (returns a JSON string with code, message, and stack-trace-lite).

## @CEntryPoint declarations

```java
@CEntryPoint(name = "TPipe_Pipe_execute")
@CEntryPointOptions(version = 1)
public static CInt TPipe_Pipe_execute(IsolateThread thread, TPipeHandle pipe, ...) {
    if (!TpipeAbiFeatures.PIPE) return TPipe_ErrorCode.FEATURE_DISABLED.value;
    try {
        // ... actual implementation
    } catch (Throwable t) {
        return TPipe_ErrorCode.capture(thread, t).value;
    }
}
```

The `if (!TpipeAbiFeatures.PIPE)` check is the defensive feature-toggle gate for an enabled entrypoint. The bootstrap generator removes disabled-group annotations before Java compilation, so excluded groups are physically absent from the native shared library; enabled groups still return `TPIPE_ERR_FEATURE_DISABLED` if a defensive gate is reached in a mismatched build.

## Reserved names

The following names are reserved and will never be TPipe feature symbols:

- `TPipe_init`, `TPipe_shutdown`, `TPipe_finalize`, `TPipe_isInitialized`, `TPipe_main` — lifecycle
- `TPipe_getVersion`, `TPipe_getCapabilities` — metadata
- `TPipe_getLastError`, `TPipe_errorString` — error reporting
- `TPipe_RegisterLambda`, `TPipe_ReleaseLambda` — callback bridge
- `TPipe_Array_*`, `TPipe_Map_*`, `TPipe_MapIterator_*` — collection handles
- `TPipe_free` — frees an ABI-allocated string/buffer
- `TPipe_Result_*` — async result handles
- Anything starting with `TPipe_internal_` — internal symbols not part of the public surface
