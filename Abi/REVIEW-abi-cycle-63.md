# Cycle 63 — Pipe P2P_REQUEST callback kind

## Goal

Add the P2P_REQUEST callback kind on Pipe. This is the
seventh of the 8 callback kinds defined in
[CallbackRegistry.CallbackKind].

The P2P_REQUEST callback fires when a P2P request is
dispatched through a pipe. The C side receives a request
handle and returns a response handle. Both are opaque
content handles — the bridge never touches
P2PRequest/P2PResponse types directly.

This is the callback kind that lets the C side implement a
full P2P transport: receive a request, process it, return
a response — without going through the JVM-side
P2PInterface.

## New symbols (2)

| set | dispatch |
|------|----------|
| `TPipe_Pipe_setP2PRequestCallbackToken` | `TPipe_Pipe_dispatchP2PRequestWithCallback` |

## Source mods

### Extended `PipeCallbackTokens`

Added a fifth slot `p2pRequestToken`. The C ABI now exposes
five independent callback slots on a single pipe:

1. `completionToken` — STREAMING_TEXT (cycle 55)
2. `pipeCompletionToken` — PIPE_COMPLETION (cycle 60)
3. `validationToken` — VALIDATION (cycle 61)
4. `transformationToken` — TRANSFORMATION (cycle 62)
5. `p2pRequestToken` — P2P_REQUEST (cycle 63, this cycle)

### New bridge methods (Kotlin)

```
pipeSetP2PRequestCallbackToken(handle, token): Int
pipeDispatchP2PRequestWithCallback(handle, requestHandle): Long
```

`pipeDispatchP2PRequestWithCallback` returns a `Long` (raw
handle), not an `Int` (error code). The convention is:
non-zero = success (response handle), 0 = failure
(no callback registered, callback threw, or callback
returned 0). The C side can call `TPipe_getLastError` to
distinguish between the failure modes.

### C callback signature

```c
tpipe_handle_t fn(uint64_t token, tpipe_handle_t request);
```

The C side receives a request handle (typically a content
handle with the P2PRequest JSON as text) and returns a
response handle (typically a content handle with the
P2PResponse JSON as text).

### Handle ownership

- **Request handle:** the bridge owns it. The bridge
  releases the request handle in a `finally` block after
  the callback fires, regardless of success or failure.
  The C side must not release the request handle.
- **Response handle:** the C side owns it. The C side
  must release the response handle via
  `TPipe_Content_release` when done with it.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.
The dispatch entry point returns `long` (raw handle), not
`int` (error code).

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block explaining the contract (including the
ownership rules).

### C test

`test_tpipe_abi.c` gained:

- `on_p2p_request` — the C callback matching
  `tpipe_handle_t(uint64_t, tpipe_handle_t)`. It reads
  the request text, creates a new content handle with
  the response JSON ("PONG"), and returns the new
  handle.
- `g_p2p_*` — module-level state.
- `test_pipe_p2p_request_cycle63_lifecycle` — covers:
  - Register, set, dispatch
  - Callback fired + correct token + non-zero request
    handle
  - Response handle non-zero, response text contains
    "PONG"
  - C side releases response handle
  - Invalid pipe handle returns 0 (handle consumed)
  - No-callback no-op: clear token, dispatch returns 0,
    request handle released

## Test results

```
[pipe P2P_REQUEST bridge cycle 63]
  PASS  TPipe_RegisterLambda(P2P_REQUEST)                   token=10
  PASS  TPipe_Pipe_setP2PRequestCallbackToken               rc=0
  PASS  dispatch returned non-zero response                 handle=…
  PASS  P2P_REQUEST callback                                fired
  PASS  callback saw correct token                          token=10
  PASS  callback received non-zero request handle           handle=…
  PASS  response text correct                               response="{"output":{"text":"PONG"}}"
  PASS  TPipe_Content_release(g_thread, resp_content)      rc=0
  PASS  invalid pipe handle                                 returned 0
  PASS  no-callback no-op                                   returned 0
```

**Full suite:** 1911 PASS / 0 FAIL (up from 1888 in cycle 62
= +23 new assertions).

## Findings during implementation

1. **P2P_REQUEST returns a handle, not an error code.** The
   C callback signature is `tpipe_handle_t fn(...)`. The
   @CEntryPoint wrapper therefore returns `long`, not
   `int`. This is a different convention from the other
   callback kinds (which all return `int` and use 0 for
   success). The C header doc comment explains this.

2. **Handle ownership is asymmetric.** The request handle
   is consumed by the bridge; the response handle is
   owned by the C side. This means the C side MUST NOT
   release the request handle (the bridge does it for
   them), and MUST release the response handle (the
   bridge hands it off). This is the standard "caller-
   frees" convention for output parameters.

3. **The bridge never touches P2PRequest/P2PResponse
   types.** This is intentional. P2PRequest contains a
   `MultimodalContent` field for the prompt, which would
   hit the AOT metadata gap (cycle 57). By treating both
   handles as opaque (the C side is responsible for
   reading/writing the content via `TPipe_Content_*`),
   the bridge avoids the serialization issue entirely.

4. **No-callback path is graceful.** If no token is
   registered, the bridge releases the request handle
   and returns 0. The C side can detect this case
   without a thrown exception.

## Next step

The remaining work for the suspend-callback bridge:

1. **GENERIC** — the last of the 8 callback kinds. The
   signature is `void fn(uint64_t token, const void* data,
   size_t len)` — fires a raw byte payload to the C
   side. Useful for emitting raw LLM tokens before
   they're parsed into strings.

## ABI symbol count

Before cycle 63: 781 TPipe_* function symbols.
After cycle 63:  783 TPipe_* function symbols (781 + 2 new
exports).
