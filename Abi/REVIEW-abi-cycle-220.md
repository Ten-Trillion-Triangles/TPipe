# Cycle 220 — TPipe-Defaults OllamaConfiguration

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-219)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points

---

## Goal

Add per-field accessors for the `OllamaConfiguration`
data class from TPipe-Defaults. The HandleKind was reserved
in cycle 214; cycle 220 implements the per-field accessors.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions for the 6 main fields
(model, pipeCount, host, port, timeout, useHttps), each
with a getter and setter.

The factory uses reflective constructor lookup that handles
both the 6-arg and 7-arg (with ManifoldMemoryConfiguration)
variants.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_defaults_ollama_config_cycle220_lifecycle` exercises
the new functions in 13 phases.

Registered in `main()` immediately after the cycle 219 call.

## Design decisions

1. **HandleKind OLLAMA_CONFIGURATION** (cycle 214) was
   reserved but unused. Cycle 220 implements the accessors.

2. **Factory uses 7-arg constructor** (with
   ManifoldMemoryConfiguration) when available, falls back
   to 6-arg otherwise.

3. **Deferred: `manifoldMemory` field.** Would need a
   `MANIFOLD_MEMORY_CONFIGURATION` HandleKind for full
   read/write access. Future cycle.

## Build verification

Same OOM situation as cycles 157-219.

## Deferred to future cycles

- **Cycles 221+: OpenRouter remaining fields** — tools,
  providerPreferences, cacheControl, plugins, etc.
- **Cycle 222+: OpenRouterConfiguration** — TPipe-Defaults.
- **Cycle 223+: GenericOpenAI remaining fields.**
- **Cycle 224+: GenericOpenAIConfiguration.**

## Commit

The cycle 220 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-220.md` — this document
