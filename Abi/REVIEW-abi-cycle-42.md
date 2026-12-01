# Cycle 42 — TokenBudgetSettings extras + MultimodalContent flags

## Goal

Fill in the two missing per-field accessors identified by the
audit at cycle 39:

1. The 7 boolean fields on `com.TTT.Pipe.TokenBudgetSettings` that
   the standalone TBS handle didn't expose (cycle 23 shipped the
   nullable-int fields + multiPageBudgetStrategy ordinal; cycle 36
   added the per-Pipe mirror accessors but didn't touch the handle).
2. The 6 boolean runtime flags + 1 string field on
   `com.TTT.Pipe.MultimodalContent` that the Content handle
   didn't expose (cycle 2 shipped text + binaryContent add/get;
   the runtime flags were missing).

## New symbols (30)

| Group | Count | Details |
|-------|-------|---------|
| TokenBudgetSettings booleans × 7 | 14 | subtractReasoningFromInput, allowUserPromptTruncation, preserveJsonInUserPrompt, compressUserPrompt, truncateContextWindowAsString, preserveTextMatches, reserveEmptyPageBudget |
| TokenBudgetSettings pageWeights JSON | 2 | get/set |
| MultimodalContent flags × 6 | 12 | IsTerminatePipeline, IsUseSnapshot, IsRepeatPipe, IsPassPipeline, IsInteruptPipeline, IsSkipReasoningPipe (each with Set) |
| MultimodalContent modelReasoning | 2 | get/set as string |
| **Total** | **30** | |

## Source mods

None. The bridge uses the public property accessors on
`TokenBudgetSettings` (a `@Serializable` data class with `var`
fields) and on `MultimodalContent` (also `@Serializable` with `var`
fields). The `contentFromHandle` helper resolves a `CONTENT` handle
to the underlying `MultimodalContent` instance, mirroring the
`tsFromHandle` helper from cycle 41.

## Findings during implementation

1. **Same bootstrap-insertion bug as cycle 41.** The Python script
   that generates the cycle 42 bootstrap code produced a trailing
   `}` and stripped the `}` of `writeOutResult` on insertion. Two
   fixes needed: (a) restore the `}` of `writeOutResult`, (b)
   remove the stray `}`. Same pattern as cycle 41 — the Python
   brace-counter logic for the insertion point is fine, but the
   generated content itself needs to not have a trailing brace
   when it's about to be inserted before the class's closing brace.
   Should fix the generator for cycle 43+.

2. **`@EncodeDefault(EncodeDefault.Mode.NEVER)` on the flag
   fields.** `terminatePipeline`, `useSnapshot`, `tools` are
   declared with `@EncodeDefault(EncodeDefault.Mode.NEVER)` which
   suppresses their default values in JSON serialization. For the
   C ABI this is irrelevant — we're calling the property getter
   directly, not serializing. Just noting that the JSON path would
   have needed the default-value handling, but the property
   accessor path doesn't care.

3. **`interuptPipeline` is a typo that's load-bearing.** The
   Kotlin field is `interuptPipeline` (one "r" — likely a typo of
   "interrupt" that became API). The C symbols use the same
   spelling for consistency. Renaming the Kotlin field would be a
   breaking change for any existing Kotlin consumer. The cycle
   just follows the existing API.

4. **Handle getter for nullable Int fields already covered.** The
   cycle 23 setters for nullable int fields use
   `(value, hasValue: Boolean)` to encode null vs value (similar to
   the per-Pipe mirror setters from cycle 36). The cycle 42
   boolean setters just take a 0/1 int and translate to
   `(value != 0)`. The accessor paths are uniform; only the
   type-encoding conventions differ.

5. **Audit said 7 booleans + pageWeights = 8 fields. Same 7 in the
   audit list for the standalone handle, but with cycle 36's
   per-Pipe mirror setters, the handle versions were redundant
   until now.** Cycle 36 added the per-Pipe path because the
   per-handle path was missing. Cycle 42 closes the gap on the
   handle. Both paths now exist; C users can use whichever is
   more convenient (handle for "construct an isolated settings
   object then apply", pipe for "mutate directly on the running
   pipe").

## Test results

```
[token budget extras + content flags cycle 42]
  PASS  tb                                                 value=...
  PASS  TPipe_TokenBudgetSettings_getSubtractReasoningFromInput default 0
  PASS  TPipe_TokenBudgetSettings_getPreserveJsonInUserPrompt default 1
  PASS  TPipe_TokenBudgetSettings_getReserveEmptyPageBudget default 1
  PASS  TPipe_TokenBudgetSettings_set/getSubtractReasoningFromInput set 1
  PASS  TPipe_TokenBudgetSettings_set/get 3 bools          round-trip
  PASS  TPipe_TokenBudgetSettings_set/getPageWeightsJson   round-trip
  PASS  TPipe_TokenBudgetSettings_setPageWeightsJson       null = 'null'
  PASS  TPipe_TokenBudgetSettings_setPageWeightsJson       rc=-5 (malformed)
  PASS  TPipe_TokenBudgetSettings_setSubtractReasoningFromInput  rc=-2 (invalid handle)
  PASS  content                                            value=...
  PASS  TPipe_Content_setText                              rc=0
  PASS  TPipe_Content_Is* flags                            all default 0
  PASS  TPipe_Content_Set/IsTerminatePipeline              set 1
  PASS  TPipe_Content_Set/Is 5 bools                       all round-trip
  PASS  TPipe_Content_get/setModelReasoning                round-trip
  PASS  TPipe_Content_getModelReasoning                    default ''
  PASS  TPipe_Content_SetTerminatePipeline                 rc=-2 (invalid handle)
  PASS  TPipe_Content_IsTerminatePipeline                 rc=-2 (invalid handle)
  PASS  TPipe_Content_release                              clean teardown
```

**Full suite:** 1147 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 42 result.

## ABI symbol count

Before cycle 42: 563 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 42:  593 TPipe_* function symbols (563 + 30 new) + 284
TPIPE_* defines (unchanged).
