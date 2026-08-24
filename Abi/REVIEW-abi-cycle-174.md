# Cycle 174 — P2PAgentListing factory Lambda FFI

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-173)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point

---

## Goal

Close the deferred `factory` field on `com.TTT.P2P.P2PAgentListing`.

`factory: (suspend () -> P2PInterface)?` — returns a P2PInterface
(concrete subtype could be Pipeline, Manifold, Junction, etc.).
This was the most complex of the deferred lambda fields because
the return type is not a primitive (int/bool) or a simple value
(Handle); it's a Kotlin object that needs to be reconstructed
on the Kotlin side from a C-returned handle.

The C side returns a handle via the existing
`HANDLE_NOARGS_CALLBACK` (kind 10). The bridge looks up the
handle in HandleRegistry to get the actual P2PInterface object.

## Implementation

### Kotlin bridge (NativeBridge.kt)

One new bridge function added in a new cycle-174 section:

- `p2pAgentListingSetFactoryCallback` — binds a token to the
  `factory` field on a P2PAgentListing.

The wrapper lambda:
- Receives no arguments (factory is `() -> P2PInterface`)
- Calls `fireHandleNoArgs(token)` which dispatches to the C
  function
- The C function returns a `tpipe_handle_t`
- The bridge looks up the handle in HandleRegistry by raw value
- If the handle is unknown, throws an IllegalStateException
- Otherwise, returns the underlying P2PInterface object

`token = 0` clears the field (sets to null).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

One new static method:

- `TPipe_P2PAgentListing_setFactoryCallback`

### C header (graalvm_abi.h)

One new declaration.

### AOT reflection

No new entries needed:
- `com.TTT.P2P.P2PAgentListing` is reachable through P2P's
  allDeclaredFields.

### C test (test_tpipe_abi.c)

`test_p2p_agent_listing_factory_lambda_cycle174_lifecycle`
exercises the new function in 3 phases:

1. **token = 0** — clears the field (idempotent on default).
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.
3. **Register + bind + release** — register a
   `HANDLE_NOARGS` callback (kind 10), bind via
   `setFactoryCallback`, then release.

The C callback is a static no-op function that returns 0
(indicating "no agent to create"). The test does not exercise
the actual Kotlin-to-C dispatch (which would require the
factory to actually create an agent), since the C ABI surface
test only needs to verify the binding mechanism works.

## Design decisions

1. **Reused existing `HANDLE_NOARGS_CALLBACK` (kind 10).** The
   C signature `tpipe_handle_t fn(uint64_t)` matches the Kotlin
   type `() -> P2PInterface` since P2PInterface is the parent
   interface of all P2P agent containers, and the HandleKind
   of the returned handle determines the concrete type.

2. **Handle lookup by raw value.** Since the C side returns a
   raw handle (not a typed one), the bridge iterates the
   HandleRegistry to find the matching entry. This is the same
   pattern used in cycle 163 for the principalResolver callback.

3. **The C side is responsible for handle registration.** The
   C function must register the P2PInterface handle (via any
   existing create or cross-handle getter) before invoking the
   callback. The callback is a pure dispatch; it doesn't manage
   handle lifecycle.

4. **Throw on missing handle.** If the C function returns 0 or
   an unknown handle, the wrapper lambda throws an
   `IllegalStateException`. This surfaces the error to the
   P2PRegistry caller (the agent that invoked the factory)
   rather than silently returning a null agent.

## Build verification

Same OOM situation as cycles 157-173. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **JunctionWorkflowState text fields** — planText, voteText,
  etc.
- **JunctionWorkflowState discussionDecision setter**
- **KillSwitch interface lambdas**
- **MCP + Debug package audit**

## Commit

The cycle 174 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new bridge
  function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_p2p_agent_listing_factory_lambda_cycle174_lifecycle`)
- `Abi/REVIEW-abi-cycle-174.md` — this document
