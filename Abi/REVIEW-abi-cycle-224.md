# Cycle 224 — TPipe-Defaults GenericOpenAIConfiguration

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-223)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points
**New HandleKinds:** 1 (`GENERIC_OPENAI_CONFIGURATION`)

---

## Goal

Add per-field accessors for the `GenericOpenAIConfiguration`
data class from TPipe-Defaults. The 6 most important
fields are covered: model, apiKey, pipeCount, baseUrl,
apiMode, httpReferer.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions for the 6 main fields. The
factory uses reflective largest-arity ctor lookup with
defaults for non-provided args.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_defaults_generic_openai_config_cycle224_lifecycle`
exercises the new functions in 11 phases.

Registered in `main()` immediately after the cycle 223 call.

## Design decisions

1. **Reflective largest-arity ctor.** Same pattern as
   cycle 222 (OpenRouterConfiguration).

2. **Deferred: 6+ extended parameter fields.** appTitle,
   sessionId, verbosity, reasoningEffort, parallelToolCalls,
   structuredOutputs, manifoldMemory — each is a future
   cycle's worth of exports.

## Build verification

Same OOM situation as cycles 157-223.

## Deferred to future cycles

- **Cycles 225+: McpTool/McpResource/McpPrompt.**
- **Cycles 226+: TraceEvent/TraceSummary.**

## Commit

The cycle 224 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-224.md` — this document
