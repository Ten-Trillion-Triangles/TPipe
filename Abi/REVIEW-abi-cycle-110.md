# Cycle 110 — Pipe data classes

## Scope

30 new exports covering the three Pipe data classes that hold runtime
truncation state:

| Class | Kind | Fields | Exports |
|---|---|---|---|
| `com.TTT.Pipe.TokenUsage` | `data class` with `var` fields | 5 | 10 (get+set) + 2 lifecycle = 12 |
| `com.TTT.Pipe.TruncationPreview` | `data class` with `val` fields | 7 | 7 (get only) + 2 lifecycle = 9 |
| `com.TTT.Pipe.BudgetAllocations` | `data class` with `val` fields | 7 | 7 (get only) + 2 lifecycle = 9 |

**TokenUsage fields:** `inputTokens`, `outputTokens`, `childPipeTokens`,
`totalInputTokens`, `totalOutputTokens`.

**TruncationPreview fields:** `wouldTruncate`, `totalTokensBefore`,
`totalTokensAfter`, `tokensSaved`, `workingContextWindowSpace`,
`allocations`, `perPagePreviews`.

**BudgetAllocations fields:** `contextWindowSize`, `systemPromptTokens`,
`maxOutputTokens`, `reasoningBudgetTokens`, `userPromptTokens`,
`binaryTokens`, `availableForContext`.

## Implementation

Standalone per-field handles, same pattern as cycles 107/108/109. Each
class gets `*_create` / `*_release` for lifecycle plus one
`TPipe_<Class>_<Field>` symbol per field. Setters are exposed only
for `var` fields (TokenUsage); `val` fields are read-only.

Bridge uses `optionFieldGetJson` / `optionFieldSetJson` (introduced
cycle 108) for both read and write. Public Kotlin-generated getters
and setters are invoked via reflection — AOT keeps them reachable
because each is called from a `Method.invoke` site in the bridge.

## Two AOT issues found and fixed

### 1. `Util.serialize(BudgetAllocations)` returns "" in AOT

`BudgetAllocations` is a `data class` without `@Serializable`, so
kotlinx-serialization's `*$$serializer` companion is not auto-generated
and is therefore not in the AOT reachability metadata. `Util.serialize`
falls into its `catch (e: Exception) { "" }` branch and returns empty.

This silently broke `TPipe_TruncationPreview_getAllocations`: the
bridge returned 0 (TPIPE_OK) but wrote an empty buffer, leaving the
caller's `sz` corrupted for the next call.

**Fix:** added a hand-built JSON path for `BudgetAllocations` in
`optionFieldGetJson`, matching the existing pattern for `List<*>` and
`Map<*,*>`.

### 2. `writeOutResult` would read past the end of `outBuf`

`copyStringOut` sets `bufferSize[0] = required` *before* checking
`buffer.size < required`. When the buffer is too small, it returns
-4 but `sizeHolder[0]` is already the (larger) required size. The
old `writeOutResult` blindly copied `sizeHolder[0]` bytes out of
`outBuf`, reading past the end and throwing
`ArrayIndexOutOfBoundsException`.

The previous cycles (107/108/109) had no failures because their
tests always re-initialized `sz = sizeof(buf)` between calls. Cycle
110's test was less careful and tripped the bug.

**Fix:** added `outBuf.length >= sizeHolder[0]` to the guard in
`writeOutResult`. Now writes are skipped when the buffer is too
small; the bridge return code still carries the -4 error to the
caller.

## Test fixes

Cycle 110's C test reused `sz` across calls without re-initializing
it, which is fragile when the previous call's JSON is small. Rewrote
to insert `sz = sizeof(buf);` before each `EXPECT_RC(...getXxx...)`
call, matching the cycle 108/109 convention. Also re-fixed the three
original `int sz;` uninitialized declarations in
TokenUsage/TruncationPreview/BudgetAllocations sections.

## Coverage deltas

- **Cumulative symbols:** 1194 → 1224 (+30)
- **Cumulative PASS:** 3045 → 3105 (+60 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added `com.TTT.Pipe.{TokenUsage,
  TruncationPreview, BudgetAllocations}` to `reachability-metadata.json`
  with `allDeclaredFields: true` and `allDeclaredMethods: true`

## Next candidates

- Cycle 111: P2P data classes (`AgentDescriptor`, `AgentRequest`,
  `CustomJsonSchema`, `Permissions`) per-field handles — ~30-40
  symbols likely
- Cycle 112+: P2P hosted registry models per-field handles
- Long term: Kotlin lambda FFI (unblocks ~30+ function-typed setters)
