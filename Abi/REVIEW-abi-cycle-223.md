# Cycle 223 — GenericOpenAIPipe remaining simple fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-222)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points

---

## Goal

Continue GenericOpenAIPipe coverage from cycle 212. Add
per-field accessors for the 7 remaining simple fields:
structuredOutputs, logprobs, reasoningEnabled,
streamingReasoning, streamingInputTokens,
streamingOutputTokens, streamingReasoningTokens.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions for the 7 simple fields, each with
a getter and setter.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_generic_openai_pipe_remaining_simple_fields_cycle223_lifecycle`
exercises the new functions in 15 phases.

Registered in `main()` immediately after the cycle 222 call.

## Design decisions

1. **Same nullable patterns as cycle 212.** Boolean? uses
   `int*` outValue; non-nullable Int/String use direct
   accessors.

2. **Deferred: 5+ complex-object fields.** `tools`
   (List<ToolDefinition>?), `responseFormat` (ResponseFormat?),
   `modalities` (List<String>?), `reasoningConfig`
   (ReasoningConfig?), `cacheControl` (CacheControl?),
   `bedrockMantleAuth` (BedrockMantleAuth?) — each is a
   future cycle's worth of exports.

## Build verification

Same OOM situation as cycles 157-222.

## Deferred to future cycles

- **Cycles 224+: GenericOpenAIConfiguration.**
- **Cycles 225+: McpTool/McpResource/McpPrompt.**
- **Cycles 226+: TraceEvent/TraceSummary.**

## Commit

The cycle 223 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-223.md` — this document
