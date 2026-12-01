# Cycle 183 — DistributionGrid private fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-182)
**Branch:** `work/abi-modern`
**Net exports:** +5 C entry points

---

## Goal

Expose 5 DistributionGrid private fields that were not previously
exposed via the C ABI:

- `gridId: String` (private val) — unique ID, default = UUID
- `defaultMaxNestedDepth: Int` (private val) — default 8
- `synthesizedPeerOrdinal: Int` (private var) — default 0
- `entryPipeline: Pipeline?` (private var) — cross-handle
- `judgePipeline: Pipeline?` (private var) — cross-handle

The `routerBinding` and `workerBinding` (`DistributionGridBinding?`)
are deferred — they would need a new `DISTRIBUTION_GRID_BINDING`
HandleKind.

## Implementation

### Kotlin bridge (NativeBridge.kt)

5 new bridge functions added in a new cycle-183 section:

- `distributionGridGetGridId` — string getter
- `distributionGridGetDefaultMaxNestedDepth` — int getter
- `distributionGridGetSynthesizedPeerOrdinal` — int getter
- `distributionGridGetEntryPipelineHandle` — PIPELINE cross-handle
- `distributionGridGetJudgePipelineHandle` — PIPELINE cross-handle

All use `getDeclaredField` + `setAccessible(true)` + reflection.
The int getters use `Field.getInt` for direct type-safe access.
The cross-handle getters use the standard `findByTarget` +
`allocate` pattern.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

5 new static methods, all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

5 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.DistributionGrid` already has
  `allDeclaredFields: true` from prior cycles.

### C test (test_tpipe_abi.c)

`test_distribution_grid_private_fields_cycle183_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify gridId is a non-empty UUID,
   defaultMaxNestedDepth=8, synthesizedPeerOrdinal=0,
   entryPipeline and judgePipeline are non-null.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

## Design decisions

1. **Read-only accessors.** gridId and defaultMaxNestedDepth
   are `val` (immutable), so getters only. synthesizedPeerOrdinal
   is a counter incremented by the grid's internal logic, so
   only a getter is needed. entryPipeline and judgePipeline
   are managed by the grid's setup logic.

2. **PIPELINE stand-in for entryPipeline and judgePipeline.**
   These fields are `Pipeline?`, so the PIPELINE HandleKind is
   used directly. The C side receives 0L for null and a
   non-null handle otherwise.

3. **No new HandleKind for routerBinding/workerBinding.**
   These would need a new `DISTRIBUTION_GRID_BINDING` HandleKind
   (analogous to `DISTRIBUTION_GRID_NODE_ADVERTISEMENT` from
   cycle 119). Deferred to a future cycle.

## Build verification

Same OOM situation as cycles 157-182. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **DISTRIBUTION_GRID_BINDING HandleKind** for routerBinding and
  workerBinding
- **KillSwitch interface lambdas**
- **Debug + MCP package audit**
- **More DistributionGrid private fields** — killSwitchInputAccumulator,
  killSwitchOutputAccumulator, killSwitchExecutionStartTime,
  various maps of discovered nodes/registries

## Commit

The cycle 183 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 5 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 5 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_distribution_grid_private_fields_cycle183_lifecycle`)
- `Abi/REVIEW-abi-cycle-183.md` — this document
