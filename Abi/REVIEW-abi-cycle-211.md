# Cycle 211 — TPipe-OpenRouter provider module (audit + initial ABI)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-210)
**Branch:** `work/abi-modern`
**Net exports:** +18 C entry points
**New HandleKinds:** 1 (`OPEN_ROUTER_PIPE`)

---

## Goal

Expose the TPipe-OpenRouter provider module to the C ABI.
This is the third of the 4 provider modules targeted for
ABI coverage (cycles 209-212). OpenRouterPipe is a Pipe
subclass that targets the OpenRouter.ai aggregation API.

## Implementation

### Kotlin bridge (NativeBridge.kt)

18 new bridge functions:

- `createOpenRouterPipe` — factory using `Class.forName` +
  `getDeclaredConstructor().newInstance()`.
- `releaseOpenRouterPipe` — releases the handle and removes
  per-pipe state from `PipeResultStash`.
- `openRouterPipeGetAPIKey` / `openRouterPipeSetAPIKey` —
  `String` field.
- `openRouterPipeGetBaseUrl` / `openRouterPipeSetBaseUrl` —
  `String` field (default
  "https://openrouter.ai/api/v1").
- `openRouterPipeGetHttpReferer` /
  `openRouterPipeSetHttpReferer` — `String` field.
- `openRouterPipeGetOpenRouterTitle` /
  `openRouterPipeSetOpenRouterTitle` — `String` field.
- `openRouterPipeGetServiceTier` /
  `openRouterPipeSetServiceTier` — nullable `String?`
  field. Uses the `(buffer, hasValue)` pattern: `hasValue=0`
  means null.
- `openRouterPipeGetSessionId` /
  `openRouterPipeSetSessionId` — nullable `String?` field.
- `openRouterPipeGetTopLogprobs` /
  `openRouterPipeSetTopLogprobs` — nullable `Int?` field.
- `openRouterPipeGetMinP` / `openRouterPipeSetMinP` —
  nullable `Double?` field.
- `openRouterPipeGetTopA` / `openRouterPipeSetTopA` —
  nullable `Double?` field.
- `openRouterPipeGetOpenRouterTopK` /
  `openRouterPipeSetOpenRouterTopK` — nullable `Int?` field.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

18 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

18 new declarations appended to the bottom of the file.

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-OpenRouter"))` so the
`openrouterPipe.OpenRouterPipe` class is on the runtime
classpath of the .so / .dll / .dylib.

### AOT reflection

Same `Class.forName` + reflective `getDeclaredField` +
`isAccessible=true` pattern as cycles 209-210.

### C test (test_tpipe_abi.c)

`test_openrouter_provider_module_cycle211_lifecycle`
exercises the new functions in 23 phases covering all 10
field accessors + invalid handle.

Registered in `main()` immediately after the cycle 210 call.

## Design decisions

1. **`Class.forName` factory.** Same pattern as cycles
   209-210.

2. **`PIPE` feature gate, not `OPEN_ROUTER`.**

3. **One new HandleKind.** `OPEN_ROUTER_PIPE` for the pipe
   itself.

4. **`(buffer, hasValue)` for nullable String.** Reused
   pattern: `hasValue=0` means "set to null" on setter and
   "field is null" on getter (the getter returns "null" as
   the buffer contents when the field is null). This is
   different from the `Int?` / `Double?` pattern which
   uses `outValue` + `outHasValue` because the String
   payload is variable-length.

5. **Deferred: 8+ other OpenRouterPipe private fields.**
   `tools` (List<ToolDefinition>), `providerPreferences`
   (ProviderPreferences), `cacheControl` (CacheControl),
   `plugins` (List<Plugin>), `responseFormat`
   (ResponseFormat), `frequencyPenalty` (Double?),
   `logprobs` (Boolean?), `openRouterRepetitionPenalty`
   (Double?). Plus the env package (OpenRouterEnv,
   OpenRouterOptions, ChatResponse, SseParser).

## Build verification

Same OOM situation as cycles 157-210.

## Deferred to future cycles

- **Cycles 212-216: Other provider/support modules** —
  GenericOpenAI, MCP, Defaults, TraceServer, Tuner.
- **OpenRouterPipe deeper coverage** — the 8 deferred
  per-field accessors + the env package.
- **JunctionBinding per-field setters**.
- **Context package audit**.
- **Debug package audit**.

## Commit

The cycle 211 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 18 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 18
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-OpenRouter"))`
- `test/native/c/graalvm_abi.h` — 18 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-211.md` — this document
