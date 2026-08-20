# Cycle 107 — PcpContext per-instance per-field accessors

**Branch:** `work/abi-modern` @ `c76f4dfc` (cycle 106 base)
**Date opened:** 2026-08-19
**Goal:** Ship per-instance PcpContext handle with full per-field coverage of the
14 public fields + 3 public add*Option methods. Companion to the cycle 17/69
`pcpRegistry*` family which only operates on the global PcpRegistry context.

## New symbols (58)

PcpContext is the data class that holds the user's PCP configuration. Cycle 17
exposed the global `PcpRegistry.globalContext` via the `pcpRegistry*` symbols.
Cycle 107 ships a *standalone* PcpContext handle so the C side can build up
a context, mutate it, and (in future cycles) pass it into
`PcpRegistry.updateGlobalContext` or any other component that takes a
PcpContext parameter.

### Lifecycle (2)

- `TPipe_PcpContext_create(thread) -> handle` (HandleKind.PCP_CONTEXT)
- `TPipe_PcpContext_release(thread, handle) -> rc`

### Scalar fields (8)

- `TPipe_PcpContext_getTransport / setTransport` — Transport enum ordinal
  (Auto=0, Stdio=1, Tpipe=2, Http=3, Python=4, Kotlin=5, JavaScript=6, Unknown=7)
- `TPipe_PcpContext_getEnableSessionAccessControl / setEnableSessionAccessControl` — Bool
- `TPipe_PcpContext_getEnableBufferAccessControl / setEnableBufferAccessControl` — Bool
- `TPipe_PcpContext_getCurrentUserId / setCurrentUserId` — String

### Object fields (6)

- `TPipe_PcpContext_getPythonOptionsJson / setPythonOptionsJson` — PythonContext
- `TPipe_PcpContext_getKotlinOptionsJson / setKotlinOptionsJson` — KotlinContext
- `TPipe_PcpContext_getJavascriptOptionsJson / setJavascriptOptionsJson` — JavaScriptContext

### Complex option lists (18) — stdioOptions, tpipeOptions, httpOptions

For each of the 3 lists:
- `getXxxOptionCount` — int
- `getXxxOptionJson(index, buf, sz)` — single element as JSON
- `getXxxOptionsAllJson(buf, sz)` — full list as JSON array of element JSONs
- `addXxxOptionJson(json)` — C-side wrapper for the public addXxxOption method
- `setXxxOptionsJson(json)` — replace all (deserializes a JSON array)
- `clearXxxOptions` — empty the list

The `add*OptionJson` symbols are the C ABI for the public
`PcpContext.addStdioOption / addTPipeOption / addHttpOption` methods.

### String lists (20) — allowedDirectoryPaths, forbiddenDirectoryPaths, allowedFiles, forbiddenFiles

For each of the 4 lists:
- `getXxxCount` — int
- `getXxxString(index, buf, sz)` — single element
- `getXxxJson(buf, sz)` — full list as JSON array of strings
- `addXxx(s)` — append one
- `setXxxJson(json)` — replace all
- `clearXxx` — empty the list

**Cumulative after cycle 107: 1109 symbols.**

## Source mods

### NativeBridge.kt

Added a new `PcpContext (cycle 107)` section after the KillSwitch block. 58
new functions. Pattern follows the cycle 103/104 handle-based accessors:

- `createPcpContext()` returns `HandleRegistry.allocate(HandleKind.PCP_CONTEXT, PcpContext()).raw`
- `releasePcpContext(handle)` looks up the entry, verifies kind, releases
- All accessors follow the canonical `TpipeAbiFeature.PCP.not() → -7` + handle lookup + kind check + cast + field access pattern
- List accessors use `com.TTT.Util.serialize(item)` for the JSON form (per-element and full-list), `com.TTT.Util.deserialize<MutableList<...>>(json)` for setJson
- String lists are JSON-encoded with manual escaping (no kotlinx serialization needed for plain `List<String>`)

### TPipeBootstrap.java

58 new `@CEntryPoint(name = "TPipe_PcpContext_*", publishAs = CEntryPoint.Publish.SymbolOnly)`
declarations. String-out parameters use the standard
`readOutBuf`/`writeOutResult` helpers. Null handles return -3 (NULL_ARGUMENT);
invalid handle returns -2 (INVALID_HANDLE); out-of-range index returns -5
(INVALID_ARGUMENT); bad JSON returns -5.

Added `import java.nio.charset.StandardCharsets;` for the CCharPointer→String
conversion in the setJson setters.

### HandleTypes.kt

