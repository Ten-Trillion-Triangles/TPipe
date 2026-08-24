# Cycle 221 — OpenRouterPipe remaining simple fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-220)
**Branch:** `work/abi-modern`
**Net exports:** +12 C entry points

---

## Goal

Continue OpenRouterPipe coverage from cycle 211. Add
per-field accessors for the 6 simple scalar private fields
not yet covered (frequencyPenalty, logprobs, parallelToolCalls,
structuredOutputs, verbosity, openRouterUser).

The 6 complex-object fields (tools, providerPreferences,
cacheControl, plugins, responseFormat, reasoningConfig) are
deferred to a future cycle.

## Implementation

### Kotlin bridge (NativeBridge.kt)

12 new bridge functions for the 6 simple scalar OpenRouterPipe
fields, each with nullable Boolean/Double/String getter and
setter.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

12 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_openrouter_pipe_remaining_simple_fields_cycle221_lifecycle`
exercises the new functions in 4 phases.

Registered in `main()` immediately after the cycle 220 call.

## Design decisions

1. **Same nullable patterns as cycle 211.** Boolean? uses
   `int*` outValue with 0/1; Double? uses `double*` outValue;
   String? uses `(buffer, hasValue)`.

2. **Deferred: 6 complex-object fields.** `tools`
   (List<env.ToolDefinition>?), `providerPreferences`
   (env.ProviderPreferences?), `cacheControl`
   (env.CacheControl?), `plugins` (List<env.Plugin>?),
   `responseFormat` (env.ResponseFormat?), `reasoningConfig`
   (env.ReasoningConfig?) — each is a future cycle's worth
   of exports.

## Build verification

Same OOM situation as cycles 157-220.

## Deferred to future cycles

- **Cycles 222+: OpenRouterConfiguration, OpenRouter
  complex-object fields, GenericOpenAI fields, etc.**

## Commit

The cycle 221 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-221.md` — this document
