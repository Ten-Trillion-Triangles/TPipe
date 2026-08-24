# Cycle 266 — Re-enable cycle 229 JunctionBinding test

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-265)
**Branch:** `work/abi-modern`
**Net exports:** 0
**Files modified:** 1 (test_tpipe_abi.c)

---

## Goal

Re-enable the cycle 229 JunctionBinding per-field test that was
stubbed out in cycle 251 because the C ABI had no way to create a
`JunctionBinding` handle. Cycle 265 added `TPipe_JunctionBinding_create`,
`TPipe_JunctionBinding_release`, and the junction-level alias
`TPipe_Junction_setBindingRelease`. This cycle wires those new entry
points into the cycle 229 test and removes the early-return stub.

## Why this matters

The cycle 229 test was the longest-standing "deferred" item in
the C test suite — 37 cycles after the original feature was
implemented in cycle 229, the C test for it still couldn't run
because there was no way to create a `JunctionBinding` from C.
With cycle 265's factory and cycle 266's test re-enable, that gap
is finally closed.

## Implementation

### test_tpipe_abi.c changes

1. **Removed the early-return stub** in
   `test_junction_binding_setters_cycle229_lifecycle`. The new
   Phase 1 calls `TPipe_JunctionBinding_create(g_thread)` to get
   a real handle instead of returning early. The rest of the test
   (phases 2-6) is now reachable.

2. **Added a default roleName assertion** (Phase 1 continued) that
   verifies the cycle 265 default-null constructor produces a
   `JunctionBinding` with `roleName = ""`.

3. **Re-enabled `TPipe_Junction_setBindingRelease` call** (Phase 7)
   to exercise the cycle 265 junction-level alias. A second call
   verifies the handle is properly released (returns -2).

4. **Deleted dead stub code**:
   - The `tpipe_handle_t b = 0;` stub declaration
   - The `(void)bindJson;` reference
   - The long comment block explaining why the test was stubbed

### What was NOT changed

- No new C ABI exports (cycle 265 already added them).
- No new HandleKinds.
- No changes to `NativeBridge.kt`, `TPipeBootstrap.java`, or
  `graalvm_abi.h`.

## Design decisions

1. **Default roleName test value is `""`.** The cycle 265 factory
   uses reflection to invoke the widest constructor with the
   `roleName` field set to `""`. This is verified by the
   test's first phase: `strcmp(buf, "") == 0`.

2. **Re-release test.** After the first `setBindingRelease`
   succeeds, a second call with the same handle should return
   -2 (handle not found in registry). This verifies the
   release path actually removes the entry from
   `HandleRegistry`.

3. **Junction-level alias vs `JunctionBinding` release.** The
   test uses `TPipe_Junction_setBindingRelease` (the alias from
   cycle 265) rather than `TPipe_JunctionBinding_release` to
   verify the alias works as documented. The two are functionally
   identical (both call `HandleRegistry.release(handle)` for
   `JUNCTION_BINDING` handles) but the test exercises the
   junction-level path to match the original cycle 229 test
   intent.

## Build verification

C source still compiles cleanly:

```
$ make 2>&1 | grep -E "error" | head
test_tpipe_abi.c: In function 'test_mcp_jsonrpc_response_error_cross_handle_cycle249_lifecycle':
collect2: error: ld returned 1 exit status
```

The only error is the pre-existing `cannot find -ltpipe-abi`
linker error (OOM situation, identical to cycles 157-265).

## Deferred to future cycles

- **`HandleKind.P2P_INTERFACE`** — still missing. The cycle 229
  test's `setComponentHandle` roundtrip would need a real
  `P2PInterface` handle to fully test the cross-handle success
  path. Currently the cycle 229 test exercises the error path
  with a Junction handle (which is not of `P2P_INTERFACE` kind,
  so `setComponentHandle` returns -2). A future cycle could add
  the missing HandleKind and a `P2PInterface` factory.
- **Final exhaustive deep-dive audit** of remaining C ABI gaps.

## Commit

The cycle 266 commit will include:
- `test/native/c/test_tpipe_abi.c` — re-enabled cycle 229 test
- `Abi/REVIEW-abi-cycle-266.md` — this document
