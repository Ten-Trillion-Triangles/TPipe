# Cycle 38 — ContextLock per-bundle state

## Goal

Ship the per-bundle state surface of `com.TTT.Context.ContextLock`
that the C side needs to inspect and mutate individual locked-key
bundles. Cycle 20 (ContextLock) shipped the bulk CRUD (add/remove
locks, count keys, list by index, clear all, enable/disable remote).
Cycle 38 ships the per-bundle layer on top.

## New symbols (4)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_ContextLock_getKeyBundleJson` | `contextLockGetKeyBundleJson` | `ContextLock.getKeyBundle(key)` (returns JSON of `KeyBundle`) |
| `TPipe_ContextLock_lockKeyBundle` | `contextLockLockKeyBundle` | `ContextLock.lockKeyBundle(key, skipRemote=true)` |
| `TPipe_ContextLock_unlockKeyBundle` | `contextLockUnlockKeyBundle` | `ContextLock.unlockKeyBundle(key, skipRemote=true)` |
| `TPipe_ContextLock_getLockKeysJson` | `contextLockGetLockKeysJson` | `ContextLock.getLockKeys()` (returns JSON array) |

## Source mods

None. All access is via existing public methods on
`com.TTT.Context.ContextLock`. `KeyBundle` is a public data class
in the same package.

## Findings during implementation

1. **Bootstrap helper pattern bug.** First attempt at the bootstrap
   used `new byte[bufferSize.read()]` to pre-allocate and
   `new byte[sizeHolder[0]]` to copy back — but those are two
   different arrays; the bridge writes to the first and the second
   is empty. The fix was to use the existing `readOutBuf` /
   `writeOutResult` helpers (already used by every other read-buffer
   cycle) which pass the same `outBuf` reference into both the
   bridge and the write-back step. Manifest as every read returning
   an empty `""` while `rc = 0`. Caught at first run, fixed before
   the second build.

2. **`KeyBundle.passthroughFunction` is a Kotlin lambda.** It's
   `(()->Boolean)?` and can't be JSON-serialized. The bridge
   substitutes a `hasPassthrough` boolean that reports whether the
   lambda is set. Same convention used for any TPipe data class
   with a function field on the public surface — the function
   itself is opaque to C, the boolean state is the wire contract.

3. **`getKeyBundle` returns null for unknown keys.** The bridge
   treats null as "no bundle" and returns the JSON literal string
   `"null"` to the C side. This is the same convention used by
   `TPipe_Pipe_getPageWeightsJson` (cycle 36) and
   `TPipe_ContextBank_getContextJson` (cycle 34): the C side gets
   the string `"null"` and can detect it with `strcmp(buf, "null")`
   instead of having to special-case a return code.

4. **`lockKeyBundle` / `unlockKeyBundle` are not symmetric with
   `addLock` / `removeLock`.** `addLock` creates a new `KeyBundle`
   in the lock map; `lockKeyBundle` flips an existing bundle's
   `isLocked` flag. The C side creates the bundle with `addLock`
   first, then uses `lockKeyBundle` / `unlockKeyBundle` to toggle
   state. Calling `lockKeyBundle` on an unknown key is a silent
   no-op (the C side gets `rc = 0` but nothing changes); the test
   documents this by always calling `addLock` before toggling.

5. **`getLockKeysJson` supersedes `getLockKeyAt` for most uses.**
   The existing cycle 20 `getLockKeyAt(index, ...)` still works for
   C code that wants to walk the list one at a time. The new
   `getLockKeysJson` returns the whole list as a JSON array in one
   call — cheaper for small key counts and easier to inspect in
   tests / logs.

## Test results

```
[context lock extras cycle 38]
  PASS  TPipe_init(g_thread, NULL)                         rc=0
  PASS  TPipe_ContextLock_clearAllLocks(g_thread)          rc=0
  PASS  TPipe_ContextLock_getLockKeysJson                  = '[]' (initial)
  PASS  TPipe_ContextLock_getKeyBundleJson                 = 'null' (unknown key)
  PASS  TPipe_ContextLock_getKeyBundleJson (alpha-key)     round-trip
  PASS  TPipe_ContextLock_getKeyBundleJson isLocked        after unlock
  PASS  TPipe_ContextLock_isKeyLocked                      = 0 (after unlock)
  PASS  TPipe_ContextLock_isKeyLocked                      = 1 (after re-lock)
  PASS  TPipe_ContextLock_getLockKeysJson                  contains both keys
  PASS  TPipe_ContextLock_clearAllLocks                    clean teardown
  PASS  TPipe_shutdown                                     clean shutdown
```

**Full suite:** 1004 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 38 result; the test process logs
1004 PASS / 0 FAIL before the crash truncates the summary line.

## ABI symbol count

Before cycle 38: 510 TPipe_* exports.
After cycle 38:  514 TPipe_* exports (510 + 4 new).
