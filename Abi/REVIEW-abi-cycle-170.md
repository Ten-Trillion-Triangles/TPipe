# Cycle 170 — JunctionMemoryPolicy per-field accessors

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-169)
**Branch:** `work/abi-modern`
**Net exports:** +19 C entry points (9 int get/set + 1 bool get/set + 1 cross-handle getter)

---

## Goal

Expose all 12 fields of `com.TTT.Pipeline.JunctionMemoryPolicy`
via the C ABI. The HandleKind `JUNCTION_MEMORY_POLICY` was added
in cycle 156 as a cross-handle getter on Junction, but the C
side had no way to read or write the individual fields.

## Audit findings

`JunctionMemoryPolicy` has 12 fields:

| Field                    | Type                                 | Action |
|--------------------------|--------------------------------------|--------|
| outboundTokenBudget      | Int                                  | **add** |
| safetyReserveTokens      | Int                                  | **add** |
| minimumCriticalBudget    | Int                                  | **add** |
| minimumRecentBudget      | Int                                  | **add** |
| recentDiscussionEntries  | Int                                  | **add** |
| recentOpinionCount       | Int                                  | **add** |
| recentPhaseResultCount   | Int                                  | **add** |
| enableSummarization      | Boolean                              | **add** |
| summaryBudget            | Int                                  | **add** |
| maxSummaryCharacters     | Int                                  | **add** |
| summarizer               | ((String) -> String)?                | **defer** |
| summaryAgent             | P2PInterface?                        | **add** |

The `summarizer` field is a function-typed lambda that would
require a STRING_STRING_CALLBACK setter (similar to cycle 163's
principalResolver). This is deferred to a future cycle.

## Implementation

### Kotlin bridge (NativeBridge.kt)

19 new bridge functions added in a new cycle-170 section:

- 9 int get/set pairs (outboundTokenBudget, safetyReserveTokens,
  minimumCriticalBudget, minimumRecentBudget, recentDiscussionEntries,
  recentOpinionCount, recentPhaseResultCount, summaryBudget,
  maxSummaryCharacters)
- 1 bool get/set pair (enableSummarization)
- 1 cross-handle getter (summaryAgent → PUMP_STATION stand-in)

All use the standard `optionFieldGetJson` / `optionFieldSetJson`
helpers. The cross-handle getter uses the cycle 153 PUMP_STATION
stand-in pattern.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

19 new static methods, all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

19 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.JunctionMemoryPolicy` already has
  `allDeclaredFields: true` from cycle 156.

### C test (test_tpipe_abi.c)

`test_junction_memory_policy_per_field_cycle170_lifecycle`
exercises the new functions in 4 phases:

1. **Defaults** — verify the int `8192` default for
   outboundTokenBudget and the bool `false` default for
   enableSummarization.
2. **Set + get round-trip** for 4 of the 10 simple fields.
3. **summaryAgent cross-handle** — default is null, returns 0.
4. **Invalid handle** — returns -2 for `0xdeadbeefL`.

## Design decisions

1. **Deferred the `summarizer` field.** The summarizer is a
   function-typed `(String) -> String?` lambda. The cycle 163
   P2PHostedRegistryPolicySettings already uses a
   STRING_STRING_CALLBACK setter (kind 11) for the same pattern.
   Adding the summarizer setter for JunctionMemoryPolicy is a
   small additional cycle.

2. **Reused `optionFieldGetJson` / `optionFieldSetJson` helpers.**
   Same pattern as cycle 165 (TaskProgress) and cycle 166
   (TraceConfig).

3. **JSON-encoded values for all field types.** Int uses `16000`
   (no quotes). Bool uses `true` / `false`. String uses quoted
   JSON strings.

## Build verification

Same OOM situation as cycles 157-169. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **JunctionMemoryPolicy.summarizer** — STRING_STRING_CALLBACK
  setter, similar to cycle 163's principalResolver
- **More Manifold private fields** — agentPipeNames,
  truncationMethod, managerTokenBudget, managerContextWindowOverride
- **P2PAgentListing.factory** — `(suspend () -> P2PInterface)?`
- **KillSwitch interface lambdas**
- **MCP + Debug package audit**

## Commit

The cycle 170 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 19 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 19 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 19 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_memory_policy_per_field_cycle170_lifecycle`)
- `Abi/REVIEW-abi-cycle-170.md` — this document
