# Cycle 85 — PumpStation custom system prompts

## Goal

Expose the six nullable custom system prompts on PumpStation
(judge, dispatch, path-safety, health, lorebook, goal) via
get/set pairs. 12 new symbols (6 fields × 2 directions).

## New symbols (12)

| symbol | purpose |
|--------|---------|
| `TPipe_PumpStation_getJudgeSystemPrompt` | nullable String |
| `TPipe_PumpStation_setJudgeSystemPrompt` | setter (uses public setJudgeSystemPrompt) |
| `TPipe_PumpStation_getDispatchSystemPrompt` | nullable String |
| `TPipe_PumpStation_setDispatchSystemPrompt` | setter |
| `TPipe_PumpStation_getPathSafetySystemPrompt` | nullable String |
| `TPipe_PumpStation_setPathSafetySystemPrompt` | setter |
| `TPipe_PumpStation_getHealthSystemPrompt` | nullable String |
| `TPipe_PumpStation_setHealthSystemPrompt` | setter |
| `TPipe_PumpStation_getLorebookSystemPrompt` | nullable String |
| `TPipe_PumpStation_setLorebookSystemPrompt` | setter |
| `TPipe_PumpStation_getGoalSystemPrompt` | nullable String |
| `TPipe_PumpStation_setGoalSystemPrompt` | setter |

## Source mods

### New bridge methods (Kotlin)

12 new methods in `NativeBridge.kt`. The fields are
`internal var customXxxSystemPrompt: String?` on PumpStation.
The setters route through the public `ps.setXxxSystemPrompt(prompt)`
method so the side effect that injects the prompt into the
agent's decision pipe runs as expected. The getters use
Java reflection on the `custom*SystemPrompt` private fields.

A shared private helper `pumpStationGetCustomSystemPrompt`
takes a `fieldName: String` argument so the 6 getters share
a single line of code.

### AOT fix: register custom*SystemPrompt fields

Added a JVM test that touches all 6 fields, reads their default
(null) value, and round-trips a non-null value. Without this
test the native-image tracing agent doesn't capture the field
metadata and the .so returns `-1` with
`NoSuchFieldException: customJudgeSystemPrompt` at runtime.

### New C entry points (Java @CEntryPoint)

12 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The
6 string-out params follow the standard
`readOutBuf` + `writeOutResult` helper pattern from cycle 80.

### C header

`graalvm_abi.h` gained 12 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pump_station_system_prompts_cycle85_lifecycle` covering:

* 2 default-empty checks (judge, dispatch)
* 6 round-trip checks (one per prompt)
* 2 negative-path tests (invalid handle, NULL bufferSize)

## Test results

2419 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 86 will likely target the remaining
   `setSafePrune*` setters (SafePruneStrategies, SafePrunePolicy,
   DryRun, etc.) which are simple types.
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (see cycle 80 review).

## ABI symbol count

Before cycle 85: 926 TPipe_* function symbols.
After cycle 85:  938 TPipe_* function symbols (926 + 12 new
exports).
