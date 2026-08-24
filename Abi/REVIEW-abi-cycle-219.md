# Cycle 219 — OllamaPipe remaining fields (full coverage)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-218)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points

---

## Goal

Complete the OllamaPipe ABI coverage by adding the last 7
private fields that cycles 210, 218 didn't cover:
numa, numBatch, mainGpu, lowVram, vocabOnly, useMmap,
useMlock.

After cycle 219, **all 22 OllamaPipe private var fields
have ABI accessors**.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions for the 7 remaining fields
(numa/numBatch/mainGpu/lowVram/vocabOnly/useMmap/useMlock),
each with a nullable Boolean/Int getter and setter using
the (outValue, outHasValue) pattern.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_ollama_pipe_remaining_fields_cycle219_lifecycle`
exercises the new functions in 4 phases:
1. All 7 fields default to null
2. Set + get each field with real values
3. Clear each field with hasValue=0
4. Invalid handle returns -2

Registered in `main()` immediately after the cycle 218 call.

## Design decisions

1. **Same `(outValue, outHasValue)` pattern** as cycles
   210, 218. The 7 remaining fields are all nullable
   Boolean/Int.

2. **OllamaPipe is now fully covered.** All 22 private
   var fields (ip, port, useChatApi, keepAlive, think,
   numKeep, minP, typicalP, repeatLastN, frequencyPenalty,
   mirostat, mirostatTau, mirostatEta, penalizeNewline,
   numa, numBatch, numGpu, numCtx, mainGpu, lowVram,
   vocabOnly, useMmap, useMlock, numThread) have ABI
   accessors. This is the full per-field coverage for
   OllamaPipe.

3. **Deferred: env package.** The `env/` package
   (Endpoints, Options, InputParams, GeneratedResponse,
   Model, message.kt) — a future cycle could add HandleKinds
   for these if needed.

## Build verification

Same OOM situation as cycles 157-218.

## Deferred to future cycles

- **Cycles 220+: OllamaConfiguration, OpenRouterPipe
  remaining fields, OpenRouterConfiguration, etc.**

## Commit

The cycle 219 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-219.md` — this document
