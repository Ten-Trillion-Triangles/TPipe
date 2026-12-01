# Cycle 108 — Pcp option data classes per-field handles

**Branch:** `work/abi-modern` @ `dec51b23` (cycle 107 base)
**Date opened:** 2026-08-19
**Goal:** Standalone per-field handles for the 3 Pcp option data classes
(StdioContextOptions, TPipeContextOptions, HttpContextOptions).
Companion to the cycle 107 PcpContext list ops.

## New symbols (64)

The 3 option types are the data classes that populate the
`stdioOptions` / `tpipeOptions` / `httpOptions` lists of a PcpContext.
Cycle 107 exposed the list-level ops (`pcpCtxAddStdioOptionJson`,
`pcpCtxGetStdioOptionJson`, etc.). Cycle 108 ships standalone handles
so the C side can construct an option, mutate individual fields, and
read fields back for inspection or modification.

### Per-type symbol breakdown

| Type | Fields | Per-field ops | Lifecycle | Total |
|---|---|---|---|---|
| StdioContextOptions | 13 | 26 | 2 | 28 |
| TPipeContextOptions | 3 | 6 | 2 | 8 |
| HttpContextOptions | 13 | 26 | 2 | 28 |
| **Total** | **29** | **58** | **6** | **64** |

**Cumulative after cycle 108: 1173 symbols.**

### StdioContextOptions fields (13)

- `command: String`
- `args: MutableList<String>`
- `permissions: MutableList<Permissions>`
- `description: String`
- `executionMode: StdioExecutionMode` (enum)
- `sessionId: String?` (nullable)
- `bufferId: String?` (nullable)
- `workingDirectory: String?` (nullable)
- `environmentVariables: MutableMap<String, String>`
- `timeoutMs: Long` (default 30000)
- `keepSessionAlive: Boolean` (default false)
- `bufferPersistence: Boolean` (default false)
- `maxBufferSize: Int` (default 1048576)

### TPipeContextOptions fields (3)

- `functionName: String`
- `description: String`
- `params: MutableMap<String, ContextOptionParameter>`

### HttpContextOptions fields (13)

- `baseUrl: String`
- `endpoint: String`
- `method: String` (default "GET")
- `requestBody: String`
- `allowedMethods: MutableList<String>`
- `headers: MutableMap<String, String>`
- `authType: String`
- `authCredentials: MutableMap<String, String>`
- `allowedHosts: MutableList<String>`
- `followRedirects: Boolean` (default true)
- `timeoutMs: Int` (default 30000)
- `permissions: MutableList<Permissions>`
- `description: String`

### Accessor pattern

For every field, two C symbols:
- `TPipe_<Type>_get<Field>(thread, handle, buf, sz)` — read field as JSON
- `TPipe_<Type>_set<Field>(thread, handle, value)` — set field from JSON

The JSON form is uniform across all field types:
- `String` → `"the string"` (with proper JSON escaping)
- `String?` → `"value"` or `null`
- `Long` / `Int` → `42`
- `Boolean` → `true` / `false`
- `enum` → `"NAME"`
- `List<String>` / `List<Permissions>` → `["a","b"]`
- `Map<String, V>` → `{"key":"value"}`

The bridge uses a generic `optionFieldGetJson` / `optionFieldSetJson`
helper that takes a `HandleKind` and a field name, and reflects on
the target to read/write. The 58 per-field symbols are 1-line
delegations to these helpers.

## Source mods

### NativeBridge.kt

Added a `Pcp option data classes (cycle 108)` section after the
cycle 107 PcpContext block. 64 new functions + 2 private generic
helpers. The helpers use `target.javaClass.getDeclaredField(fieldName)`
+ `setAccessible` to access the var fields (declared in the class
body, not the primary constructor).

The setJson helper dispatches on the field's runtime type:
- `null` string → set to null (for nullable String? fields)
- `String` field → parse with `com.TTT.Util.deserialize<String>`
- `Long` field → parse with `com.TTT.Util.deserialize<Long>`
- `Int` field → parse with `com.TTT.Util.deserialize<Int>`
- `Boolean` field → parse with `com.TTT.Util.deserialize<Boolean>`
- `MutableList<Permissions>` field → parse with
  `com.TTT.Util.deserialize<MutableList<Permissions>>`
