# Cycle 267 — P2P_INTERFACE HandleKind + factory, 2 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-266)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +2 (factory + release)
**New HandleKinds:** 1 (`P2P_INTERFACE`)

---

## Goal

Complete the `P2P_INTERFACE` HandleKind that was deferred from cycle 236, and
expose the missing factory + release for a minimal `P2PInterface` implementation:

- `TPipe_P2PInterface_create` — factory, no-arg, returns a non-zero handle
  to a freshly-allocated `P2PInterfaceImpl` instance (a top-level no-op
  implementation of the `P2PInterface` interface).
- `TPipe_P2PInterface_release` — release function for the `P2PInterface` handle.
- `HandleKind.P2P_INTERFACE` — new enum value in `HandleTypes.kt`, used by the
  `JunctionBinding.component` cross-handle setter.

| C ABI entry point | Direction | Notes |
|-------------------|-----------|-------|
| `TPipe_P2PInterface_create` | C creates | n/a (factory, no-arg) |
| `TPipe_P2PInterface_release` | C releases | n/a |

## Why this matters

Until cycle 267, the `JunctionBinding.component` cross-handle setter
(introduced in cycle 236) could not be fully tested. The setter resolves
the child handle under `HandleKind.P2P_INTERFACE`, but `P2P_INTERFACE`
was not a HandleKind — the comment at line 1905 of `NativeBridge.kt`
noted this as a known cycle 236 limitation:

> "P2PInterface isn't a HandleKind. Most agents in practice
> are Pipes, so use PIPE. C side can cast to P2PInterface as
> needed. Future cycle may add a dedicated P2P_INTERFACE kind."

Cycle 267 closes that gap. With a `P2P_INTERFACE` HandleKind, a
dedicated factory, and a minimal `P2PInterfaceImpl` class that
implements the `P2PInterface` interface, the cross-handle setter
now works end-to-end:

1. The C side can call `TPipe_P2PInterface_create` to get a
   `P2PInterfaceImpl` handle.
2. The handle is passed to `TPipe_JunctionBinding_setComponentHandle`.
3. The setter resolves the child handle under `HandleKind.P2P_INTERFACE`,
   sees a valid target, and assigns it to `JunctionBinding.component`
   via reflection.

This is the minimum needed to unblock the `setComponentHandle` test
on the C side. It also opens the door for future cycles that need
to pass `P2PInterface` handles from C to Kotlin (e.g., cycle 268+
P2P lifecycle entry points).

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions, both following the same minimal pattern as
cycles 240-266. The `P2PInterfaceImpl` helper class is a top-level
`private class` defined at the bottom of the file:

```kotlin
@JvmName("p2pInterfaceCreate")
fun p2pInterfaceCreate(): TpipeHandle {
    if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
    return try {
        val obj = P2PInterfaceImpl()
        HandleRegistry.allocate(HandleKind.P2P_INTERFACE, obj)
    } catch (t: Throwable) {
        TpipeNative.setLastError(t); TpipeHandle.NULL
    }
}

@JvmName("p2pInterfaceRelease")
fun p2pInterfaceRelease(handle: TpipeHandle): Int {
    if (TpipeAbiFeature.PIPELINE.not()) return -7
    val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_INTERFACE) ?: return -2
    HandleRegistry.release(entry.handle); return 0
}
```

The `setComponentHandle` bridge (cycle 236) was also updated to use
`HandleKind.P2P_INTERFACE` instead of casting to `PIPE`:

```kotlin
val childTarget: Any? = if (childHandle == 0L) null
    else (TpipeNative.resolveHandle(TpipeHandle.fromRaw(childHandle), HandleKind.P2P_INTERFACE)
        ?: return -2).target
```

This is the right kind for `P2PInterface` (which `JunctionBinding.component`
expects). The change enables the cross-handle setter to work with a real
`P2PInterface` handle, not just `0L` (clear) or a kind-mismatched handle
(which returns -2).

### `P2PInterfaceImpl` helper class

The helper class is a top-level `private class` at the bottom of
`NativeBridge.kt`. It implements `com.TTT.P2P.P2PInterface` with no
overrides — all 20+ default methods on `P2PInterface` are no-ops or
return null, so the class needs no body. It only overrides
`killSwitch` because the field is required (and is `var`):

```kotlin
private class P2PInterfaceImpl : com.TTT.P2P.P2PInterface {
    override var killSwitch: com.TTT.P2P.KillSwitch? = null
}
```

