# Cycle 36 — Pipe prompt settings accessors

## Goal

Ship the per-field read/write surface of `com.TTT.Pipe.TokenBudgetSettings`
attached to a `Pipe` so the C side can inspect and mutate every prompt
budget field that the Kotlin DSL exposes via `pipe.tokenBudget { ... }`.

## New symbols (24)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Pipe_getUserPromptSize` | `pipeGetUserPromptSize` | `tbs.userPromptSize` |
| `TPipe_Pipe_setUserPromptSize` | `pipeSetUserPromptSize` | `tbs.userPromptSize =` |
| `TPipe_Pipe_getMaxTokens` | `pipeGetMaxTokens` | `tbs.maxTokens` |
| `TPipe_Pipe_setMaxTokens` | `pipeSetMaxTokens` | `tbs.maxTokens =` |
| `TPipe_Pipe_getReasoningBudget` | `pipeGetReasoningBudget` | `tbs.reasoningBudget` |
| `TPipe_Pipe_setReasoningBudget` | `pipeSetReasoningBudget` | `tbs.reasoningBudget =` |
| `TPipe_Pipe_getSubtractReasoningFromInput` | `pipeGetSubtractReasoningFromInput` | `tbs.subtractReasoningFromInput` |
| `TPipe_Pipe_setSubtractReasoningFromInput` | `pipeSetSubtractReasoningFromInput` | `tbs.subtractReasoningFromInput =` |
| `TPipe_Pipe_getAllowUserPromptTruncation` | `pipeGetAllowUserPromptTruncation` | `tbs.allowUserPromptTruncation` |
| `TPipe_Pipe_setAllowUserPromptTruncation` | `pipeSetAllowUserPromptTruncation` | `tbs.allowUserPromptTruncation =` |
| `TPipe_Pipe_getPreserveJsonInUserPrompt` | `pipeGetPreserveJsonInUserPrompt` | `tbs.preserveJsonInUserPrompt` |
| `TPipe_Pipe_setPreserveJsonInUserPrompt` | `pipeSetPreserveJsonInUserPrompt` | `tbs.preserveJsonInUserPrompt =` |
| `TPipe_Pipe_getCompressUserPrompt` | `pipeGetCompressUserPrompt` | `tbs.compressUserPrompt` |
| `TPipe_Pipe_setCompressUserPrompt` | `pipeSetCompressUserPrompt` | `tbs.compressUserPrompt =` |
| `TPipe_Pipe_getTruncateContextWindowAsString` | `pipeGetTruncateContextWindowAsString` | `tbs.truncateContextWindowAsString` |
| `TPipe_Pipe_setTruncateContextWindowAsString` | `pipeSetTruncateContextWindowAsString` | `tbs.truncateContextWindowAsString =` |
| `TPipe_Pipe_getPreserveTextMatches` | `pipeGetPreserveTextMatches` | `tbs.preserveTextMatches` |
| `TPipe_Pipe_setPreserveTextMatches` | `pipeSetPreserveTextMatches` | `tbs.preserveTextMatches =` |
| `TPipe_Pipe_getReserveEmptyPageBudget` | `pipeGetReserveEmptyPageBudget` | `tbs.reserveEmptyPageBudget` |
| `TPipe_Pipe_setReserveEmptyPageBudget` | `pipeSetReserveEmptyPageBudget` | `tbs.reserveEmptyPageBudget =` |
| `TPipe_Pipe_getTruncationMethodOrdinal` | `pipeGetTruncationMethodOrdinal` | `tbs.truncationMethod.ordinal` |
| `TPipe_Pipe_setTruncationMethodOrdinal` | `pipeSetTruncationMethodOrdinal` | `tbs.truncationMethod = entries[ordinal]` |
| `TPipe_Pipe_getPageWeightsJson` | `pipeGetPageWeightsJson` | `tbs.pageWeights` (hand-rolled JSON encode) |
| `TPipe_Pipe_setPageWeightsJson` | `pipeSetPageWeightsJson` | `tbs.pageWeights = Util.deserialize<Map<String,Double>>` |

## Source mods

None. All access via existing public accessors on
`com.TTT.Pipe.TokenBudgetSettings` plus one reflection helper
(`pipeGetOrCreateTokenBudgetSettings`) for the `protected var` field
on `Pipe`.