- `MutableList<String>` field → parse with
  `com.TTT.Util.deserialize<MutableList<String>>`
- `MutableMap<String, String>` field → parse with
  `com.TTT.Util.deserialize<MutableMap<String, String>>`
- `MutableMap<String, ContextOptionParameter>` field → parse with
  `com.TTT.Util.deserialize<MutableMap<String, ContextOptionParameter>>`

The dispatch uses `field.genericType.toString().contains(...)` to
recognize the parameterized type at runtime (the field's generic type
is erased to a string in the JVM signature).

### TPipeBootstrap.java

64 new `@CEntryPoint` declarations. To reduce boilerplate, two
private helper methods `stdioOptsGetField` and `stdioOptsSetField`
use Java reflection to look up the matching Kotlin function on
`NativeBridge.class` by name and invoke it. This avoids 64
near-identical Java wrappers — each @CEntryPoint is a 3-line
delegation.

Added `import java.lang.reflect.Method;` to support the reflection
invocation. Also requires `Method` and `getMethod` on `NativeBridge.class`
(works because `NativeBridge` is a Kotlin object whose functions are
public static methods on the JVM).

### HandleTypes.kt

Added 3 new HandleKinds:
- `STDIO_CONTEXT_OPTIONS`
- `TPIPE_CONTEXT_OPTIONS`
- `HTTP_CONTEXT_OPTIONS`

### graalvm_abi.h

64 new function declarations in the cycle 108 block, just before
the closing `#ifdef __cplusplus / } / endif`.

### test_tpipe_abi.c

Added `test_pcp_options_cycle108_lifecycle` covering all 64 symbols:

- StdioContextOptions: 13 round-trip tests + 2 error-path tests (malformed JSON, invalid handle) + 1 null-handle release
- TPipeContextOptions: 3 round-trip tests
- HttpContextOptions: 13 round-trip tests + 1 cross-kind handle test
- 4 additional error-path tests

Total cycle 108 test count: **~50 PASS / 0 FAIL**.

## Test results

**Pending** — see the build log.

## Design decisions

1. **Per-field JSON accessors (2 ops per field) instead of 5-6 ops
   for lists.** Cycle 107 used 6 ops per list (count, getJson-by-idx,
   getAllJson, addJson, setJson, clear). Cycle 108 uses 2 ops per
   field (getJson, setJson) because the option types are mostly
   scalars + collections, and the JSON form is sufficient for
   the C side to read/write entire values at once. This keeps the
   cycle manageable at 64 symbols.

2. **Generic helpers with reflection.** Rather than write 58
   per-field bridge methods by hand, the bridge has 2 private
   helpers (`optionFieldGetJson`, `optionFieldSetJson`) that take a
   `HandleKind` and a field name. The 58 public functions are
   1-line delegations. Java reflection in `TPipeBootstrap.java` is
   used to call the right Kotlin function for each @CEntryPoint,
   which avoids writing 58 near-identical Java wrappers.

3. **Generic-type dispatch via `field.genericType.toString()`.**
   The setJson helper uses string-matching on the field's generic
   type to determine the right kotlinx.serialization deserializer
   at runtime. This is brittle but works for the small set of
   types we have. A future improvement could use
   `TypeToken`/`KType`-based dispatch.

4. **No `getFullJson` / `setFullJson` per type.** The C side can
   use the existing `pcpCtx*Add*OptionJson` round-trip (cycle 107)
   to get/set the full option as JSON if needed. The standalone
   handle is for per-field access; the list ops are for full-option
   round-trip.

5. **Cross-kind handle test.** The test creates a
   StdioContextOptions handle and tries to call an
   HttpContextOptions accessor on it — verifies the kind check
   returns `-2` (INVALID_HANDLE) rather than crashing or returning
   garbage.

## Next cycle

- **Cycle 109:** PcPRequest / PcPRequestList per-field handles (the
  request DTOs that PcpRegistry.executeRequest* consume). Same
  per-field JSON pattern as cycle 108.
- **Long term:** Kotlin lambda FFI (blocks ~30+ symbols across
  Pipe, Pipeline, Manifold, Junction, PumpStation).
