# Cycle 94 — Junction binding handle getters

## Goal

Expose 5 read-only accessors for the Junction binding slots
(moderator, planner, actor, verifier, adjuster) that were
missing from the C ABI. The fields are `private var
xxxBinding: JunctionBinding?` where the binding holds a
`component: P2PInterface`. The bridge uses Java reflection to
read the `component` sub-field. Returns 0L (NULL handle) when
unset.

## New symbols (5)

| symbol | purpose |
|--------|---------|
| `TPipe_Junction_getModeratorHandle` | P2PInterface handle (moderator role) |
| `TPipe_Junction_getPlannerHandle` | P2PInterface handle (planner role) |
| `TPipe_Junction_getActorHandle` | P2PInterface handle (actor role) |
| `TPipe_Junction_getVerifierHandle` | P2PInterface handle (verifier role) |
| `TPipe_Junction_getAdjusterHandle` | P2PInterface handle (adjuster role) |

## Source mods

### New bridge methods (Kotlin)

5 new methods in `NativeBridge.kt`. A shared private helper
`junctionGetBindingHandle` reads the private `xxxBinding`
field via reflection, then walks into the `JunctionBinding`
data class via `bindingCls.getDeclaredField("component")` to
extract the `component: P2PInterface`, then either returns the
existing handle from `HandleRegistry.findByTarget` or allocates
a new one.

A second helper `junctionFromHandle` is added to centralize
the `TpipeNative.resolveHandle(..., HandleKind.JUNCTION)` +
cast boilerplate.

### New C entry points (Java @CEntryPoint)

5 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. All
return `long` (not int) because the value is a tpipe_handle_t.

### C header

`graalvm_abi.h` gained 5 new function declarations + a
doc comment block.

### C test

`test_junction_binding_handles_cycle94_lifecycle` covers:

* 5 default-NULL (0L) checks for fresh Junction
* 1 invalid-handle returns-0 check

## Test results

2538 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 95 will likely target the
   remaining asymmetric setters/getters (setMemoryPolicyJson,
   setWorkflowRecipe, Manifold setSummaryPipelineHandle, etc.)
   or Manifold / DistributionGrid private fields.
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 94: 968 TPipe_* function symbols.
After cycle 94:  973 TPipe_* function symbols (968 + 5 new
exports).