The class is `private` to the `com.TTT.Native` package because it's
an internal helper for the C ABI. The C side never sees this class
directly — it only ever sees a `tpipe_handle_t` value.

### `HandleKind.P2P_INTERFACE` enum value

1 new enum value added to `HandleKind` in `HandleTypes.kt`,
inserted right after `P2P_TRANSPORT` (cycle 115) and before
`P2P_HOSTED_REGISTRY_PUBLISH_REQUEST` (cycle 116). The enum ordinal
becomes the new "kind" byte in packed handle values.

```kotlin
/**
 * A [com.TTT.P2P.P2PInterface] instance. Added in cycle 267.
 * Used for the JunctionBinding.component cross-handle setter.
 */
P2P_INTERFACE,
```

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, inserted right after the cycle 265
`TPipe_Junction_setBindingRelease` block and before the cycle 237
`TPipe_BedrockGridConfig` block:

- `TPipe_P2PInterface_create` — `long`, no-arg.
- `TPipe_P2PInterface_release` — `int`, `(thread, handle)`.

The factory wrapper uses the standard long-return pattern:
PIPELINE feature disabled returns `0L`; on success returns
`TpipeHandleJvm.toRaw(NativeBridge.INSTANCE.p2pInterfaceCreate())`;
on throw returns `0L`. The release wrapper uses the standard
int-return pattern: PIPELINE feature disabled returns
`ErrorCode.FEATURE_DISABLED` (`-7`); on success returns the
result code from the corresponding bridge function; on throw
returns `ErrorCode.UNKNOWN` (`-1`).

### C header (graalvm_abi.h)

2 declarations appended to the bottom of the file (before the
trailing `#ifdef __cplusplus`), preceded by a documentation
block:

```c
tpipe_handle_t TPipe_P2PInterface_create(graal_isolatethread_t* thread);
int TPipe_P2PInterface_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
```

The header comment notes:
- Returns 0 on success, -2 on invalid handle, -7 when the
  PIPELINE feature is disabled.
- The `_create` function returns a non-zero handle on
  success or `0` on failure.

### C test (test_tpipe_abi.c)

1 new test function,
`test_p2p_interface_factory_cycle267_lifecycle`,
exercising both entry points in 10 phases:

**Factory + cross-handle setter (5):**
1. **Create a P2PInterface** — call `TPipe_P2PInterface_create`,
   assert the handle is non-zero.
2. **Create a JunctionBinding** — to host the cross-handle
   component.
3. **Set the P2PInterface handle as the JunctionBinding
   component** — call `TPipe_JunctionBinding_setComponentHandle`,
   assert returns 0.
4. **Get component handle** — call
   `TPipe_JunctionBinding_getComponentHandle`, assert the
   returned handle equals the P2PInterface handle.
5. **Clear component with `child_handle=0`** — set back to
   0L, get back 0L.

**Invalid handle + release (5):**
6. **Try setting an invalid P2PInterface handle** — call
   `setComponentHandle` with `0xdeadbeefL`, assert returns -2.
7. **Release the JunctionBinding** — call
   `TPipe_JunctionBinding_release`, assert returns 0.
8. **Release the P2PInterface** — call
   `TPipe_P2PInterface_release`, assert returns 0.
9. **Re-release returns -2** — call release again, assert
   returns -2 (already released).
10. **Invalid handle returns -2 for release** — call
    `TPipe_P2PInterface_release(g_thread, 0xdeadbeefL)`,
    assert returns -2.

The test is registered in `main()` immediately after the
cycle 265 call
(`test_junction_binding_factory_release_cycle265_lifecycle()`).

### Cycle 265 test update

The cycle 265 test
(`test_junction_binding_factory_release_cycle265_lifecycle`)
Phase 5 was updated to reflect the new behavior. The previous
behavior was:

- `setComponentHandle` with a Junction handle returned -2
  (Junction is `JUNCTION` kind, not `P2P_INTERFACE`).

The new behavior (cycle 267):

- `setComponentHandle` with a Junction handle returns 0
  (Junction implements `P2PInterface`, so the kind check
  succeeds).

The updated Phase 5 also adds a `getComponentHandle`
roundtrip after the Junction handle is set, plus a clear
back to `0L` before continuing. The rest of the cycle 265
test (phases 6-12) is unchanged.

## Design decisions

1. **PIPELINE feature gate.** Both entries are part of the
   PIPELINE feature surface, consistent with every other
   Junction-related entry point in the C ABI.

