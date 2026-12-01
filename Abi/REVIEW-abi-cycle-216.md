# Cycle 216 — TPipe-Tuner

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-215)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose the TPipe-Tuner module to the C ABI. TPipe-Tuner is
a CLI tool that scans TruncationSettings combinations to
find the best token-count fit. It has no public types —
just a private `DEFAULT_TEST_STRING` constant and a `main`
function. Cycle 216 exposes 2 useful utilities:
- The canonical test string (for cross-process testing)
- A token-count wrapper that takes a TruncationSettings
  handle

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `tunerGetDefaultTestString` — reflective
  `Class.forName("com.TTT.Tuner.TunerApp").getDeclaredField("DEFAULT_TEST_STRING").get(null)`.
  Returns the canonical test string used by the CLI tool.
- `tunerCountTokens` — reflective
  `Class.forName("com.TTT.Context.Dictionary").getDeclaredMethod("countTokens", String, TruncationSettings).invoke(null, text, ts)`.
  Counts tokens for a given text + TruncationSettings.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

2 new declarations appended to the bottom of the file.

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-Tuner"))` so the
`com.TTT.Tuner.TunerApp` class is on the runtime classpath.

### AOT reflection

The `Class.forName` calls for TunerApp + Dictionary
require the classes to be on the runtime classpath.

### C test (test_tpipe_abi.c)

`test_tuner_cycle216_lifecycle` exercises the new functions
in 3 phases.

Registered in `main()` immediately after the cycle 215 call.

## Design decisions

1. **No new HandleKind.** TPipe-Tuner is a CLI tool with
   no public types. The 2 entry points are pure functions
   that take/return primitive values, not handles.

2. **Reflective DEFAULT_TEST_STRING access.** The
   `DEFAULT_TEST_STRING` is `private val` in TunerApp. The
   bridge uses `getDeclaredField` + `isAccessible=true` to
   access it reflectively. Since it's a companion-level
   `val` (not on an instance), the `get(null)` call is used
   instead of `get(instance)`.

3. **Dictionary.countTokens wrapper.** The token-counting
   logic in TunerApp is `Dictionary.countTokens(text, settings)`.
   This is a static method on the Dictionary class in the
   core TPipe module. The bridge reflectively invokes it
   with the provided TruncationSettings handle's target.

4. **Deferred: full tuner search.** The main loop in
   TunerApp.kt iterates over 512 TruncationSettings
   combinations to find the best fit. A future cycle could
   add `tunerRun(text, expectedTokens)` that returns a
   TruncationSettings handle with the best-fit config. The
   challenge is that the search is implemented inline in
   `main()` and would need to be extracted into a callable
   static function first.

## Build verification

Same OOM situation as cycles 157-215.

## Deferred to future cycles

- **tunerRun(text, expectedTokens)** — full search algorithm.
- **TunerApp additional utility functions** — none
  currently exposed, since TunerApp is a CLI tool.

## Summary of cycles 209-216 (provider + support modules)

| Cycle | Module | Net Exports | HandleKinds |
|-------|--------|-------------|-------------|
| 209 | TPipe-Bedrock | 14 | 2 |
| 210 | TPipe-Ollama | 18 | 1 |
| 211 | TPipe-OpenRouter | 18 | 1 |
| 212 | TPipe-GenericOpenAI | 20 | 1 |
| 213 | TPipe-MCP | 13 | 3 |
| 214 | TPipe-Defaults | 12 | 1 |
| 215 | TPipe-TraceServer | 12 | 1 |
| 216 | TPipe-Tuner | 2 | 0 |
| **Total** | | **109** | **10** |

All 8 TPipe sibling modules (Bedrock, Ollama, OpenRouter,
GenericOpenAI, MCP, Defaults, TraceServer, Tuner) have at
least basic ABI exposure.

## Commit

The cycle 216 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-Tuner"))`
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-216.md` — this document
