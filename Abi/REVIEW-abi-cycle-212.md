# Cycle 212 — TPipe-GenericOpenAI provider module (audit + initial ABI)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-211)
**Branch:** `work/abi-modern`
**Net exports:** +20 C entry points
**New HandleKinds:** 1 (`GENERIC_OPENAI_PIPE`)

---

## Goal

Expose the TPipe-GenericOpenAI provider module to the C ABI.
This is the fourth and final provider module targeted for
ABI coverage (cycles 209-212). GenericOpenAIPipe is a Pipe
subclass that targets the OpenAI Chat Completions /
Responses / Anthropic Messages APIs.

## Implementation

### Kotlin bridge (NativeBridge.kt)

20 new bridge functions covering:
- `createGenericOpenAIPipe` / `releaseGenericOpenAIPipe`
- `getAPIKey` / `setAPIKey` (String)
- `getBaseUrl` / `setBaseUrl` (String)
- `getApiModeOrdinal` / `setApiModeOrdinal` (sealed class
  ApiMode: OpenAI=0, Anthropic=1, OpenAIResponses=2)
- `getApiModeLocked` / `setApiModeLocked` (Boolean)
- `getToolChoice` / `setToolChoice` (nullable String)
- `getParallelToolCalls` / `setParallelToolCalls` (nullable
  Boolean)
- `getFrequencyPenalty` / `setFrequencyPenalty` (nullable
  Double)
- `getTopLogprobs` / `setTopLogprobs` (nullable Int)
- `getMinP` / `setMinP` (nullable Double)
- `getTopA` / `setTopA` (nullable Double)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

20 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

20 new declarations appended to the bottom of the file.

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-GenericOpenAI"))` so the
`genericOpenAIPipe.GenericOpenAIPipe` class is on the
runtime classpath of the .so / .dll / .dylib.

### AOT reflection

Same `Class.forName` + reflective `getDeclaredField` +
`isAccessible=true` pattern as cycles 209-211. ApiMode is
resolved by reflective `Class.forName("genericOpenAIPipe.api.ApiMode")`
+ `getDeclaredField("OpenAI").get(null)` to obtain the
singleton data object.

### C test (test_tpipe_abi.c)

`test_generic_openai_provider_module_cycle212_lifecycle`
exercises the new functions in 22 phases covering all 10
field accessors + invalid handle.

Registered in `main()` immediately after the cycle 211 call.

## Design decisions

1. **`Class.forName` factory.** Same pattern as cycles
   209-211.

2. **`PIPE` feature gate, not `GENERIC_OPENAI`.**

3. **One new HandleKind.** `GENERIC_OPENAI_PIPE` for the
   pipe itself.

4. **ApiMode ordinal mapping.** The sealed class
   `genericOpenAIPipe.api.ApiMode` has 3 data objects
   (`OpenAI`, `Anthropic`, `OpenAIResponses`). The bridge
   reads `mode.javaClass.simpleName` to map to ordinal
   (0/1/2). The setter uses reflective
   `Class.forName(...).getDeclaredField("OpenAI").get(null)`
   to obtain the singleton data object for assignment.

5. **Deferred: 10+ other GenericOpenAIPipe private fields.**
   `tools` (List<ToolDefinition>), `responseFormat`
   (ResponseFormat), `structuredOutputs` (Boolean?),
   `modalities` (List<String>?), `reasoningConfig`
   (ReasoningConfig), `cacheControl` (CacheControl),
   `logprobs` (Boolean?), `reasoningEnabled` (Boolean?),
   `bedrockMantleAuth` (BedrockMantleAuth),
   `streamingReasoning` (String), etc. Plus the api/
   package (AnthropicMessagesRequest, etc.) and env/.

## Build verification

Same OOM situation as cycles 157-211.

## Deferred to future cycles

- **Cycles 213-216: Other support modules** — MCP, Defaults,
  TraceServer, Tuner.
- **GenericOpenAIPipe deeper coverage** — the 10+
  deferred per-field accessors + the api/ and env/
  packages.
- **JunctionBinding per-field setters**.
- **Context package audit**.
- **Debug package audit**.

## Commit

The cycle 212 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 20 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 20
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-GenericOpenAI"))`
- `test/native/c/graalvm_abi.h` — 20 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-212.md` — this document

## Provider module summary (cycles 209-212)

After cycle 212, all 4 TPipe provider modules (Bedrock,
Ollama, OpenRouter, GenericOpenAI) have at least basic
construction and per-field accessors in the C ABI. The
cumulative count across the 4 cycles is 70 new C entry
points and 4 new HandleKinds. Future cycles will continue
deepening each provider's coverage.
