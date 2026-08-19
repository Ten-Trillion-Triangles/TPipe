# Cycle 93 — PumpStation agent handle getters

## Goal

Expose 8 read-only accessors for the agent slots on PumpStation
that were missing from the C ABI. The fields are
`private var` or `internal var`; the bridge uses Java reflection
to read them. Each getter returns a `tpipe_handle_t` (long)
that either aliases an existing agent handle (if the agent was
registered) or 0L when the agent is unset.

## New symbols (8)

| symbol | purpose |
|--------|---------|
| `TPipe_PumpStation_getInterventionAgentHandle` | P2PInterface? handle |
| `TPipe_PumpStation_getHealthAgentHandle` | P2PInterface? handle |
| `TPipe_PumpStation_getLorebookAgentHandle` | P2PInterface? handle |
| `TPipe_PumpStation_getSummaryAgentHandle` | P2PInterface? handle |
| `TPipe_PumpStation_getGoalAgentHandle` | P2PInterface? handle |
| `TPipe_PumpStation_getPostGoalAgentHandle` | P2PInterface? handle |
| `TPipe_PumpStation_getPreInitAgentHandle` | P2PInterface? handle |
| `TPipe_PumpStation_getPathSafetyAgentHandle` | P2PInterface? handle |

## Source mods

### New bridge methods (Kotlin)

8 new methods in `NativeBridge.kt`. A shared private helper
`pumpStationGetAgentHandle` reads the private field via
reflection, then either returns the existing handle from
`HandleRegistry.findByTarget` (when the agent was set via
`setXxxAgent(Pipeline)` and the handle was kept) or allocates
a new handle via `HandleRegistry.allocate`.

### New C entry points (Java @CEntryPoint)

8 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. All
return `long` (not int) because the value is a tpipe_handle_t.

### C header

`graalvm_abi.h` gained 8 new function declarations + a
doc comment block.

### C test

`test_pump_station_agent_handles_cycle93_lifecycle` covers:

* 8 default-NULL (0L) checks for fresh PumpStation
* 1 invalid-handle returns-0 check

## Test results

2529 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — cycle 94 will likely target the
   setters that have no getter (setInjectSummaryIntoMiniBank
   already has a getter from cycle 91). Look for asymmetric
   get/set pairs across the C ABI.
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 93: 960 TPipe_* function symbols.
After cycle 93:  968 TPipe_* function symbols (960 + 8 new
exports).