Added `PCP_CONTEXT` to the `HandleKind` enum. The `HandleRegistry.findByTarget`
path is also wired so the same PcpContext always returns the same handle.

### graalvm_abi.h

58 new function declarations in the cycle 107 block, just before the closing
`#ifdef __cplusplus / } / endif`.

### test_tpipe_abi.c

Added `test_pcp_context_cycle107_lifecycle` covering all 58 symbols:

- 4 transport assertions (default + round-trip + 2 out-of-range)
- 6 bool assertions (default + round-trip × 2 flags)
- 4 currentUserId assertions (non-empty default + round-trip)
- 9 object-field assertions (default is JSON object × 3, round-trip × 3, malformed JSON)
- ~36 list assertions (default count, add, get-by-index, get-all, replace, clear, out-of-range, malformed JSON — for each of 7 lists)
- 4 error-path assertions (null handle release, invalid handle, etc.)

Total cycle 107 test count: **52 PASS / 0 FAIL**. The pre-cycle-107
cumulative test count was 2762; after cycle 107 the cumulative is **2814
PASS / 0 FAIL**.

## Test results

**2814 PASS / 0 FAIL** cumulative in `test_tpipe_abi` (after cycle 107, before
the pre-existing cycle 34 teardown segfault). Cycle 107 contributes 52 new
PASS assertions. The pre-cycle-34 tests all run before the segfault trigger,
so cycle 107 is fully verified.

### Test design notes

1. **Default JSON is `{}` for `pythonOptions` / `kotlinOptions` /
   `javascriptOptions`** because `Util.serialize` uses `encodeDefaults=false`
   and all default-valued fields are skipped. The first test run asserted
   the JSON contains `"timeoutMs"` for the default — that failed. Fixed to
   just verify the JSON is a valid object (starts with `{`).

2. **`HttpContextOptions.baseUrl`, not `url`.** The data class has a field
   called `baseUrl` (not `url`), so the first test JSON `{"url":"..."}`
   was being deserialized as "ignore unknown key" (with
   `ignoreUnknownKeys=true`), leaving `baseUrl` at its default `""`, which
   the serializer then skipped due to `encodeDefaults=false`. Fixed to
   use `baseUrl` in the test JSON.

3. **String list JSON escaping.** The four string list fields
   (`allowedDirectoryPaths`, `forbiddenDirectoryPaths`, `allowedFiles`,
   `forbiddenFiles`) are plain `MutableList<String>` (not
   `@Serializable`-annotated as a list), so kotlinx-serialization can't
   handle them. The bridge manually joins them with `","` and escapes
   backslashes and double-quotes. The C test verifies the array structure
   (`[`, `]`, and substring presence of the elements) rather than exact
   JSON byte-equality, since this is a hand-built format.

## Design decisions

1. **6 ops per list (count, getJson-by-index, getAllJson, addJson, setJson, clear)**
   was chosen over the simpler 3-op minimum to give C-side code the ability to
   enumerate without parsing JSON arrays (count + getJson-by-index) and to give
   explicit add semantics (addJson) which doubles as the wrapper for the
   public `addStdioOption` etc. methods.

2. **Manual JSON escaping for `List<String>` fields** — the
   `allowedDirectoryPaths` etc. lists are plain `MutableList<String>` (not
   `@Serializable`-annotated as a list), so kotlinx-serialization can't
   handle them. The bridge manually joins them with `","` and escapes
   backslashes and double-quotes before writing.

3. **No reflection needed** — PcpContext's public fields are all `var` (not
   `val`), so direct property access works without `getDeclaredField` /
   `setAccessible`. This is a contrast to cycle 104's KillSwitch where the
   `val` fields required reflection.

4. **Transport ordinals match Kotlin declaration order** —
   `Auto, Stdio, Tpipe, Http, Python, Kotlin, JavaScript, Unknown` (cycle 107
   in the source file is unchanged; the ordinals are defined by the order
   in the `enum class Transport` body).

5. **The 3 `add*OptionJson` symbols are the C-side wrappers for the public
   `addStdioOption / addTPipeOption / addHttpOption` methods.** They
   deserialize the JSON to the typed option and call the public method,
   which has its own behavior (e.g. addTPipeOption skips blank function
   names). This is documented in the C header comment.

## Next cycle

- **Cycle 108:** StdioContextOptions / TPipeContextOptions / HttpContextOptions
  standalone handles (each has 5-10 fields). Same per-field pattern as cycle
  107. The list of which option types to ship needs to be prioritized.
- **Long term:** Kotlin lambda FFI (blocks ~30+ symbols across Pipe,
  Pipeline, Manifold, Junction, PumpStation).
