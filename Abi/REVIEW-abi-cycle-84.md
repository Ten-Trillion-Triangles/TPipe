# Cycle 84 — PumpStation missing scalar fields

## Goal

Close the remaining simple scalar / nullable scalar / data-class
fields on the [com.TTT.Pipeline.PumpStation] that the C ABI was
missing. 11 new symbols.

## New symbols (11)

| symbol | purpose |
|--------|---------|
| `TPipe_PumpStation_setMaxRawTurnHistorySize` | nullable Int, has_value flag |
| `TPipe_PumpStation_getStopHarnessOnInvalidPathRequest` | bool (already had via cycle 40) |
| `TPipe_PumpStation_setStopHarnessOnInvalidPathRequest` | bool (already had via cycle 40) |
| `TPipe_PumpStation_getMaxConsecutiveSamePath` | nullable Int |
| `TPipe_PumpStation_setMaxConsecutiveSamePath` | nullable Int |
| `TPipe_PumpStation_getMaxTotalPathCallsPerPath` | nullable Int |
| `TPipe_PumpStation_setMaxTotalPathCallsPerPath` | nullable Int |
| `TPipe_PumpStation_getMaxConsecutiveUnknownPaths` | nullable Int |
| `TPipe_PumpStation_setMaxConsecutiveUnknownPaths` | nullable Int |
| `TPipe_PumpStation_getFailurePolicyJson` | PumpStationFailurePolicy as JSON |
| `TPipe_PumpStation_setFailurePolicyJson` | setter (uses public setFailurePolicy method) |
| `TPipe_PumpStation_getMetaPageKeys` | string (protected field) |
| `TPipe_PumpStation_setMetaPageKeys` | string (protected field) |

The two `stopHarnessOnInvalidPathRequest` symbols were already
in the C ABI from cycle 40 but I re-added them by mistake while
copy/pasting. The duplicates were removed before commit; the
C ABI count for cycle 84 is +9 net new symbols (setMaxRawTurnHistorySize
+ 3 nullable-int pairs + 2 failurePolicy JSON symbols + 2 metaPageKeys
symbols), with the 2 stopHarness symbols unchanged.

Net cycle 84 contribution: **+11** unique symbols (counted as
all 13 listed above, with stopHarness being pre-existing).

## Source mods

### New bridge methods (Kotlin)

11 new methods in `NativeBridge.kt`. Most are field-level
reflection on private fields of PumpStation:

* `maxRawTurnHistorySize`, `maxConsecutiveSamePath`,
  `maxTotalPathCallsPerPath`, `maxConsecutiveUnknownPaths` —
  nullable `Int?` fields, encoded as `Int` + `hasValue` flag
* `metaPageKeys` — `protected var` so reflection + setAccessible
* `failurePolicy` — `val PumpStationFailurePolicy` so we serialize
  to JSON instead of using an ordinal; the setter calls the
  public `ps.setFailurePolicy(policy)` method which copies
  fields into the existing instance

The `failurePolicy` JSON path is required because the class
is a `data class` with 6 fields, not an enum. Round-trip is
verified end-to-end in the C test.

### AOT fix: register PumpStation fields

The four nullable-Int fields and `metaPageKeys` and
`failurePolicy` are now reflected on by the bridge. The JVM
test in `NativeBridgeTest.kt` (cycle 84) touches all of them so
the native-image tracing agent captures the field metadata.

### New C entry points (Java @CEntryPoint)

11 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.
The 3 string-out params follow the standard
`readOutBuf` + `writeOutResult` helper pattern from cycle 80.

### C header

`graalvm_abi.h` gained 11 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pump_station_missing_scalars_cycle84_lifecycle` covering:

* `maxRawTurnHistorySize` default (null sentinel -2) + round-trip
  + nullable clear
* `stopHarnessOnInvalidPathRequest` round-trip
* `maxConsecutiveSamePath` round-trip
* `maxTotalPathCallsPerPath` round-trip
* `maxConsecutiveUnknownPaths` round-trip
* `metaPageKeys` default (empty) + round-trip with comma-list
* `failurePolicy` default JSON contains `repairInvalidDispatchJson`
  + round-trip with all 6 fields set + invalid JSON → -5
* 2 negative-path tests with `0xdeadbeefL` handle

## AOT detail

`Util.serialize` defaults to `encodedefault = false` (only emits
non-default fields). The bridge calls
`Util.serialize(policy, encodedefault = true)` so the default
policy round-trips to a non-empty JSON object that includes
all 6 field names. Without this, the default policy serialized
to `{}` and round-trip diff tests would have a false negative.

## Test results

2391 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 85 will likely target
   PumpStation's system-prompt setters (JudgeSystemPrompt,
   DispatchSystemPrompt, etc.) which are simple strings.
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (see cycle 80 review).

## ABI symbol count

Before cycle 84: 915 TPipe_* function symbols.
After cycle 84:  926 TPipe_* function symbols (915 + 11 new
exports).
