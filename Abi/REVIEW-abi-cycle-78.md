# Cycle 78 — Junction strategy + moderator intervention getters

## Goal

Add the missing getters for two Junction setters the C ABI
already has:
- `getStrategy()` — returns the ordinal of the current
  `DiscussionStrategy`
- `isModeratorInterventionEnabled()` — returns 1 if the
  moderator can intervene during a discussion

## New symbols (2)

| symbol | purpose |
|--------|---------|
| `TPipe_Junction_getStrategy` | returns `DiscussionStrategy` ordinal |
| `TPipe_Junction_isModeratorInterventionEnabled` | returns 1/0 for the moderator-intervention flag |

## Source mods

### New bridge methods (Kotlin)

2 new methods in `NativeBridge.kt`. Both use Java reflection
on the `private` fields of `Junction` (`moderatorInterventionEnabled`)
and `Junction.discussionState.strategy`.

The strategy is matched against `DiscussionStrategy.entries()`
to find its ordinal. The `Enum.ordinal` field is private and
the JVM rejects reflective access in native-image, so the
match-by-equality approach is used.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_junction_strategy_getter_cycle78_lifecycle` covering:

- Default strategy is a valid ordinal (0..4)
- Set + get round-trip
- Default `isModeratorInterventionEnabled` is 0 or 1
- Set + get round-trip
- Invalid handle returns -2

### New JVM test (cycle 65/75 pattern)

Added a JVM test in `NativeBridgeTest.kt` that exercises
`Junction.discussionState` and its `strategy` field via
Java reflection. Without this, the native-image agent
doesn't capture the field metadata and the bridge returns
-1 with "DiscussionState has no fields".

## Test results

```
[junction strategy getter cycle 78]
  PASS  getStrategy (default)                              = 0
  PASS  setStrategy + getStrategy                           round-trip
  PASS  isModeratorInterventionEnabled (default)            = 1
  PASS  setModeratorIntervention + isModeratorInterventionEnabled round-trip
  PASS  getStrategy (invalid handle)                        rc=-2
  PASS  isModeratorInterventionEnabled (invalid handle)       rc=-2
```

**Full suite:** 2182 PASS / 0 FAIL (up from 2170 in cycle 77
= +12 new assertions).

## Findings during implementation

1. **Junction.discussionState and DiscussionState.strategy
   are private.** The bridge uses Java reflection with
   `setAccessible(true)` to read them. The AOT reflect-config
   needed to know about the field metadata, which the JVM
   test in this cycle provides.

2. **Enum.ordinal is private and often blocked in native-image.**
   Instead of reflecting on `Enum.ordinal`, the bridge
   matches the strategy value against `DiscussionStrategy.entries()`
   to find the index. This avoids the AOT reflect-config gap
   for `java.lang.Enum.ordinal`.

3. **The default value works correctly.** A freshly-created
   Junction has `strategy = SIMULTANEOUS` (ordinal 0) and
   `moderatorInterventionEnabled = true`. The C test verifies
   the default values and the round-trip.

## Next step

Remaining work for 1:1 ABI coverage:

1. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
2. **Other deep-dive findings** — continue auditing
   uncovered areas. The remaining work is in obscure
   edge cases (per-field accessors on private fields,
   complex nested objects, etc.) or in features that
   require FFI for Kotlin lambdas.

## ABI symbol count

Before cycle 78: 861 TPipe_* function symbols.
After cycle 78:  863 TPipe_* function symbols (861 + 2 new
exports).
