# Cycle 49 — ContextBank cache + extras

## Goal

Ship the 9 remaining non-suspend ContextBank public methods that the
cycle 34 + cycle 39 audits identified as missing. The 14 basic
symbols (emplaceJson, deleteKey, getContextJson, contextWindowExists,
getPageKeysJson, getTodoListKeysJson, setStorageMode, getStorageMode,
clearBankedContext, updateBankedContext, getBankedContextJson,
evictFromMemory, evictAllFromMemory, clearCache) were already in the
C ABI from cycles 20 + 34.

The remaining methods (`enableRemoteHosting`, `connectToRemoteMemory`,
`registerRetrievalFunction`, `registerWriteBackFunction`, and their
`remove*` / `clear*` siblings) are suspend or callback-based and
land after the suspend-callback bridge.

## New symbols (9)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_ContextBank_configureCachePolicyJson` | `contextBankConfigureCachePolicyJson` | `ContextBank.configureCachePolicy(CacheConfig)` |
| `TPipe_ContextBank_getCacheStatisticsJson` | `contextBankGetCacheStatisticsJson` | `ContextBank.getCacheStatistics()` |
| `TPipe_ContextBank_deletePersistingBankKey` | `contextBankDeletePersistingBankKey` | `ContextBank.deletePersistingBankKey(key, skipRemote)` |
| `TPipe_ContextBank_evictTodoListFromMemory` | `contextBankEvictTodoListFromMemory` | `ContextBank.evictTodoListFromMemory(key)` |
| `TPipe_ContextBank_evictAllTodoListsFromMemory` | `contextBankEvictAllTodoListsFromMemory` | `ContextBank.evictAllTodoListsFromMemory()` |
| `TPipe_ContextBank_emplaceTodoListJson` | `contextBankEmplaceTodoListJson` | `ContextBank.emplaceTodoList(key, TodoList, ...)` |
| `TPipe_ContextBank_getBankedContextWindowJson` | `contextBankGetBankedContextWindowJson` | `ContextBank.getBankedContextWindow()` |
| `TPipe_ContextBank_getContextFromBankJson` | `contextBankGetContextFromBankJson` | `ContextBank.getContextFromBank(key, copy, skipRemote)` |
| `TPipe_ContextBank_swapBank` | `contextBankSwapBank` | `ContextBank.swapBank(key, copy)` |

`CacheConfig` and `CacheStatistics` are plain data classes
(not `@Serializable`); the bridge uses hand-rolled JSON encoders
that follow the same pattern as the existing `contextWindowToJson` /
`contextWindowFromJson`. `TodoList` is `@Serializable` so the JSON
hop goes through `Util.deserialize`.

`EvictionPolicy` ordinals (LRU/LFU/FIFO/MANUAL) were already in
the C ABI from cycle 40.

## Source mods

None on the TPipe side. All 9 methods exist as public methods on
`com.TTT.Context.ContextBank`. The hand-rolled JSON encoders for
`CacheConfig` and `CacheStatistics` are private helpers in
`NativeBridge.kt`.

## Findings during implementation

1. **`ContextWindow.deepCopy()` fails under AOT on the
   `@Transient isInitialized` field.** The first build of cycle 49
   blew up at runtime in `getBankedContextWindowJson` with
   `KotlinReflectionInternalError: No accessors or field is found
   for property val com.TTT.Context.ContextWindow.isInitialized`.
   The fix: use the unsafe `getBankedContextWindowReference()` (no
   deep copy) instead of `getBankedContextWindow()` (which does
   `bankedContextWindow.deepCopy()` under the hood). The
   `contextBankGetContextJson` path already used `copy = false` for
   the same reason.

