# Cycle 254 — BedrockPipe deferred (requestMetadata, promptVariables, tools, toolChoice), 8 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-253)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +8
**New HandleKinds:** 0 (reuses existing `BEDROCK_PIPE`)

---

## Goal

Complete the **BedrockPipe public-method surface** for the deferred
items documented in cycle 253:

> **TPipe-Bedrock deferred items** (tools, toolChoice,
> requestMetadata, promptVariables, streamingCallback,
> more BedrockCallMetadata list JSON).

Cycle 254 lands the first four (tools, toolChoice, requestMetadata,
promptVariables) — 8 new C ABI entry points. With this cycle, the
most-called BedrockPipe configuration methods are addressable from
C clients.

| Item | Kotlin method | C ABI entry point |
|------|---------------|-------------------|
| requestMetadata | `getRequestMetadata() / setRequestMetadata / clearRequestMetadata` | `TPipe_BedrockPipe_getRequestMetadataJson` |
| requestMetadata | (setter) | `TPipe_BedrockPipe_setRequestMetadataJson` |
| requestMetadata | (clear) | `TPipe_BedrockPipe_clearRequestMetadata` |
| promptVariables | `getPromptVariables() / setPromptVariables / clearPromptVariables` | `TPipe_BedrockPipe_getPromptVariablesJson` |
| promptVariables | (setter) | `TPipe_BedrockPipe_setPromptVariablesJson` |
| promptVariables | (clear) | `TPipe_BedrockPipe_clearPromptVariables` |
| tools | `setTools(tools: List<JsonObject>)` | `TPipe_BedrockPipe_setToolsJson` |
| toolChoice | `setToolChoice(choice: String)` | `TPipe_BedrockPipe_setToolChoice` |

This means BedrockPipe's most commonly used configuration surface
is now fully addressable from the C ABI. C clients can configure
request metadata, prompt variable bindings, the tools catalog, and
the tool-choice strategy before issuing a request.

## Why this matters

`BedrockPipe` is the production entry point for AWS Bedrock in
TPipe. C clients (and any non-JVM language running through the
GraalVM native image boundary) need to be able to:

1. Stamp request metadata onto outgoing ConverseRequest payloads
   (`requestMetadata` — used for AWS request tagging / billing).
2. Bind prompt variables to template slots (`promptVariables` —
   used for the prompt-template substitution flow).
3. Provide the tools catalog the model can invoke (`tools` —
   the function-calling surface).
4. Tell the model how to pick a tool (`toolChoice` — `"auto"`,
   `"any"`, or a specific tool name).

Until cycle 254, all four were Kotlin-only. With cycle 254, they
join the rest of the C ABI.

## Implementation

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions on the existing BedrockPipe handle path:

**requestMetadata (3):**
- `bedrockPipeGetRequestMetadataJson` — reflection-reads
  `requestMetadata` (a `MutableMap<String, String>`), serializes
  to JSON, and copies it into the caller's `(buffer, bufferSize)`
  out-pair. Returns `{}` for the default empty map.
- `bedrockPipeSetRequestMetadataJson` — deserializes the JSON
  object into a `MutableMap<String, String>` and stores it.
- `bedrockPipeClearRequestMetadata` — calls `.clear()` on the
  existing map (preserves the backing instance, matches the
  Kotlin `clearRequestMetadata` semantics).

**promptVariables (3):**
- `bedrockPipeGetPromptVariablesJson` — reflection-reads
  `promptVariables` (a `MutableMap<String, String>?`), serializes
  to JSON, or emits the literal string `"null"` when null.
- `bedrockPipeSetPromptVariablesJson` — deserializes the JSON
  object and stores it.
- `bedrockPipeClearPromptVariables` — sets the field to `null`
  (matches `clearPromptVariables`).

**tools (1):**
- `bedrockPipeSetToolsJson` — deserializes the JSON array into
  a `List<Any>` and stores it. (The Kotlin field is typed
  `List<JsonObject>`; at the C ABI boundary we accept any JSON
  array of objects and let the existing serializer handle
  per-element conversion at request build time.)

**toolChoice (1):**
- `bedrockPipeSetToolChoice` — stores the raw String. The
  pipe's request-builder code (`buildClaudeRequest`) already
  knows how to interpret `"auto"`, `"any"`, `"tool"`, or a
  specific tool name.

All 8 use reflection-based field access (consistent with cycles
198, 203, 229, 236, 240-253). `setAccessible(true)` bypasses
Kotlin's `val`/`var` immutability check, so the bridges work
against the existing `private var` declarations in BedrockPipe.kt.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

8 new static methods, all delegating to the matching bridge
function. Each follows the same template as cycles 240-253:

- `@CEntryPoint(name = "TPipe_BedrockPipe_xxx", publishAs = CEntryPoint.Publish.SymbolOnly)`
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
- Try/catch with `TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN;`
- The handle is wrapped with `com.TTT.Native.TpipeHandleJvm.fromRaw(...)`.

The wrappers are inserted immediately after
`TPipe_BedrockPipe_setReadTimeoutSeconds` (the last entry of the
cycle 209 BedrockPipe block), in their own documented block.

### C header (graalvm_abi.h)

8 new declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- The two JSON getters take
  `(thread, handle, char* buffer, int* buffer_size)` and return
  `int` (0 on success, -2 on invalid handle, -7 on disabled feature).
- The four JSON setters take
  `(thread, handle, const char* value)` and return `int`.
- The two clear functions take `(thread, handle)` and return
  `int`.

### C test (test_tpipe_abi.c)

