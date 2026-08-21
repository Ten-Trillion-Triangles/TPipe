# Cycle 142 — Context val-only subset (audit follow-up)

## Scope

6 new HandleKinds from the Context audit, exposed via 28 new TPipe_* exports. All val-only (get only).

| Type | Fields | Breakdown |
|------|--------|-----------|
| `CacheConfig` | 3 | maxMemoryBytes (Long), maxEntries (Int), evictionPolicy (EvictionPolicy enum) |
| `CacheStatistics` | 4 | memoryEntries, diskOnlyEntries, totalMemoryBytes, cacheHitRate |
| `ContextElementSearchResult` | 2 | element, extraction |
| `LockRequest` | 4 | key, pageKeys, isPageKey, lockState |
| `LoreBookQueryResult` | 2 (1 exposed) | extraction (exposed); entry: LoreBook (deferred) |
| `MemorySearchResult` | 2 Lists | lorebookMatches, elementMatches (both AOT-stripped serializer hand-built) |

### Symbol count breakdown

- `CacheConfig`: 2 lifecycle + 3 gets = 5
- `CacheStatistics`: 2 + 4 = 6
- `ContextElementSearchResult`: 2 + 2 = 4
- `LockRequest`: 2 + 4 = 6
- `LoreBookQueryResult`: 2 + 1 (extraction only) = 3 (entry: LoreBook deferred)
- `MemorySearchResult`: 2 + 2 = 4
- **Total: 5 + 6 + 4 + 6 + 3 + 4 = 28** ✓

### List<HandleKind> AOT extension (cycle 142)

Following the cycle 122/123/124/125/127/129/133/137/138 pattern, two new hand-builds in the `optionFieldGetJson` List branch:
- `LoreBookQueryResult`: 1 nested LoreBook (emitted as null since LoreBook is not a HandleKind yet) + 1 simple string
- `ContextElementSearchResult`: 2 simple strings

And two new set cases in `optionFieldSetJsonList` for `MemorySearchResult`:
- `lorebookMatches` (List<LoreBookQueryResult>) — uses inline static call site to keep the serializer reachable
- `elementMatches` (List<ContextElementSearchResult>) — same

### LoreBook deferral

`LoreBookQueryResult.entry: LoreBook` is deferred because `LoreBook` itself is not yet a HandleKind. `LoreBook` is in the remaining 8 Context types pending audit follow-up (ConverseData, KeyBundle, LoreBook, MemoryErrorResponse, StorageMetadata, TodoList, TodoListTask, TodoTaskArray — all with var fields, planned for cycle 143 or later). Once LoreBook is exposed as a HandleKind, the nested handle pair can be added to LoreBookQueryResult in a follow-up cycle.

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 6 new enum entries
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 28 new bridge functions + 2 hand-builds in `optionFieldGetJson` List branch + 2 set cases in `optionFieldSetJsonList`
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 28 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle142.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 6 new reflection entries
- `test/native/c/graalvm_abi.h` — 28 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_context_val_only_subset_cycle142_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 3m 7s` (one-shot, no earlyoom kill)
- C tests: cycle 142 ran 52 PASS / 0 FAIL
- Cumulative: 5329 PASS / 0 FAIL (was 5277 at cycle 141; +52 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 142

- All 3 fields of `CacheConfig` (defaults: 100MB, 1000 entries, LRU)
- All 4 fields of `CacheStatistics` (defaults: 0/0/0/0.0)
- All 2 fields of `ContextElementSearchResult` (defaults: "")
- All 4 fields of `LockRequest` (defaults: "", "", false, true)
- 1 exposed field of `LoreBookQueryResult` (default: "")
- Both List defaults of `MemorySearchResult` (defaults: [])
- Error paths: 6 null-handle release cases

## Remaining Context types (8 of 14 audit gaps still pending)

| Type | Fields | Notes |
|------|--------|-------|
| `LoreBook` | 4 var | Needs HandleKind so LoreBookQueryResult can expose its `entry` field |
| `ConverseData` | 4 (2 var) |  |
| `KeyBundle` | 7 (6 var) |  |
| `MemoryErrorResponse` | 5 (2 var) |  |
| `StorageMetadata` | 13 (1 var) | Largest |
| `TodoList` | 3 var |  |
| `TodoListTask` | 8 var |  |
| `TodoTaskArray` | 4 var |  |

## Cumulative

- Symbols exported: 2234 + 28 = **2262**
- Tests: **5329 PASS / 0 FAIL**
- HandleKinds: 73 (was 67)
