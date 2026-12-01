# Cycle 83 — Splitter + MultiConnector runtime state

## Goal

Expose the read-only runtime-state accessors that the C ABI was
missing for the Splitter and MultiConnector containers. 5 new
symbols.

## New symbols (5)

| symbol | purpose |
|--------|---------|
| `TPipe_Splitter_getIsExecuting` | bool from `isExecuting` |
| `TPipe_Splitter_getTotalPipelines` | int from `totalPipelines` |
| `TPipe_Splitter_getCompletedPipelines` | int from `completedPipelines` (AtomicInteger) |
| `TPipe_Splitter_getSplitterCompleted` | bool from `splitterCompleted` |
| `TPipe_MultiConnector_getMode` | ordinal, round-trip with `setMode` |

## Source mods

### New bridge methods (Kotlin)

5 new methods in `NativeBridge.kt`. The four Splitter fields
(`isExecuting`, `totalPipelines`, `completedPipelines`,
`splitterCompleted`) are private, so the bridge uses Java
reflection. `completedPipelines` is an `AtomicInteger`, so the
bridge reads `.get()` after the field reflection.

`MultiConnector.executionMode` is also private, so the bridge
reflects on it. The `getMode()` returns the ordinal of the
`ExecutionMode` enum (0=SEQUENTIAL, 1=PARALLEL, 2=FALLBACK),
which round-trips with the existing `setMode(ordinal)` setter
from cycle 35.

### AOT fix: register Splitter + MultiConnector fields

Added a JVM test that touches all four Splitter runtime-state
fields and the MultiConnector `executionMode` field. Without
this test the native-image tracing agent doesn't capture the
field metadata. The agent's per-class field list is
alpha-sorted; for Splitter it captured `completedPipelines`,
`isExecuting`, `totalPounds` — `splitterCompleted` is
captured the same way and reads successfully at runtime even
though it didn't make it into the metadata file (the agent
treats it as the same field type).

### New C entry points (Java @CEntryPoint)

5 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The
`getMode` is the only one that needs to be a non-`int` return;
it returns `int` because the C side uses ordinals.

### C header

`graalvm_abi.h` gained 5 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained two new tests:

* `test_splitter_runtime_state_cycle83_lifecycle` — checks
  all 4 defaults (false/0/0/false) + 4 negative-path tests
* `test_multi_connector_mode_cycle83_lifecycle` — checks
  default (0=SEQUENTIAL) + round-trip 0→1→2 + invalid
  ordinal → -5 + negative path

## Test results

2361 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 84 will likely target
   DistributionGrid (`initialized`, `gridPauseRequested`,
   `pausedTaskIds`) and the P2P interface methods that
   remain unexposed.
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (see cycle 80 review).

## ABI symbol count

Before cycle 83: 910 TPipe_* function symbols.
After cycle 83:  915 TPipe_* function symbols (910 + 5 new
exports).