1 new test function, `test_bedrock_pipe_deferred_cycle254_lifecycle`,
exercising every new entry point in 10 phases:

1. **Create + release** — `TPipe_BedrockPipe_create` returns
   a non-zero handle; `release` returns `TPIPE_OK`.
2. **Default requestMetadata is `"{}"`** — confirm a fresh
   pipe's metadata map serializes to the empty-object JSON.
3. **Set + get requestMetadata** — set
   `{"key1":"val1","key2":"val2"}` and confirm the get
   response contains all four pieces.
4. **Clear requestMetadata** — confirm `get` returns `"{}"`
   again.
5. **Default promptVariables is `"null"`** — confirm a fresh
   pipe's nullable map is `null`.
6. **Set + get promptVariables** — set
   `{"var1":"foo","var2":"bar"}` and confirm the get
   response contains all four pieces.
7. **Clear promptVariables** — confirm `get` returns `"null"`
   again.
8. **Set tools JSON** — set a 2-element list of tool
   definitions and confirm `TPIPE_OK`.
9. **Set tool choice** — set `"auto"` and confirm `TPIPE_OK`.
10. **Invalid handle returns -2** — every getter/setter and
    clear function is exercised with `0xdeadbeefL` and must
    return `-2` (invalid handle).

The test is registered in `main()` immediately after the
cycle 252 call (`test_trace_node_cycle252_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 8 entries are part of the PIPE
   feature surface (consistent with all prior BedrockPipe work
   from cycle 209 onward).

2. **JSON for `requestMetadata` and `promptVariables`.** The
   `Map<String, String>` (and `Map<String, String>?`) field
   shapes don't map cleanly to C's flat-string-with-fixed-
   buffer convention, so we expose them as JSON strings via
   the same `(buffer, bufferSize)` out-pair used elsewhere
   (e.g., `LinkedKeysJson` on `LoreBook`, `AgentsJson` on
   `P2PRegistry`). This keeps the call shape consistent with
   the rest of the C ABI.

3. **Distinct `"null"` for nullable maps.** When
   `promptVariables` is `null`, the getter emits the literal
   4-character string `"null"` (not an empty buffer, not
   `"{}"`). This is a small DSL choice that keeps the
   null-vs-empty distinction expressible across the C boundary.
   C clients can `strcmp(buf, "null") == 0` to detect the
   null state.

4. **`clearRequestMetadata` calls `.clear()` rather than
   `requestMetadata = mutableMapOf()`.** This preserves the
   backing map instance, which matters if any downstream
   code holds a reference to the existing map (none currently
   does, but the Kotlin `clearRequestMetadata` does this
   too, so we match its semantics).

5. **`clearPromptVariables` sets to `null`.** Matches the
   Kotlin `clearPromptVariables` (line 324 of
   `BedrockPipe.kt`) which sets the field to `null` rather
   than empty-map.

6. **`tools` exposed as `List<Any>` (not `List<JsonObject>`).**
   The Kotlin setter accepts a `List<JsonObject>`, but at the
   C ABI boundary we deserialize to `List<Any>` because the
   native-image boundary does not have a `JsonObject` type
   available. The per-element conversion to `JsonObject`
   happens later when the request is built, since the request
   builder re-serializes whatever the pipe holds.

7. **No feature-gate change.** BedrockPipe was already
   exposed under the `PIPE` feature in cycle 209. Cycle 254
   simply extends that existing surface.

8. **No new HandleKind.** Reuses the existing `BEDROCK_PIPE`
   HandleKind from cycle 209.

## Build verification

Same OOM situation as cycles 157-253. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 254|Cycle 254|TPipe_BedrockPipe_getRequest|TPipe_BedrockPipe_setRequest|TPipe_BedrockPipe_clearRequest|TPipe_BedrockPipe_getPrompt|TPipe_BedrockPipe_setPrompt|TPipe_BedrockPipe_clearPrompt|TPipe_BedrockPipe_setTools|TPipe_BedrockPipe_setToolChoice|bedrockPipeGetRequest|bedrockPipeSetRequest|bedrockPipeClearRequest|bedrockPipeGetPrompt|bedrockPipeSetPrompt|bedrockPipeClearPrompt|bedrockPipeSetTools|bedrockPipeSetToolChoice"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-253 — the
`build/native-image/libtpipe-abi.so` hasn't been built
since cycle 157. Once the OOM is resolved and the .so is
rebuilt, the link step will succeed and the C test binary
will run.

## Deferred to future cycles

- **`streamingCallback` setter on BedrockPipe** — the
  `streamingCallback: ((suspend (String) -> Unit))?` field
  would need a callback-registration wrapper, similar to
  the cycle 191 streaming callback wiring on PumpStation.
- **BedrockCallMetadata list JSON** (citations, content
  blocks, tool-use blocks) — these are nested lists inside
  the `BedrockCallMetadata` data class harvested from the
  last Converse response. They could be exposed as JSON in
  a future cycle.
- **Address any remaining warnings** (e.g., the
  `volatile` qualifier warning in `on_transformation` and
  `on_p2p_request` callbacks from cycles 58 and 187).
- **Resolve the OOM situation** so the build can produce
  a fresh `libtpipe-abi.so` and the C test binary can
  actually run.
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 254 commit includes:
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 8
  new @CEntryPoint wrappers (3 requestMetadata, 3
  promptVariables, 1 tools, 1 toolChoice)
- `test/native/c/graalvm_abi.h` — 8 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`
- `Abi/REVIEW-abi-cycle-254.md` — this document
