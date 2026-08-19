# Cycle 70 — PathObject per-field accessors

## Goal

Before this cycle the C side could only configure a
PathObject's fields by passing a JSON descriptor to
`addPathJson` (cycle 68). There was no way to tweak a
single field without re-serializing the whole path. Cycle
70 adds per-field setters/getters for the 5 most commonly
tweaked fields: description, schema, dispatchHint,
riskLevel (enum), runsInBackground (bool).

## New symbols (10)

| field | set | get |
|-------|-----|-----|
| `pathDescription` | `setPathDescription` | `getPathDescription` |
| `pathSchema` | `setPathSchema` | `getPathSchema` |
| `dispatchHint` | `setPathDispatchHint` | `getPathDispatchHint` |
| `riskLevel` (enum) | `setPathRiskLevel` | `getPathRiskLevel` |
| `runsInBackground` (bool) | `setPathRunsInBackground` | `getPathRunsInBackground` |

## Source mods

### New bridge methods (Kotlin)

10 new methods in `NativeBridge.kt`. Each resolves the
path by name (returns -5 if not found), reads/writes the
field, and returns 0 on success.

Special cases:
- `riskLevel` is an enum (`Low=0`, `Medium=1`, `High=2`).
  The setter takes an ordinal and converts via
  `PathRiskLevel.values()[ordinal]`. Out-of-range returns -5.
- `runsInBackground` is backed by a private `_runsInBackground`
  field. The bridge uses the public `setRunsInBackground(Boolean)`
  setter. Returns 0/1 from the getter (via
  `path.isRunsInBackground`).

### New C entry points (Java @CEntryPoint)

10 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 10 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pump_station_path_fields_cycle70_lifecycle` covering:

- All 5 fields: round-trip set → get
- Default values: riskLevel = LOW, runsInBackground = 0
- Out-of-range riskLevel ordinal returns -5
- All 5 fields on non-existent path return -5
- Invalid handle returns -2

## Test results

```
[pump station path fields cycle 70]
  PASS  set/getPathDescription                              round-trip
  PASS  set/getPathSchema                                   round-trip
  PASS  set/getPathDispatchHint                             round-trip
  PASS  getPathRiskLevel                                    default = LOW
  PASS  set/getPathRiskLevel                                round-trip
  PASS  setPathRiskLevel (out-of-range)                     rc=-5
  PASS  getPathRunsInBackground                             default = 0
  PASS  set/getPathRunsInBackground                         round-trip
  PASS  (negative cases)                                    all return -5 / -2
```

**Full suite:** 2040 PASS / 0 FAIL (up from 2009 in cycle 69
= +31 new assertions).

## Findings during implementation

1. **`runsInBackground` is a derived val, not a direct
   field.** The underlying private `_runsInBackground` has
   a public `setRunsInBackground(Boolean)` setter that the
   bridge uses.

2. **`riskLevel` is a public var of enum type.** The bridge
   takes the ordinal as int and converts via
   `PathRiskLevel.values()[ordinal]`. The C header already
   defines `TPIPE_PATH_RISK_LOW/MEDIUM/HIGH` (added in
   cycle 23).

3. **Negative path is comprehensive.** All 5 setters + 5
   getters test the non-existent path case (returns -5) and
   the invalid handle case (returns -2). The set also
   verifies out-of-range ordinal for `riskLevel`.

## Next step

Remaining work for 1:1 ABI coverage:

1. **PathObject internalAgent binding** — bind a pipe
   handle as the path's internal agent. Requires converting
   a PIPE handle to a P2PInterface, which the bridge can do
   via `TpipeHandleJvm.fromRaw(pipeHandle).target as P2PInterface`.
2. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
3. **Other deep-dive findings** — continue auditing
   uncovered areas.

## ABI symbol count

Before cycle 70: 811 TPipe_* function symbols.
After cycle 70:  821 TPipe_* function symbols (811 + 10 new
exports).
