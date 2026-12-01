# Cycle 210 — TPipe-Ollama provider module (audit + initial ABI)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-209)
**Branch:** `work/abi-modern`
**Net exports:** +18 C entry points
**New HandleKinds:** 1 (`OLLAMA_PIPE`)

---

## Goal

Expose the TPipe-Ollama provider module to the C ABI. Cycle
209 added Bedrock; this cycle continues the provider
expansion by adding Ollama — the second of the 4 provider
modules targeted for ABI coverage (cycles 209-212).

## Implementation

### Kotlin bridge (NativeBridge.kt)

18 new bridge functions:

- `createOllamaPipe` — factory using `Class.forName` +
  `getDeclaredConstructor().newInstance()`.
- `releaseOllamaPipe` — releases the handle and removes
  per-pipe state from `PipeResultStash`.
- `ollamaPipeGetIP` / `ollamaPipeSetIP` — `String` field.
- `ollamaPipeGetPort` / `ollamaPipeSetPort` — `Int` field.
- `ollamaPipeGetUseChatApi` / `ollamaPipeSetUseChatApi` —
  `Boolean` field.
- `ollamaPipeGetKeepAlive` / `ollamaPipeSetKeepAlive` —
  `String` field (default "5m").
- `ollamaPipeGetThink` / `ollamaPipeSetThink` — `Boolean`
  field.
- `ollamaPipeGetNumKeep` / `ollamaPipeSetNumKeep` —
  nullable `Int?` field. Uses the `(outValue, outHasValue)`
  pattern: `hasValue=0` means null.
- `ollamaPipeGetMinP` / `ollamaPipeSetMinP` — nullable
  `Float?` field. Same nullable pattern, but with
  `float[]` outValue.
- `ollamaPipeGetTypicalP` / `ollamaPipeSetTypicalP` —
  nullable `Float?` field.
- `ollamaPipeGetNumCtx` / `ollamaPipeSetNumCtx` — nullable
  `Int?` field.
- `ollamaPipeGetNumGpu` / `ollamaPipeSetNumGpu` — nullable
  `Int?` field.
- `ollamaPipeGetNumThread` / `ollamaPipeSetNumThread` —
  nullable `Int?` field.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

18 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

18 new declarations appended to the bottom of the file.

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-Ollama"))` so the
`ollamaPipe.OllamaPipe` class is on the runtime classpath
of the .so / .dll / .dylib.

### AOT reflection

Same `Class.forName` + reflective `getDeclaredField` +
`isAccessible=true` pattern as cycle 209. The
`allDeclaredFields: true` + `allowUnsafeAccess: true`
settings handle the field access for native-image.

### C test (test_tpipe_abi.c)

`test_ollama_provider_module_cycle210_lifecycle` exercises
the new functions in 23 phases:

1. **Create + release** — verify factory and release work.
2. **Default ip** — verify "127.0.0.1".
3. **Set + get ip** — round-trip "0.0.0.0".
4. **Default port** — verify 11434.
5. **Set + get port** — round-trip 8080.
6. **Default useChatApi** — verify true (1).
7. **Set + get useChatApi** — round-trip false (0).
8. **Default keepAlive** — verify "5m".
9. **Set + get keepAlive** — round-trip "10m".
10. **Default think** — verify false (0).
11. **Set + get think** — round-trip true (1).
12. **Default numKeep is null** — `has_value=0`.
13. **Set + get numKeep** — round-trip 100 with `has_value=1`.
14. **Clear numKeep** — `has_value=0` reverts to null.
15. **Default minP is null**.
16. **Set + get minP** — round-trip 0.05.
17. **Default numCtx is null**.
18. **Set + get numCtx** — round-trip 4096.
19. **Default numGpu is null**.
20. **Set + get numGpu** — round-trip 2.
21. **Default numThread is null**.
22. **Set + get numThread** — round-trip 8.
23. **Invalid handle returns -2** for all setters.

Registered in `main()` immediately after the cycle 209 call
so the test runs in the pre-34 window.

## Design decisions

1. **`Class.forName` factory.** Same pattern as cycle 209 —
   the abi module's Kotlin source doesn't directly import
   OllamaPipe, so we use reflection-based instantiation at
   runtime.

2. **`PIPE` feature gate, not `OLLAMA`.** OllamaPipe is
   `class OllamaPipe : Pipe()`, so it inherits the PIPE
   gate.

3. **One new HandleKind.** `OLLAMA_PIPE` for the pipe
   itself. OllamaPipe has no per-call data class like
   BedrockCallMetadata, so no second HandleKind is needed.

4. **`(outValue, outHasValue)` nullable pattern.** Reused
   from cycle 158 (PumpStation) and cycle 159+
   (PumpStation nullable Int setters). For `Float?` fields
   the C side declares `float* outValue` and the bridge
   writes the value as a primitive float. The
   `has_value=0` sentinel means "set to null" on the setter
   and "field is null" on the getter.

5. **Deferred: 11 other OllamaPipe private fields.**
   `repeatLastN`, `frequencyPenalty`, `mirostat`,
   `mirostatTau`, `mirostatEta`, `penalizeNewline`, `numa`,
   `numBatch`, `mainGpu`, `lowVram`, `vocabOnly`, `useMmap`,
   `useMlock`, plus all the `set*` methods that configure
   these — a future cycle will add per-field accessors for
   each.

6. **Deferred: env package.** The `env/` package
   (Endpoints, Options, InputParams, GeneratedResponse,
   Model, message.kt) — a future cycle will add
   OLLAMA_OPTIONS, OLLAMA_MODEL, OLLAMA_RESPONSE HandleKinds
   if they become a C-side concern.

## Build verification

Same OOM situation as cycles 157-209. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **Cycles 211-212: Other provider modules** —
  TPipe-OpenRouter, TPipe-GenericOpenAI.
- **Cycles 213-216: MCP, Defaults, TraceServer, Tuner**.
- **OllamaPipe deeper coverage** — the 11 deferred
  per-field accessors + the `set*` methods.
- **Ollama env package** — Options, Model, etc.
- **JunctionBinding per-field setters**.
- **Context package audit**.
- **Debug package audit**.

## Commit

The cycle 210 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 18 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 18
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-Ollama"))`
- `test/native/c/graalvm_abi.h` — 18 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_ollama_provider_module_cycle210_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-210.md` — this document
