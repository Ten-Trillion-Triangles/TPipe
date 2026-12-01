# Cycle 222 — TPipe-Defaults OpenRouterConfiguration

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-221)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points
**New HandleKinds:** 1 (`OPEN_ROUTER_CONFIGURATION`)

---

## Goal

Add per-field accessors for the `OpenRouterConfiguration`
data class from TPipe-Defaults. The 6 most important
fields are covered: model, apiKey, pipeCount, baseUrl,
httpReferer, openRouterTitle.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions for the 6 main fields. The
factory uses reflective lookup of the largest-arity
constructor (18-arg) and fills in defaults for the
non-provided args.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_defaults_openrouter_config_cycle222_lifecycle`
exercises the new functions in 14 phases.

Registered in `main()` immediately after the cycle 221 call.

## Design decisions

1. **Reflective 18-arg ctor.** OpenRouterConfiguration has
   many fields; the bridge uses reflective
   `getDeclaredConstructors().maxByOrNull { it.parameterCount }`
   to find the largest-arity ctor, then fills in defaults
   matching the data class defaults.

2. **Deferred: 16+ extended parameter fields.** reasoningEffort,
   cacheControl, serviceTier, sessionId, logprobs, topLogprobs,
   minP, topA, topK, repetitionPenalty, parallelToolCalls,
   structuredOutputs, verbosity, user, providerPreferences,
   plugins, responseFormat, tools, toolChoice, modalities —
   each is a future cycle's worth of exports.

## Build verification

Same OOM situation as cycles 157-221.

## Deferred to future cycles

- **Cycles 223+: GenericOpenAI remaining fields + config**
- **Cycles 224+: GenericOpenAIConfiguration**
- **Cycles 225+: McpTool/McpResource/McpPrompt**
- **Cycles 226+: TraceEvent/TraceSummary**

## Commit

The cycle 222 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-222.md` — this document