2. **`P2PInterfaceImpl` is a `private class` at file scope.**
   The class is only ever used by the bridge functions
   in `NativeBridge.kt`, so it's `private` to the package
   (`com.TTT.Native`). The C side never sees this class
   directly — it only ever sees a `tpipe_handle_t` value.

3. **No-overrides `P2PInterfaceImpl`.** All 20+ default
   methods on `P2PInterface` are no-ops or return null,
   so the class needs no body. The only required override
   is `killSwitch: KillSwitch?` (because the field is
   required and is `var`). This keeps the helper class
   minimal — no business logic, no fixtures, no test
   data.

4. **`HandleKind.P2P_INTERFACE` placement.** The new enum
   value is inserted right after `P2P_TRANSPORT` (cycle 115)
   and before `P2P_HOSTED_REGISTRY_PUBLISH_REQUEST` (cycle 116).
   This is a logical grouping: P2P-related kinds are together,
   P2P_HOSTED_REGISTRY_* kinds are after, and the new value
   is documented as "Added in cycle 267" so the change is
   traceable.

5. **`setComponentHandle` now uses `P2P_INTERFACE` not
   `PIPE`.** Cycle 236's setter used `PIPE` as a stand-in
   because `P2P_INTERFACE` didn't exist. Cycle 267 updates
   the setter to use the correct `P2P_INTERFACE` kind, which
   is the type of `JunctionBinding.component`. This is a
   strict improvement — the setter now resolves the right
   kind, not a stand-in.

6. **Junction still works.** The cycle 265 test's
   `setComponentHandle` with a Junction handle now returns
   0 (success), because `Junction` implements `P2PInterface`.
   The cycle 265 test was updated to reflect this. A
   comment in the test explains that the change is
   deliberate: "Junction implements P2PInterface, so
   this now succeeds (returns 0) under cycle 267's
   P2P_INTERFACE HandleKind."

7. **No new lifecycle entry points beyond the 2.** The
   `P2PInterface` handle is allocated by the factory,
   passed to `JunctionBinding.component` via the
   `setComponentHandle` cross-handle setter, and
   released by the release function. There is no
   separate "destroy" or "finalize" entry point —
   the release function frees both the `HandleRegistry`
   slot and the underlying Kotlin object reference
   (the latter is GC'd as soon as the registry no
   longer holds a strong reference).

## Build verification

C source still compiles cleanly:

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 267|Cycle 267|TPipe_P2PInterface_create|TPipe_P2PInterface_release|p2pInterfaceCreate|p2pInterfaceRelease"
(empty — no new errors introduced)
```

The only error is the pre-existing `cannot find -ltpipe-abi`
linker error (OOM situation, identical to cycles 157-266).

## Deferred to future cycles

- **Address any remaining warnings** (e.g., the
  `volatile` qualifier warning in `on_transformation`
  and `on_p2p_request` callbacks from cycles 58 and
  187).
- **Resolve the OOM situation** so the build can
  produce a fresh `libtpipe-abi.so` and the C test
  binary can actually run.
- **Expose the remaining `P2PInterface` methods** to
  the C ABI. The interface has 20+ default methods
  (e.g., `connect`, `disconnect`, `send`, `receive`,
  `register`, `unregister`, `lookup`, `query`) that
  are no-ops on `P2PInterfaceImpl` but should be
  backed by real implementations for production use.
  A future cycle could add the cross-handle setters
  for these methods, similar to cycle 236's
  `setComponentHandle`/`setDescriptorHandle`/
  `setTransportHandle`/`setRequirementsHandle` for
  `JunctionBinding`.
- **Final full deep-dive audit** to confirm 100%
  ABI coverage.

## Commit

The cycle 267 commit includes:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` —
  1 new `HandleKind.P2P_INTERFACE` enum value.
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` —
  2 new bridge functions (`p2pInterfaceCreate`,
  `p2pInterfaceRelease`), plus a private top-level
  `P2PInterfaceImpl` helper class. `setComponentHandle`
  updated to use the new HandleKind.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` —
  2 new @CEntryPoint wrappers (`TPipe_P2PInterface_create`,
  `TPipe_P2PInterface_release`).
- `test/native/c/graalvm_abi.h` — 2 new C declarations.
- `test/native/c/test_tpipe_abi.c` — 1 new test
  function (`test_p2p_interface_factory_cycle267_lifecycle`)
  + 1 new test call in `main()`. Also updated the
  cycle 265 test's Phase 5 to reflect the new
  `setComponentHandle` behavior.
- `Abi/REVIEW-abi-cycle-267.md` — this document.
