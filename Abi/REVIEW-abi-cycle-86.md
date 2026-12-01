# Cycle 86 — PumpStation SafePrune strategy / policy / dryRun

## Goal

Expose the SafePrune strategy, policy, and dryRun state on
PumpStation via C ABI accessors. 8 new symbols covering the
5 public setters (setSafePruneStrategies,
setSafePruneStrategyPolicy, setSafePruneStrategyPolicies,
setSafePruneStrategyDryRun, setSafePruneStrategyDryRunAll) and
3 readers (getSafePruneEnabledStrategies,
getSafePruneStrategyPoliciesJson, getSafePruneStrategyDryRunJson).

## New symbols (8)

| symbol | purpose |
|--------|---------|
| `TPipe_PumpStation_getSafePruneEnabledStrategies` | comma-separated strategy names |
| `TPipe_PumpStation_setSafePruneStrategies` | comma-separated setter |
| `TPipe_PumpStation_getSafePruneStrategyPoliciesJson` | map as JSON |
| `TPipe_PumpStation_setSafePruneStrategyPolicy` | single strategy + JSON policy |
| `TPipe_PumpStation_setSafePruneStrategyPoliciesJson` | full map as JSON |
| `TPipe_PumpStation_getSafePruneStrategyDryRunJson` | comma-separated dry-run set |
| `TPipe_PumpStation_setSafePruneStrategyDryRun` | single strategy + bool |
| `TPipe_PumpStation_setSafePruneStrategyDryRunAll` | bool |

## Source mods

### New bridge methods (Kotlin)

8 new methods in `NativeBridge.kt`. The fields are private
`MutableSet<SafePruneStrategy>` and
`MutableMap<SafePruneStrategy, SafePrunePolicy>` on PumpStation,
so the bridge uses Java reflection.

The C ABI encodes the Set<SafePruneStrategy> as a
comma-separated list of strategy names. The
Map<SafePruneStrategy, SafePrunePolicy> is encoded as a JSON
object keyed by strategy name, with policy sub-objects.

A hand-rolled JSON parser (no google-gson on the classpath)
parses the policy map. The parser walks braces to find each
strategy's policy sub-object, then deserializes each via
`Util.deserialize<SafePrunePolicy>` (which uses kotlinx-
serialization and is registered for native reflection).

### AOT fix: register safePrune strategy fields

Added a JVM test that touches all 3 fields
(safePruneEnabledStrategies, safePruneStrategyPolicies,
safePruneStrategyDryRun) so the native-image tracing agent
captures the field metadata. Without this test the .so returns
`-1` with `MissingReflectionRegistrationError` at runtime.

### New C entry points (Java @CEntryPoint)

8 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The
3 string-out params follow the standard
`readOutBuf` + `writeOutResult` helper pattern.

### C header

`graalvm_abi.h` gained 8 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pump_station_safe_prune_cycle86_lifecycle` covering:

* `getSafePruneEnabledStrategies` default = empty
* `setSafePruneStrategies` comma-separated round-trip
* `setSafePruneStrategies` empty string clears
* `getSafePruneStrategyPoliciesJson` default = `{}`
* `setSafePruneStrategyPolicy` round-trip
* `setSafePruneStrategyPolicy` with `hasPolicy=0` clears
* `setSafePruneStrategyPoliciesJson` full map round-trip
* `setSafePruneStrategyPoliciesJson` invalid JSON → -5
* `getSafePruneStrategyDryRunJson` default = empty
* `setSafePruneStrategyDryRun` single round-trip
* `setSafePruneStrategyDryRunAll` bool
* 3 negative-path tests (invalid handle, invalid strategy name)

## Test results

2452 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — cycle 87 will likely target the
   DistributionGrid registry state and the remaining
   PumpStation agent-builder function accessors (those that
   take non-lambda arguments).
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (see cycle 80 review).

## ABI symbol count

Before cycle 86: 938 TPipe_* function symbols.
After cycle 86:  946 TPipe_* function symbols (938 + 8 new
exports).
