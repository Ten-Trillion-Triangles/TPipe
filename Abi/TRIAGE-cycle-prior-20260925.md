# Pre-verified triage — 2026-09-25 cycle

**Status: ALREADY TRACED.** Every item below was traced to a source file, symbol,
and throwing statement. Do not re-investigate; the refutations are final unless
contrary source is read and quoted explicitly.

Scope: the C fixture suite run against a full-feature `libtpipe-abi.so`.

Totals: **0** genuine standalone ABI defects, **0** stale fixtures,
**4** harness artifacts (C-class), **98** D-class (downstream/noise) failures,
**14** E-class (environment) failures.

## REFUTED — do not re-open

- **"`0x2207000000002c` is a handle-lifetime bug."  FALSE.**
  All six failing calls carry **no handle argument at all**, e.g.
  `int TPipe_ContextBank_deleteKey(thread, const char* key, int skip_remote)`
  (`test/native/c/graalvm_abi.h:3762`). The value is a **stale thread-local
  `lastError`** re-reported verbatim, because
  `contextBankAccessFailure(t, recordGenericError = false)`
  (`src/main/kotlin/com/TTT/Native/NativeBridge.kt:26606-26616`, reached from
  `contextBankDeleteKey` at `:25849-25859`) returns -1 **without refreshing
  `lastError`**. Decoded value: generation 4355, kind ordinal 7 =
  `HandleKind.MANIFOLD`, index 44.

## Real defects, ranked by leverage

### [A] Masked `lastError` — HIGHEST LEVERAGE

Same route as the refutation above. This is why 11 `test_tpipe_abi` failures are
undiagnosable from C. Minimal fix: always refresh `lastError` (call
`setLastError(t)` before returning -1) while keeping the more specific
`AccessDeniedException` → `-105` assignment **ahead** of it.

### [B] `deleteContextWindowSuspend` / `deleteTodoListSuspend` touch disk unconditionally

`deleteContextWindowSuspend` (`src/main/kotlin/Context/ContextBank.kt:1485-1528`)
and `deleteTodoListSuspend` (`:1531-1560`) touch local disk and `.lck` files
**unconditionally**, even for MEMORY_ONLY / REMOTE backends.
`deletePersistingBankKeySuspend` (`:1381-1400`) correctly returns the remote
result **early**, so the divergence is in the implementation, not the fixture.
Path: `MemoryPersistence.deleteMemoryFile` (`Context/MemoryPersistence.kt:90-155`)
→ `withFileLock` → `FileChannel.open(lockPath, CREATE, READ, WRITE, NOFOLLOW_LINKS)`
with no `IOException` catch.

### [C] `fetchMergeSaveRemoteContextJson` conflates "not saved" with `TPIPE_OK`

`NativeBridge.kt:54187-54193` does `if(saved) copyStringOut(...) else 0`. Both
branches are 0, so a not-saved result leaves the out-buffer as the caller's
zeroes and `strstr` fails. Fixture: `test/native/c/test_context_remote_routes.c:49-61`.

### [D] `TraceServerRegistry` static-init I/O

Corroborated independently, not re-diagnosed here.
`TraceServerRegistry.kt:231-233` initializes a `FileBackedTraceStore` in a
property initializer (i.e. inside `<clinit>`); `FileBackedTraceStore.kt:77-80`
`init` block does `createDirectories` then `loadFromDisk` → `replayEvents` →
**`Files.list(eventsDir)` at `:400`**. Any throw marks the class erroneous, and
every later trace entrypoint throws an opaque `NoClassDefFoundError` naming no
cause. Hardening: lazy/deferred store init, degrade to `InMemoryTraceStore`,
route a real error through `setLastError`. This is availability + diagnosability,
**not** a feature change.

## Open questions

- **[Q1]** If `TraceServerRegistry.store` were lazily initialized, would the 98
  D-class failures vanish or convert to genuine errors? Test this **before**
  treating any D-class failure as a defect.
- **[Q2]** Confirm `deletePersistingBankKeySuspend`'s early-return pattern is the
  intended contract — that makes [B] a divergence rather than a design choice.

## NOT defects — never turn these into implementation items

- **E-class (environment confinement):** anything caused by an unwritable
  `~/.tpipe` or `~/.TPipe-Debug` **in this session** (snap/AppArmor). Fold in
  **only** as "harden against an unwritable home", never as "make the failing
  assertion pass".
- **C-class (4 harness artifacts):** assertion-only translation units, opt-in
  probe symbols, missing env var.

## Corrected counts

`test_tpipe_abi` has **6** `0x2207...` failures (not 8) and **5**
`AccessDeniedException` failures (not 3). The earlier `compiled=72
compile_fail=2` summary was an artifact of the pre-20:56 harness revision; the
current `run-harness.sh` (mtime 20:56) reports fixtures #1 and #2 as skips,
leaving `compile_fail=0`.
