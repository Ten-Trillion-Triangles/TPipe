# Cycle 21 — Remaining Pipe getters (model, provider, prompts, context)

## Scope

The Pipe class has 186 public methods. Cycles 1-20 exposed the most-used
lifecycle + configuration accessors but left several commonly-needed
getters/ssetters on the floor. Cycle 21 ships 9 more:

1. `TPipe_Pipe_getModelName` / `setModelName` (string)
2. `TPipe_Pipe_getProvider` (int ordinal of `ProviderName` enum)
3. `TPipe_Pipe_hasContextOverflowProtectionConfigured` (bool)
4. `TPipe_Pipe_getMiddlePrompt` / `setMiddlePrompt` (string)
5. `TPipe_Pipe_getFooterPrompt` / `setFooterPrompt` (string)
6. `TPipe_Pipe_getContextWindowSize` (int)

## Symbols added (9)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_Pipe_getModelName`                            | Read the LLM model name                       |
| 2  | `TPipe_Pipe_setModelName`                            | Write the LLM model name                      |
| 3  | `TPipe_Pipe_getProvider`                             | Read the provider enum (ProviderName ordinal) |
| 4  | `TPipe_Pipe_hasContextOverflowProtectionConfigured`  | Read the context-overflow-protection flag    |
| 5  | `TPipe_Pipe_getMiddlePrompt`                         | Read the middle system-prompt section        |
| 6  | `TPipe_Pipe_setMiddlePrompt`                         | Write the middle system-prompt section       |
| 7  | `TPipe_Pipe_getFooterPrompt`                         | Read the footer system-prompt section        |
| 8  | `TPipe_Pipe_setFooterPrompt`                         | Write the footer system-prompt section       |
| 9  | `TPipe_Pipe_getContextWindowSize`                    | Read the per-pipe context window size (tokens) |

## Design decisions

### Reflect on the Pipe base class for protected fields

`middlePromptInstructions`, `footerPrompt`, and `contextWindowSize` are
declared `protected var` on the `Pipe` class (line 894 onward). The C
ABI gets a `DummyPipe` subclass instance via `TPipe_Pipe_create`. Using
`pipe.javaClass.getDeclaredField("name")` returns `null` for inherited
fields — getDeclaredField only finds fields declared on the exact
class. Cycle 21 uses `com.TTT.Pipe.Pipe::class.java.getDeclaredField("name")`
to look up the field on the base class directly, then reads it from
the subclass instance via `f.get(pipe)`. This works because Kotlin
fields on a parent class are inherited and accessible via reflection
on the parent's class object.

### `getProvider` returns ordinal, not enum

`Pipe.getProviderEnum()` returns a `ProviderName` enum. The C ABI
gets the ordinal directly so the host doesn't need to know the
Kotlin enum class layout. The ordinals are stable as long as the
enum declaration order doesn't change; cycle 23-24 ships the
ordinals as #defines.

### `setModelName` uses the public setter

Unlike the protected `var` fields, `setModel` is a public method
on `Pipe`. The bridge calls it directly — no reflection needed.

### `hasContextOverflowProtectionConfigured` is already public

`Pipe.hasContextOverflowProtectionConfigured()` is a public boolean
method. The bridge calls it directly.

## Source modifications

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 9 new bridge
  methods.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 9 matching
  `@CEntryPoint` declarations.
- `test/native/c/graalvm_abi.h` — 9 new function declarations.
- `test/native/c/test_tpipe_abi.c` — new
  `test_pipe_getters_cycle21_lifecycle` function.

## Test results

624/624 PASS. The cycle 21 tests add 16 new assertions:

- **Pipe getters (16):** model name round-trip, provider default
  ordinal (Aws=0), hasContextOverflowProtectionConfigured default
  (false), middle prompt round-trip, footer prompt round-trip,
  context window size > 0 (default), pipe release, shutdown.

## Deferred to future cycles

The remaining Pipe surface is large. Cycle 22+ can ship additional
getters in batches, focused on:
- `addChildUsage`, `recalculateTotals`, `getUsageBreakdown` — usage
  tracking (4 symbols).
- `startTracking`, `stopTracking`, `isTimeout`, `clearTimeout`,
  `getRetryCount`, `incrementRetryCount`, `clearRetryCount`,
  `handleTimeoutSignal` — timeout management (8 symbols).
- `getStallRetryCount`, `incrementStallRetryCount`,
  `clearStallRetryCount`, `handleStallSignal` — stall management
  (4 symbols).
- `setRetryFunction`, `setPipeName`, `setPipelineRef`,
  `getParentPipe`, `isReasoningPipe` — pipe linkage (5 symbols).
- `enableComprehensiveTokenTracking`,
  `disableComprehensiveTokenTracking` — token tracking (2 symbols).
- `propagateStreamingCallback`, `propagateStallDetection`,
  `propagatePipeTimeout`, `propagateAbortRecursively` — propagation
  helpers (4 symbols).

Total of ~27 more symbols could land across cycles 22-23.
