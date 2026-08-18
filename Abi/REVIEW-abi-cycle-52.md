# Cycle 52 — ConverseHistory extras

## Goal

Ship the remaining ConverseHistory accessors (getAt, removeAt,
getHistoryJson) on top of the cycle 50 add/getSize/clear. ConverseHistory
is the per-pipe conversation log used by every container that
maintains a turn history; making it fully accessible from the C ABI
closes the loop on multi-turn inspection and editing.

## New symbols (3)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_ConverseHistory_getAtJson` | `converseHistoryGetAtJson` | `ConverseHistory.history[index]` |
| `TPipe_ConverseHistory_removeAt` | `converseHistoryRemoveAt` | `ConverseHistory.history.removeAt(index)` |
| `TPipe_ConverseHistory_getHistoryJson` | `converseHistoryGetHistoryJson` | `ConverseHistory` (full serialize) |

`getAtJson` and `getHistoryJson` return JSON-encoded values via
`Util.serialize`. ConverseData is `@Serializable`; ConverseHistory
itself is also `@Serializable` with `@EncodeDefault.NEVER` on the
`history` field (the `[]` default is omitted when serializing).

`removeAt` returns -5 (INVALID_ARGUMENT) for out-of-range indices
(negative or `>= size`), matching the convention from cycles 41-46.

## Source mods

None on the TPipe side. All 3 operations are direct field accesses
on the existing `history: MutableList<ConverseData>` field.

## Findings during implementation

1. **`getAtJson` returns the full `ConverseData` JSON shape.**
   ConverseData has `role`, `content`, and `uuid` fields. The
   `uuid` is the per-turn UUID assigned by `setUUID()` on add.
   The cycle 52 test verifies the round-trip: add a turn with
   text "user hello" then getAt(0) and check the JSON contains
   both the role string ("user") and the content text ("hello").

2. **`removeAt(1)` followed by `getSize` returns the new size.**
   The cycle 52 test adds 3 turns, removes the middle one
   (`removeAt(1)`), and verifies that the size drops from 3 to 2.
   This is the same pattern as the existing `contextBank
   _evictTodoListFromMemory` test in cycle 49.

3. **`getHistoryJson` returns `{"history": [...]}`.** The
   outer object wraps the `history: MutableList<ConverseData>`
   field. The test verifies the `"history"` field name is
   present in the output JSON. The list contents are an array
   of ConverseData objects.

## Test results

```
[converse history extras cycle 52]
  PASS  TPipe_ConverseHistory_getSize after 3 adds         == 3
  PASS  TPipe_ConverseHistory_getAtJson(0)                 contains user+hello
  PASS  TPipe_ConverseHistory_getAtJson(1)                 contains agent+world
  PASS  TPipe_ConverseHistory_getAtJson(99, NULL, NULL)    rc=-3 (NULL_ARGUMENT)
  PASS  TPipe_ConverseHistory_getAtJson(99, ...)           rc=-5 (out of range)
  PASS  TPipe_ConverseHistory_getAtJson(invalid handle)    rc=-2
  PASS  TPipe_ConverseHistory_getHistoryJson               contains 'history' field
  PASS  TPipe_ConverseHistory_removeAt(1)                  rc=0
  PASS  TPipe_ConverseHistory_getSize                      == 2 after removeAt(1)
  PASS  TPipe_ConverseHistory_removeAt(99)                 rc=-5
  PASS  TPipe_ConverseHistory_removeAt(-1)                 rc=-5
  PASS  TPipe_ConverseHistory_removeAt(invalid handle)     rc=-2
```

**Full suite:** 1651 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 52 result.

## ABI symbol count

Before cycle 52: 724 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 52:  727 TPipe_* function symbols (724 + 3 new) + 284
TPIPE_* defines (unchanged).
