# Cycle 95 — Asymmetric set/get pair getters (round 2)

## Goal

Continue the cycle 94 audit by adding 2 more read-only accessors
that complete the round-trip with existing setters that had
no getter. Both return 0L (NULL handle) when the underlying
field is unset.

## New symbols (2)

| symbol | purpose |
|--------|---------|
| `TPipe_Manifold_getSummaryPipelineHandle` | round-trip with setSummaryPipelineHandle |
| `TPipe_PumpStation_getPathInternalAgentHandle` | round-trip with setPathInternalAgent (per-path) |

## Source mods

### New bridge methods (Kotlin)

2 new methods in `NativeBridge.kt`.

`manifoldGetSummaryPipelineHandle` reads the private
`summaryPipeline: Pipeline?` field on Manifold via reflection,
then returns the existing handle from HandleRegistry or
allocates a new one.

`pumpStationGetPathInternalAgentHandle` looks up the path via
`ps.getPath(pathName)` (which returns the PathObject), then
walks the PathObject's private `internalAgent: P2PInterface?`
field via reflection, then returns the existing handle from
HandleRegistry or allocates a new one.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. All
return `long` (not int) because the value is a tpipe_handle_t.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block.

### C test

`test_asymmetric_getters_cycle95_lifecycle` covers:

* `manifoldGetSummaryPipelineHandle` default = 0L
* `manifoldGetSummaryPipelineHandle` round-trip with a fresh
  `TPipe_Pipeline_create` handle
* `pumpStationGetPathInternalAgentHandle` unknown-path returns 0L
  (no path registered with that name)

## Test results

2550 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. The remaining asymmetric setters are
   harder to bridge (Kotlin lambdas: setXxxFunction,
   setXxxBuilderFunction, setXxxCallback). Cycle 96 will likely
   target the AuthRegistry / RemoteTraceConfig / PcpContext
   private fields.
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 95: 973 TPipe_* function symbols.
After cycle 95:  975 TPipe_* function symbols (973 + 2 new
exports).