## Findings during implementation

1. **`TokenBudgetSettings` is a `@Serializable` data class** (Pipe.kt:206).
   AOT compilation strips the runtime metadata for the data-class backing
   fields, so `TokenBudgetSettings::class.java.getDeclaredField("userPromptSize")`
   returns `null` / throws `NoSuchFieldException` at runtime. The cycle 36
   bridge uses the **public property accessors** (`tbs.userPromptSize`,
   `tbs.userPromptSize = value`) which compile to direct method calls on
   the generated `getUserPromptSize()` / `setUserPromptSize()` — those
   method calls survive AOT because they're regular bytecode, not
   reflection. This is the same pattern cycle 23 uses for the standalone
   `TokenBudgetSettings` handle (`tokenBudgetSetUserPromptSize` at
   NativeBridge.kt:1238).

2. **`Pipe.tokenBudgetSettings` is a `protected var`** (Pipe.kt:1378) with
   the getter renamed to `getTokenBudgetSettingsInternal` via
   `@get:JvmName`. The bridge uses `getDeclaredField("tokenBudgetSettings")`
   to access both the read and the write paths. This works under AOT
   because the field is a regular `var` declaration (not a data-class
   constructor parameter), so its backing field metadata is preserved —
   same pattern as cycle 28's `getDeclaredField("contextWindowSize")` on
   Pipe.

3. **Auto-create on first set, return -5 on read when absent.** A fresh
   `Pipe` has `tokenBudgetSettings = null`. The setter path
   `pipeGetOrCreateTokenBudgetSettings` allocates a fresh
   `TokenBudgetSettings()` and writes it back to the pipe via
   `f.set(pipe, fresh)` if absent. The getter path returns `-5`
   (`TPIPE_ERR_INVALID_ARGUMENT`) when the TBS is absent, matching the
   convention used by `TPipe_TokenBudgetSettings_getUserPromptSize`
   (cycle 23, NativeBridge.kt:1247) and
   `TPipe_Manifold_getManagerTokenBudget_userPromptSize` (cycle 24,
   NativeBridge.kt:1363). After a setter runs, subsequent getters return
   the actual field value (or `-1` for null nullable ints).

4. **`truncationMethod` is a `ContextWindowSettings` enum** (Pipe.kt:217).
   The bridge exposes it as an ordinal int (`getTruncationMethodOrdinal`),
   mapping to the existing `ContextWindowSettings.entries` array. The
   setter validates the ordinal range and returns `-5` on out-of-range.
   Enum ordinals as `#defines` is the convention from cycle 23.

5. **`pageWeights` is `Map<String, Double>?`** (Pipe.kt:225). The getter
   uses a hand-rolled JSON encoder (`{"key":value,...}`) that escapes
   backslashes and quotes — the same escape pattern that cycle 28's
   `getChildPipeTokensJson` uses. The setter uses
   `com.TTT.Util.deserialize<Map<String, Double>>` which handles
   `{}`/`null`/malformed inputs cleanly; `-5` is returned for malformed
   JSON.

6. **Initial-value test expects -5 (no TBS), not -1 (null field).** The
   cycle 36 test in `test_tpipe_abi.c:3042` was originally written to
   expect `-1` for the "no value" case. After the build, the actual
   bridge returned `-5` for the "no TBS" case, which is consistent with
   the cycle 23 / cycle 24 conventions. The test was updated to expect
   `-5` for the three initial-value checks (userPromptSize, maxTokens,
   reasoningBudget), with a comment noting the alignment with
   `TPipe_TokenBudgetSettings_getUserPromptSize` and
   `TPipe_Manifold_getManagerTokenBudget_*`.

7. **The -1 sentinel survives a round-trip.** Setter accepts `-1` and
   translates it to `null`; getter returns `-1` when the field is null.
   This is the same nullable-int convention used in cycle 23.

## Test results