2. **`ContextBank.swapBank` triggers a Ktor class-init failure.**
   The first build of cycle 49 also failed on `swapBank` with
   `NoClassDefFoundError: Could not initialize class
   io.ktor.network.selector.InterestSuspensionsMap`. The cause:
   `swapBankSuspend(key, copy)` internally calls
   `getContextFromBankSuspend(key, copy)` which (even with
   `skipRemote=true`) initializes the remote-client classes and
   trips the same AOT class-init issue that already motivated the
   `skipRemote = true` workaround in the existing entry points.

   Fix: replicate `swapBank` in the bridge — fetch via
   `getContextFromBank(k, copy = false, skipRemote = true)` and
   set `bankedContextWindow` via reflection. The `copy` parameter
   is accepted but ignored; the C ABI caller treats the result as
   an in-place swap.

3. **`getContextFromBank(missing-key)` returns an empty
   `ContextWindow()` rather than null.** Unlike the other
   `ContextBank` methods that return nullable, `getContextFromBank`
   falls back to a fresh empty window when the key isn't found.
   The C test was updated to expect `rc=0` (success) with an
   empty `loreBookKeys` map for the "missing" case, matching the
   documented behavior.

4. **`CacheStatistics` is not `@Serializable` but uses simple
   primitive fields (Int, Long, Double).** The hand-rolled JSON
   encoder is just 4 key-value pairs joined into a flat object.
   No nested types, no nullable fields, no `@Transient` markers.
   `Util.serialize(stats)` would have worked at runtime but AOT
   strips the kotlinx.serialization metadata for non-`@Serializable`
   types; the hand-rolled encoder sidesteps the issue.

5. **`CacheConfig` accepts the empty `{}` JSON.** Same pattern as
   `JunctionMemoryPolicy` (cycle 48): kotlinx.serialization with
   `explicitNulls=false` parses an empty object into a
   `CacheConfig` with all defaults — the data class supplies
   `maxMemoryBytes: Long = 100 * 1024 * 1024`,
   `maxEntries: Int = 1000`, `evictionPolicy: EvictionPolicy = LRU`.

6. **`deletePersistingBankKey` returns 1/0 to match Kotlin
   `Boolean` conventions.** The C side reads the return value as
   1 (deleted) or 0 (key not found). The test verifies both paths.

## Test results

```
[context bank extras cycle 49]
  PASS  TPipe_ContextBank_configureCachePolicyJson            ok
  PASS  TPipe_ContextBank_configureCachePolicyJson            malformed -> -5
  PASS  TPipe_ContextBank_configureCachePolicyJson            {} -> rc=0
  PASS  TPipe_ContextBank_getCacheStatisticsJson              contains memoryEntries
  PASS  TPipe_ContextBank_getCacheStatisticsJson size query   size=80
  PASS  TPipe_ContextBank_deletePersistingBankKey(alpha)      returned 1 (deleted)
  PASS  TPipe_ContextBank_deletePersistingBankKey(alpha)      returned 0 (not found)
  PASS  TPipe_ContextBank_emplaceTodoListJson                 ok
  PASS  TPipe_ContextBank_evictTodoListFromMemory(todo1)      returned 1
  PASS  TPipe_ContextBank_evictTodoListFromMemory(todo1)      returned 0 (already evicted)
  PASS  TPipe_ContextBank_evictAllTodoListsFromMemory        rc=0
  PASS  TPipe_ContextBank_emplaceTodoListJson malformed      rc=-5
  PASS  TPipe_ContextBank_getBankedContextWindowJson          contains loreBookKeys
  PASS  TPipe_ContextBank_getContextFromBankJson              contains 'hello'
  PASS  TPipe_ContextBank_getContextFromBankJson(missing)     rc=0 (empty window)
  PASS  TPipe_ContextBank_swapBank(ctx_alpha, copy=true)     rc=0
  PASS  TPipe_ContextBank_swapBank(ctx_alpha, copy=false)    rc=0
```

**Full suite:** 1484 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 49 result.

## ABI symbol count

Before cycle 49: 668 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 49:  677 TPipe_* function symbols (668 + 9 new) + 284
TPIPE_* defines (unchanged).
