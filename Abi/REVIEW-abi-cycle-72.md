# Cycle 72 — Pipe stall detector per-field accessors

## Goal

The Pipe's `StreamingStallConfig` has 5 fields:
`windowSize`, `stddevMultiplier`, `stallMinSilenceMs`,
`maxStallRetries`, `warmupTokenCount`. Before this cycle
the C side could only configure them via the full
`getStallDetectorConfigJson` / `setStallDetectorConfigJson`
round-trip. Cycle 72 adds per-field setters/getters so the
C side can tweak individual thresholds without
re-serializing the whole config.

## New symbols (10)

| field | type | set | get |
|-------|------|-----|-----|
| `windowSize` | int | `setStallWindowSize` | `getStallWindowSize` |
| `stddevMultiplier` | double | `setStallStddevMultiplier` | `getStallStddevMultiplier` |
| `stallMinSilenceMs` | long | `setStallMinSilenceMs` | `getStallMinSilenceMs` |
| `maxStallRetries` | int | `setStallMaxRetries` | `getStallMaxRetries` |
| `warmupTokenCount` | int | `setStallWarmupTokenCount` | `getStallWarmupTokenCount` |

## Source mods

### New bridge methods (Kotlin)

10 new methods in `NativeBridge.kt`. Each setter uses
`pipe.stallDetectorConfig.copy(field = value)` to
immutably update the field and reassigns the config back
to the pipe. The `copy()` method is auto-generated for
Kotlin `data class`.

### New C entry points (Java @CEntryPoint)

10 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.
The double-returning and long-returning entry points
return `-2.0` / `-2L` (the UNKNOWN constant cast to the
appropriate type) on feature-disabled or invalid-handle
errors, since the underlying bridge methods return those
types.

### C header

`graalvm_abi.h` gained 10 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pipe_stall_per_field_cycle72_lifecycle` covering:

- Default value check for all 5 fields
- Round-trip set → get for all 5 fields
- Negative: invalid handle returns -2

## Test results

```
[pipe stall detector per-field cycle 72]
  PASS  getStallWindowSize                                  default = 50
  PASS  set/getStallWindowSize                              round-trip
  PASS  getStallStddevMultiplier                            default = 3.0
  PASS  set/getStallStddevMultiplier                        round-trip
  PASS  getStallMinSilenceMs                                default = 10000
  PASS  set/getStallMinSilenceMs                            round-trip
  PASS  getStallMaxRetries                                  default = 3
  PASS  set/getStallMaxRetries                              round-trip
  PASS  getStallWarmupTokenCount                            default = 20
  PASS  set/getStallWarmupTokenCount                        round-trip
  PASS  getStallWindowSize (invalid handle)                 rc=-2
```

**Full suite:** 2083 PASS / 0 FAIL (up from 2062 in cycle 71
= +21 new assertions).

## Findings during implementation

1. **`StreamingStallConfig` is a `data class`.** The
   `copy(field = value)` pattern is the idiomatic way to
   update a single field immutably. The bridge reassigns
   the result back to `pipe.stallDetectorConfig`.

2. **Mixed return types: int, long, double.** The C
   entry points return the appropriate Java type for each
   field. The error-return convention uses
   `(long) ErrorCode.UNKNOWN` (= -2L) for long and
   `(double) ErrorCode.UNKNOWN` (= -2.0) for double,
   since the C side typically checks for negative return
   values to detect errors.

3. **All default values match the documented defaults.**
   windowSize=50, stddevMultiplier=3.0, stallMinSilenceMs=10000,
   maxStallRetries=3, warmupTokenCount=20.

## Next step

Remaining work for 1:1 ABI coverage:

1. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
2. **Other deep-dive findings** — continue auditing
   uncovered areas.

The C ABI now covers the main public fields of
StreamingStallConfig. The remaining gaps are smaller,
more obscure, or require FFI for Kotlin lambdas (which
is a bigger architectural change).

## ABI symbol count

Before cycle 72: 824 TPipe_* function symbols.
After cycle 72:  834 TPipe_* function symbols (824 + 10 new
exports).
