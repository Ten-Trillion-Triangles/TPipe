# Cycle 41 — TruncationSettings handle + 21 per-field accessors

## Goal

Ship a `TruncationSettings` handle in the C ABI so a C user can
construct, mutate, and apply a `com.TTT.Pipe.TruncationSettings`
instance exactly the way a Kotlin user can. Cycle 6 added
`getMultiplyWindowSizeBy` / `getFavorWholeWords` etc. on Pipe
itself, but the 18 properties of the `TruncationSettings` data
class (pageWeights, dictionaryLocale, binaryTokenEstimation,
binaryEncoder, etc.) had no path to the C ABI.

## New symbols (43)

| Group | Count | Details |
|-------|-------|---------|
| Lifecycle | 2 | `TPipe_TruncationSettings_create/release` |
| Boolean fields × 8 | 16 | countSubWordsInFirstWord, favorWholeWords, countOnlyFirstWordFound, splitForNonWordChar, alwaysSplitIfWholeWordExists, countSubWordsIfSplit, fillMode, fillAndSplitMode |
| Int fields × 4 | 8 | multiplyWindowSizeBy, nonWordSplitCount, binaryEncoderThresholdBytes, binaryChunkSizeBytes |
| Double fields × 2 | 4 | tokenCountingBias, binaryFudgeFactor |
| Ordinal fields × 2 | 4 | multiPageBudgetStrategy, binaryTokenEstimation |
| String fields × 2 | 4 | dictionaryLocale, dictionaryPath |
| JSON fields × 2 | 4 | pageWeightsJson, binaryMimeOverrideJson (getter+setter each) |
| Pipe apply | 1 | `TPipe_Pipe_setTruncationSettings` |

Plus 4 new `TPIPE_BEM_*` defines for
`com.TTT.Context.Dictionary.BinaryEstimationMode`
(PER_ENCODER_RULE=0, PER_MIME_TYPE=1, EXTERNAL_ENCODER=2, HYBRID=3).

## Source mods

None. The bridge uses the public property accessors on
`TruncationSettings` (which is a data class with `var` fields), and
the `HandleKind.TRUNCATION_SETTINGS` entry was already in the enum
(cycle 1 reserved it; cycle 41 is the first user).

## Findings during implementation

1. **`truncationSettings` is on `TokenBudgetSettings`, not on
   `Pipe`.** First attempt at `pipeSetTruncationSettings` did
   `getDeclaredField("truncationSettings")` on `Pipe::class.java` and
   crashed under AOT with `NoSuchFieldException`. The field is
   actually inside the `TokenBudgetSettings` data class
   (`Pipe.kt:236`). Fixed by reflecting on `Pipe.tokenBudgetSettings`,
   getting or creating the TBS, then writing
   `tbs.truncationSettings = ts`. This matches the Kotlin usage
   pattern in `Pipe.execute` where the provider's TBS is created on
   demand and the truncation override is layered on top.

2. **`Double.NaN` for error returns on Double-valued getters.**
   The pattern `if (TpipeAbiFeature.PIPELINE.not()) return -7` works
   for `Int`-returning functions because `-7` is an `Int`. For
   `Double`-returning functions, that would fail with
   "type mismatch: expected Double, actual Int". Used `Double.NaN`
   instead, which is the standard sentinel for "no value". The C
   side can detect it with `isnan()`.

3. **Build-scripted Kotlin code via Python generator.** The 43
   bridge functions all follow the same shape: handle resolution +
   feature-flag check + property read/write. Wrote a Python
   generator that emitted the bridge, bootstrap, header, and test
   blocks. This avoided ~500 lines of hand-written boilerplate and
   the 8 vs 16 vs 32 field counts that would otherwise be a copy-paste
   error minefield. The generator's output is committed as
   `/tmp/cycle41_bridge.txt` (deleted after build) and
   inline in the bridge file.

4. **Bootstrap insertion bug.** First insertion of the cycle 41
   bootstrap block had two issues: (a) the
   `writeOutResult` method's closing `}` was stripped, causing
   the class structure to be malformed (the compiler parsed
   everything after the missing `}` as a "compact source file"
   in implicit-class mode), and (b) the cycle 41 code had its own
   stray `}` at the end that closed the class early. Both were
   mechanical copy-paste errors in the Python insertion script;
   fixed by re-running the build, reading the error positions, and
   manually restoring the missing brace. The script's brace-counter
   logic for the insertion point was correct (it found the class's
   closing `}` at offset 301358), but the inserted content
   itself had a trailing `}` that shouldn't have been there.

