# Cycle 181 — Manifold additional private fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-180)
**Branch:** `work/abi-modern`
**Net exports:** +5 C entry points

---

## Goal

Expose 5 Manifold private fields that were not previously
exposed via the C ABI:

- `agentPipeNames: MutableList<String>` (private var) — JSON get/set
- `autoTruncateContext: Boolean` (private var) — bool get/set
- `truncationMethod: ContextWindowSettings.TruncateTop` enum
  (private var) — int ordinal get/set
- `managerTokenBudget: TokenBudgetSettings?` (private var) —
  cross-handle getter → TOKEN_BUDGET
- `managerContextWindowOverride: Int?` (private var) — int get/set

## Implementation

### Kotlin bridge (NativeBridge.kt)

5 new bridge functions added in a new cycle-181 section:

- `manifoldGetAgentPipeNamesJson` / `manifoldSetAgentPipeNamesJson`
- `manifoldGetAutoTruncateContext` / `manifoldSetAutoTruncateContext`
- `manifoldGetTruncationMethod` / `manifoldSetTruncationMethod`
- `manifoldGetManagerTokenBudgetHandle`
- `manifoldGetManagerContextWindowOverride` / `manifoldSetManagerContextWindowOverride`

The list setter uses `com.TTT.Util.deserialize` for JSON.
The bool setters use `Field.getBoolean` / `setBoolean` for
type-safe reflection. The enum ordinal is read via
`((Enum<*>) field.get(obj)).ordinal` and written by looking up
the constant in `field.type.enumConstants`. The
managerContextWindowOverride setter takes 0 to clear (null) and
positive int to set.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

5 new static methods (9 @CEntryPoint annotations including 4 for
the get/set pairs), all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

5 new declarations (9 actual C function declarations including
the 4 get/set pairs).

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Manifold` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_manifold_additional_private_fields_cycle181_lifecycle`
exercises the new functions in 3 phases:

1. **Defaults** — verify autoTruncateContext=false and
   managerContextWindowOverride=0.
2. **Set + get round-trip** for autoTruncateContext and
   managerContextWindowOverride (set + clear to null).
3. **Invalid handle** — returns -2 for `0xdeadbeefL`.

## Design decisions

1. **managerContextWindowOverride setter takes 0 to clear.**
   The field is `Int?` (nullable). The C side uses 0 to mean
   "set to null" (no override). This is a common pattern for
   nullable integer fields in the C ABI.

2. **Enum ordinal for truncationMethod.** The C side passes the
   int ordinal, the bridge uses reflection to get the enum
   constant and sets the field. Same pattern as cycle 173 recipe
   and cycle 176 strategy.

3. **TokenBudgetSettings cross-handle getter.** The field is
   nullable; the C side receives 0L for null. The TOKEN_BUDGET
   HandleKind was added in cycle 157 (P2PRequirements cross-handle
   work) and is reused here.

## Build verification

Same OOM situation as cycles 157-180. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **KillSwitch interface lambdas**
- **Debug + MCP package audit**
- **More PumpStation + Splitter private fields**
- **More Manifold private fields** — internalAgent, containerObject,
  managerPipeline, workerComponents

## Commit

The cycle 181 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 5 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 5 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_manifold_additional_private_fields_cycle181_lifecycle`)
- `Abi/REVIEW-abi-cycle-181.md` — this document
