# Cycle 48 — Junction/Manifold workflow + summary setters

## Goal

Ship the 5 remaining setters on Junction and Manifold that the cycle
30 and cycle 39 audits identified as missing. The basic setters
(`setStrategy`, `setRounds`, `setVotingThreshold`, `setMaxNestedDepth`,
`setModeratorIntervention` on Junction; `setMaxLoopIterations`,
`setContextWindowSize`, `setTruncationMethod` on Manifold) were
already in the C ABI from cycles 29-30.

`setSummaryAgent` on Junction takes a P2PInterface handle and lands
in a follow-up cycle (cycle 50+).

## New symbols (5)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Junction_setMemoryPolicyJson` | `junctionSetMemoryPolicyJson` | `Junction.setMemoryPolicy(JunctionMemoryPolicy)` |
| `TPipe_Junction_setWorkflowRecipe` | `junctionSetWorkflowRecipe` | `Junction.setWorkflowRecipe(JunctionWorkflowRecipe)` |
| `TPipe_Manifold_setSummaryMode` | `manifoldSetSummaryMode` | `Manifold.setSummaryMode(SummaryMode)` |
| `TPipe_Manifold_setSummaryMiniBankKey` | `manifoldSetSummaryMiniBankKey` | `Manifold.setSummaryMiniBankKey(String)` |
| `TPipe_Manifold_setInjectSummaryIntoMiniBank` | `manifoldSetInjectSummaryIntoMiniBank` | `Manifold.setInjectSummaryIntoMiniBank(Boolean)` |

`JunctionWorkflowRecipe` and `SummaryMode` ordinals were already in
the C ABI from cycle 40. `JunctionMemoryPolicy` is `@Serializable`
with `@Transient summarizer/summaryAgent` fields, so the JSON hop
ignores them.

## Source mods

None on the TPipe side. All 5 setter methods exist as public methods
on their respective container classes. `JunctionMemoryPolicy` is the
existing `com.TTT.Pipeline.JunctionMemoryPolicy` `@Serializable`
data class.

## Findings during implementation

1. **`JunctionMemoryPolicy` round-trips cleanly under AOT.** Unlike
   `DistributionGridRoutingPolicy` (cycle 46), this policy's
   `Util.deserialize` worked the first time. All 10 non-transient
   fields are simple primitives (`Int`, `Boolean`) and kotlinx
   serialization's runtime reflection is happy. The round-trip test
   passes: `outboundTokenBudget: 4096` writes and reads correctly.

2. **`{}` is a valid `JunctionMemoryPolicy` JSON.** kotlinx.serialization
   with `explicitNulls=false` parses an empty object into a
   `JunctionMemoryPolicy` with all defaults — the data class
   `var outboundTokenBudget: Int = 8192` and friends supply the
   defaults. The cycle 48 test verifies this (the C test sends
   `{}` and expects `rc=0`).

3. **`JunctionWorkflowRecipe` has 7 ordinals (0-6).** Verified by
   iterating the loop `for (int ord = 0; ord <= 6; ord++)` and
   expecting `rc=0` for each. The Kotlin enum
   `JunctionWorkflowRecipe` has 7 entries: `DISCUSSION_ONLY`,
   `VOTE_ACT_VERIFY_REPEAT`, `ACT_VOTE_VERIFY_REPEAT`,
   `VOTE_PLAN_ACT_VERIFY_REPEAT`, `PLAN_VOTE_ACT_VERIFY_REPEAT`,
   `VOTE_PLAN_OUTPUT_EXIT`, `PLAN_VOTE_ADJUST_OUTPUT_EXIT`.

4. **`setSummaryMiniBankKey("")` and `setSummaryMiniBankKey("   ")`
   both return -5 (INVALID_ARGUMENT).** The Kotlin
   `require(key.isNotBlank())` rejects blank keys. The bridge
   short-circuits with the same check before calling
   `Manifold.setSummaryMiniBankKey`.

5. **`setInjectSummaryIntoMiniBank` takes `int enabled` (0/1) on
   the C side.** The Java entry point converts to Kotlin `Boolean`
   via `enabled != 0`. Any non-zero value is truthy, matching the
   TPipe C ABI convention used elsewhere for boolean out-of-bool
   ordinals.

## Test results

```
[junction/manifold workflow+summary setters cycle 48]
  PASS  TPipe_Junction_setMemoryPolicyJson                rc=0
  PASS  TPipe_Junction_setMemoryPolicyJson                malformed -> -5
  PASS  TPipe_Junction_setMemoryPolicyJson                {} -> rc=0
  PASS  TPipe_Junction_setMemoryPolicyJson                invalid handle -> -2
  PASS  TPipe_Junction_setWorkflowRecipe                  0..6 all OK
  PASS  TPipe_Junction_setWorkflowRecipe                  ord=99 -> -5
  PASS  TPipe_Junction_setWorkflowRecipe                  ord=-1 -> -5
  PASS  TPipe_Junction_setWorkflowRecipe                  invalid handle -> -2
  PASS  TPipe_Manifold_setSummaryMode                     APPEND + REGENERATE
  PASS  TPipe_Manifold_setSummaryMode                     ord=99 -> -5
  PASS  TPipe_Manifold_setSummaryMode                     invalid handle -> -2
  PASS  TPipe_Manifold_setSummaryMiniBankKey              ok
  PASS  TPipe_Manifold_setSummaryMiniBankKey              "" -> -5
  PASS  TPipe_Manifold_setSummaryMiniBankKey              "   " -> -5
  PASS  TPipe_Manifold_setSummaryMiniBankKey              invalid handle -> -2
  PASS  TPipe_Manifold_setInjectSummaryIntoMiniBank       1 + 0
  PASS  TPipe_Manifold_setInjectSummaryIntoMiniBank       invalid handle -> -2
```

**Full suite:** 1449 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 48 result.

## ABI symbol count

Before cycle 48: 663 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 48:  668 TPipe_* function symbols (663 + 5 new) + 284
TPIPE_* defines (unchanged).
