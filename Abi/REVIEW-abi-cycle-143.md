# Cycle 143 — Context var subset (audit follow-up)

## Scope

4 new HandleKinds from the Context audit, exposed via 34 new TPipe_* exports (all with var fields). Plus 2 retro for `LoreBookQueryResult.entry` (cycle 142 deferred until LoreBook became a HandleKind).

| Type | Fields | Breakdown |
|------|--------|-----------|
| `LoreBook` | 6 | 6 var (key, value, weight, linkedKeys, aliasKeys, requiredKeys) |
| `ConverseData` | 3 (2 exposed) | role: ConverseRole, content: MultimodalContent (exposed); internal uuid (deferred) |
| `MemoryErrorResponse` | 2 | errorType: MemoryErrorType, message |
| `TodoList` | 3 (2 exposed) | workHistory: ConverseHistory, version (exposed); tasks: TodoTaskArray (deferred — not yet exposed) |

### Symbol count breakdown

- `LoreBook`: 2 + 6 × 2 = 14
- `ConverseData`: 2 + 2 × 2 = 6 (uuid internal, deferred)
- `MemoryErrorResponse`: 2 + 2 × 2 = 6
- `TodoList`: 2 + 1 × 2 (workHistory) + 1 × 2 (version) = 6 (tasks: TodoTaskArray deferred)
- `LoreBookQueryResult.entry`: 2 (nested handle pair, retro from cycle 142)
- **Total: 14 + 6 + 6 + 6 + 2 = 34** ✓

### LoreBookQueryResult.entry retro

The cycle 142 hand-build for `LoreBookQueryResult` in the List branch emitted `"entry":null`. With `LoreBook` now a HandleKind (cycle 143), the hand-build was updated to emit a tagged handle reference:
```kotlin
val h = HandleRegistry.findOrAllocate(HandleKind.LORE_BOOK, q.entry)
"{\"entry\":{\"h\":\"LORE_BOOK\",\"v\":$h}, ..."
```

The 2 retro exports (get/setEntryHandle) close the cycle 142 deferred gap.

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 4 new enum entries
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 34 new bridge functions + updated LoreBookQueryResult hand-build to emit tagged handle reference for `entry`
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 34 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle143.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 4 new reflection entries
- `test/native/c/graalvm_abi.h` — 34 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_context_var_subset_cycle143_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 2m 37s` (after one rebuild to fix the `LoreBook` field name typo: `secondaryKeys` → `linkedKeys`/`aliasKeys`/`requiredKeys`)
- C tests: cycle 143 ran 77 PASS / 0 FAIL
- Cumulative: 5406 PASS / 0 FAIL (was 5329 at cycle 142; +77 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 143

- All 6 fields of `LoreBook` (defaults + round-trips for all)
- 2 exposed fields of `ConverseData` (defaults + role round-trip + invalid enum rejection + content handle pair)
- Both fields of `MemoryErrorResponse` (defaults + round-trips + invalid enum rejection)
- 2 exposed fields of `TodoList` (defaults + version round-trip + workHistory handle pair)
- LoreBookQueryResult.entry pair (default non-zero, set+get+identity)
- Error paths: 4 null-handle release cases

## Remaining Context types (4 of 14 audit gaps still pending)

| Type | Fields | Notes |
|------|--------|-------|
| `KeyBundle` | 7 (6 var) | Largest var-only remaining |
| `StorageMetadata` | 13 (1 var) | Largest overall |
| `TodoListTask` | 8 var | Includes nested TodoList + TodoTaskArray |
| `TodoTaskArray` | 4 var | Includes nested List<TodoListTask> |

## Cumulative

- Symbols exported: 2262 + 34 = **2296**
- Tests: **5406 PASS / 0 FAIL**
- HandleKinds: 77 (was 73)
- LoreBookQueryResult.entry gap: **CLOSED**
