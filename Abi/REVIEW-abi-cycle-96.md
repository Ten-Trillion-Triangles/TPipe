# Cycle 96 — Junction voting threshold getter

## Goal

Expose 1 read-only accessor that completes the round-trip with
the existing `setVotingThreshold` setter (cycle 8). The threshold
is stored in the private
`com.TTT.Pipeline.DiscussionState.consensusThreshold: Double`
field. Returns the threshold as a `double`.

## New symbols (1)

| symbol | purpose |
|--------|---------|
| `TPipe_Junction_getVotingThreshold` | double (round-trip with setVotingThreshold) |

## Source mods

### New bridge method (Kotlin)

1 new method in `NativeBridge.kt`. Uses the existing
`junctionGetDiscussionState` helper to get the
`DiscussionState` instance, then reads the public
`consensusThreshold: Double` field.

### New C entry point (Java @CEntryPoint)

1 new `@CEntryPoint` declaration in `TPipeBootstrap.java`. The
return type is `double` (not int) because the value is a
floating-point threshold.

### C header

`graalvm_abi.h` gained 1 new function declaration + a
doc comment block.

### C test

`test_asymmetric_getters_cycle95_lifecycle` was extended with:

* `junctionGetVotingThreshold` default = 0.75
* `junctionGetVotingThreshold` round-trip with setVotingThreshold

## Test results

2556 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 97 will likely target the
   remaining Junction accessors (setWorkflowRecipe needs
   its getter in a new name, setMemoryPolicyJson needs a
   read path through workflowState).
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 96: 975 TPipe_* function symbols.
After cycle 96:  976 TPipe_* function symbols (975 + 1 new
export).
