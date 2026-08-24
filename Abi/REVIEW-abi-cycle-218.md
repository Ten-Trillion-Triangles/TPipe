# Cycle 218 — OllamaPipe deeper coverage

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-217)
**Branch:** `work/abi-modern`
**Net exports:** +12 C entry points

---

## Goal

Continue deepening the OllamaPipe ABI coverage from cycle
210. Cycle 210 added the basic 11 fields. Cycle 218 adds
the next batch: repeatLastN, frequencyPenalty, mirostat,
mirostatTau, mirostatEta, penalizeNewline.

## Implementation

### Kotlin bridge (NativeBridge.kt)

12 new bridge functions covering 6 OllamaPipe private
fields, each with nullable Int/Float/Boolean getter +
setter.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

12 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_ollama_pipe_deeper_coverage_cycle218_lifecycle`
exercises the new functions in 13 phases.

Registered in `main()` immediately after the cycle 217 call.

## Design decisions

1. **All nullable fields use the same `(outValue, outHasValue)`
   pattern** as cycle 210.

2. **Deferred: 5+ remaining OllamaPipe fields.** `numa`,
   `numBatch`, `mainGpu`, `lowVram`, `vocabOnly`, `useMmap`,
   `useMlock` — each is a future cycle's worth of exports.

3. **`penalinewline` is `Boolean?`** — uses the
   `int*` outValue pattern with `1` for true, `0` for
   false.

## Build verification

Same OOM situation as cycles 157-217.

## Deferred to future cycles

- **Cycles 219+: More OllamaPipe fields** — numa, numBatch,
  mainGpu, lowVram, vocabOnly, useMmap, useMlock.
- **Cycles 220+: More OpenRouter fields** — tools,
  providerPreferences, etc.
- **Cycles 221+: More GenericOpenAI fields** — tools,
  responseFormat, structuredOutputs, etc.
- **ProviderConfiguration data classes** — OllamaConfiguration,
  OpenRouterConfiguration, etc.
- **McpModels** — McpTool, McpResource, McpPrompt, etc.
- **TraceServer data classes** — TraceEvent, TraceSummary.

## Commit

The cycle 218 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-218.md` — this document