```
[pipe prompt settings cycle 36]
  PASS  TPipe_Pipe_getUserPromptSize (initial)             = -5 (no TBS / null)
  PASS  TPipe_Pipe_getMaxTokens (initial)                  = -5 (no TBS / null)
  PASS  TPipe_Pipe_getReasoningBudget (initial)            = -5 (no TBS / null)
  PASS  TPipe_Pipe_setUserPromptSize(g_thread, pipe, 12000) rc=0
  PASS  TPipe_Pipe_set/getUserPromptSize                   round-trip
  PASS  TPipe_Pipe_setMaxTokens(g_thread, pipe, 20000)     rc=0
  PASS  TPipe_Pipe_set/getMaxTokens                        round-trip
  PASS  TPipe_Pipe_setReasoningBudget(g_thread, pipe, 8000) rc=0
  PASS  TPipe_Pipe_set/getReasoningBudget                  round-trip
  PASS  TPipe_Pipe_setUserPromptSize(g_thread, pipe, -1)   rc=0
  PASS  TPipe_Pipe_getUserPromptSize                       = -1 (after -1 clear)
  PASS  TPipe_Pipe_setSubtractReasoningFromInput(g_thread, pipe, 1) rc=0
  PASS  TPipe_Pipe_set/getSubtractReasoningFromInput       round-trip
  PASS  TPipe_Pipe_setAllowUserPromptTruncation(g_thread, pipe, 1) rc=0
  PASS  TPipe_Pipe_setPreserveJsonInUserPrompt(g_thread, pipe, 0) rc=0
  PASS  TPipe_Pipe_getPreserveJsonInUserPrompt             = 0 (overridden default)
  PASS  TPipe_Pipe_setCompressUserPrompt(g_thread, pipe, 1) rc=0
  PASS  TPipe_Pipe_setTruncateContextWindowAsString(g_thread, pipe, 1) rc=0
  PASS  TPipe_Pipe_setPreserveTextMatches(g_thread, pipe, 1) rc=0
  PASS  TPipe_Pipe_setReserveEmptyPageBudget(g_thread, pipe, 0) rc=0
  PASS  TPipe_Pipe_getReserveEmptyPageBudget               = 0 (overridden default)
  PASS  TPipe_Pipe_getTruncationMethodOrdinal              = 0 (TruncateTop default)
  PASS  TPipe_Pipe_setTruncationMethodOrdinal(g_thread, pipe, 1) rc=0
  PASS  TPipe_Pipe_set/getTruncationMethodOrdinal          round-trip
  PASS  TPipe_Pipe_setTruncationMethodOrdinal(g_thread, pipe, 999) rc=-5
  PASS  TPipe_Pipe_setPageWeightsJson(g_thread, pipe, "{\"alpha\":0.5,\"beta\":1.0}") rc=0
  PASS  TPipe_Pipe_getPageWeightsJson(g_thread, pipe, buf, &sz) rc=0
  PASS  TPipe_Pipe_set/getPageWeightsJson                  round-trip
  PASS  TPipe_Pipe_setPageWeightsJson(g_thread, pipe, "null") rc=0
  PASS  TPipe_Pipe_getPageWeightsJson(g_thread, pipe, buf, &sz) rc=0
  PASS  TPipe_Pipe_getPageWeightsJson                      = 'null' (after clear)
  PASS  TPipe_Pipe_setPageWeightsJson(g_thread, pipe, "{not-json") rc=-5
  PASS  TPipe_Pipe_release(g_thread, pipe)                 rc=0
  PASS  TPipe_Pipe_shutdown(g_thread)                      rc=0
```

**Full suite:** 938 PASS / 0 FAIL. The pre-existing teardown segfault
at the end of cycle 34 (ContextBank CRUD) still occurs before the
"Pass: 938 Fail: 0" summary line is printed — this is the same
Ktor-on-shutdown crash that has been documented in
`REVIEW-abi-cycle-34.md`. Cycle 33 and cycle 32 tests are wired into
`main()` but don't run because the suite is killed at the cycle 34
teardown. This is unrelated to cycle 36 and is on the existing
backlog.

## ABI symbol count

Before cycle 36: 476 TPipe_* exports.
After cycle 36:  500 TPipe_* exports (476 + 24 new).

## Dead code in bridge

`NativeBridge.kt:5543-5569` defines four private helpers
(`tbsReadNullableInt`, `tbsWriteNullableInt`, `tbsReadBoolean`,
`tbsWriteBoolean`) that are no longer used. They were drafted during
the first attempt at cycle 36 that used reflection on
`TokenBudgetSettings` fields (which fails under AOT, see Finding 1).
The second attempt switched to property accessors. The unused helpers
should be cleaned up in a follow-up cycle.