5. **Bootstrap `TpipeHandleJvm.fromRaw` vs `.getRaw()`.** First
   attempt at `TPipe_TruncationSettings_create` had
   `.getRaw()` on the result of `createTruncationSettings()`. The
   Kotlin value class `TpipeHandle` has `@JvmInline value class`
   semantics, so the Java side gets the raw `long` directly — no
   `.getRaw()` call needed. Same pattern as
   `TPipe_TokenBudgetSettings_create` (cycle 9). The build error
   `long cannot be dereferenced` was the first signal; the fix was
   to remove `.getRaw()`.

6. **`binaryEncoder` field intentionally not exposed.** It's a
   `BpeEncoder` interface (not a value or data class). The C ABI
   has no `BpeEncoder` handle type, and adding one would require
   building a method-handle bridge (the interface has an
   `encode(String): IntArray` method that takes a string and
   returns a typed array). That scope is the
   suspend-callback cycle.

## Test results

```
[truncation settings handle cycle 41]
  PASS  ts                                                 value=...
  PASS  TPipe_TruncationSettings_getMultiplyWindowSizeBy   default 0
  PASS  TPipe_TruncationSettings_getFavorWholeWords        default 1
  PASS  TPipe_TruncationSettings_getSplitForNonWordChar    default 1
  PASS  TPipe_TruncationSettings_set/getFavorWholeWords    set 0 round-trip
  PASS  TPipe_TruncationSettings_set/getAlwaysSplitIfWholeWordExists set 1
  PASS  TPipe_TruncationSettings_set/getFillMode/AndSplitMode round-trip
  PASS  TPipe_TruncationSettings_set/getMultiplyWindowSizeBy set 3
  PASS  TPipe_TruncationSettings_set/getNonWordSplitCount  set 7
  PASS  TPipe_TruncationSettings_set/getBinaryEncoderThresholdBytes
  PASS  TPipe_TruncationSettings_set/getBinaryChunkSizeBytes
  PASS  TPipe_TruncationSettings_set/getTokenCountingBias
  PASS  TPipe_TruncationSettings_set/getBinaryFudgeFactor
  PASS  TPipe_TruncationSettings_getMultiPageBudgetStrategy default -5 (null)
  PASS  TPipe_TruncationSettings_set/getMultiPageBudgetStrategy set DYNAMIC_FILL
  PASS  TPipe_TruncationSettings_getBinaryTokenEstimation  default HYBRID
  PASS  TPipe_TruncationSettings_set/getBinaryTokenEstimation EXTERNAL_ENCODER
  PASS  TPipe_TruncationSettings_setBinaryTokenEstimation   rc=-5 (out-of-range)
  PASS  TPipe_TruncationSettings_getDictionaryLocale       default 'null'
  PASS  TPipe_TruncationSettings_set/getDictionaryLocale   set 'ja'
  PASS  TPipe_TruncationSettings_set/getDictionaryPath     round-trip
  PASS  TPipe_TruncationSettings_setDictionaryLocale       empty = null
  PASS  TPipe_TruncationSettings_getPageWeightsJson        default 'null'
  PASS  TPipe_TruncationSettings_set/getPageWeightsJson    round-trip
  PASS  TPipe_TruncationSettings_setPageWeightsJson         rc=-5 (malformed)
  PASS  TPipe_TruncationSettings_setPageWeightsJson         null = 'null'
  PASS  TPipe_TruncationSettings_set/getBinaryMimeOverrideJson round-trip
  PASS  TPipe_Pipe_setTruncationSettings                   rc=0
  PASS  TPipe_Pipe_setTruncationSettings                   rc=-2 (invalid handle)
  PASS  TPipe_TruncationSettings_setFavorWholeWords        rc=-2 (invalid handle)
```

**Full suite:** 1103 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 41 result.

## ABI symbol count

Before cycle 41: 520 TPipe_* function symbols + 280 TPIPE_* defines.
After cycle 41:  563 TPipe_* function symbols (520 + 43 new) + 284
TPIPE_* defines (280 + 4 new for BinaryEstimationMode).
