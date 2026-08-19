# Cycle 64 — Pipe GENERIC callback kind

## Goal

Add the GENERIC callback kind on Pipe. This is the eighth
and final callback kind defined in
[CallbackRegistry.CallbackKind], completing the
suspend-callback bridge's 8-kind coverage.

The GENERIC callback fires with a raw byte payload
(`uint64_t token, const void* data, size_t len`). The
bridge copies the bytes into a short-lived arena for the
duration of the C callback. Useful for emitting raw LLM
tokens before they're parsed into strings, or for any
other opaque payload.

## New symbols (2)

| set | fire |
|------|------|
| `TPipe_Pipe_setGenericCallbackToken` | `TPipe_Pipe_fireGenericCallback` |

## Completion of the 8 callback kinds

With cycle 64, all 8 callback kinds defined in
`CallbackRegistry.CallbackKind` are now wired through the
C ABI:

| Kind | C signature | Bridge status |
|------|-------------|---------------|
| 1 STREAMING_TEXT | `void fn(token, chunk, len)` | Cycles 55, 57, 59 |
| 2 STREAMING_REASONING | same as 1 | shares STREAMING_TEXT |
| 3 PIPE_COMPLETION | `void fn(token, pipe, content)` | Cycle 60 |
| 4 PIPELINE_COMPLETION | same as 3 | Cycle 60 |
| 5 P2P_REQUEST | `tpipe_handle_t fn(token, request)` | Cycle 63 |
| 6 VALIDATION | `int32_t fn(token, content)` | Cycle 61 |
| 7 TRANSFORMATION | `tpipe_handle_t fn(token, content)` | Cycle 62 |
| 99 GENERIC | `void fn(token, data, len)` | Cycle 64 (this cycle) |

All 8 kinds are registered via `TPipe_RegisterLambda`,
stored in `CallbackRegistry`, fired via
`NativeCallbackDispatcher`, and exposed as bridge methods
on the appropriate container (Pipe, Pipeline, or
P2PInterface containers).

## Source mods

### Extended `PipeCallbackTokens`

Added a sixth slot `genericToken`. The C ABI now exposes
six independent callback slots on a single pipe:

1. `completionToken` — STREAMING_TEXT (cycle 55)
2. `pipeCompletionToken` — PIPE_COMPLETION (cycle 60)
3. `validationToken` — VALIDATION (cycle 61)
4. `transformationToken` — TRANSFORMATION (cycle 62)
5. `p2pRequestToken` — P2P_REQUEST (cycle 63)
6. `genericToken` — GENERIC (cycle 64, this cycle)

### New bridge methods (Kotlin)

```
pipeSetGenericCallbackToken(handle, token): Int
pipeFireGenericCallback(handle, data: ByteArray): Int
```

`pipeFireGenericCallback` copies the bytes into a
short-lived arena via the existing `fireGeneric` helper
(cycle 55), invokes the C callback via FFM downcall, and
closes the arena. The C side must read the bytes before
returning.

### C callback signature

```c
void fn(uint64_t token, const void* data, size_t len);
```

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.
`fireGenericCallback` takes `(handle, CCharPointer data,
int dataLen)` — the Java side reads `dataLen` bytes from
`data` into a `byte[]` and passes that to the bridge.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block explaining the contract (the data
buffer is only valid for the duration of the C callback).

### C test

`test_tpipe_abi.c` gained:

- `on_generic` — the C callback matching
  `void(uint64_t, const void*, size_t)`. It records the
  token + bytes + length so the test can verify them.
- `g_generic_*` — module-level state.
- `test_pipe_generic_cycle64_lifecycle` — covers:
  - Register, set, fire with 16-byte payload
  - Callback fired + correct token + correct length +
    correct bytes
  - Invalid handle returns -2
  - Clear token → no-op

## Test results

```
[pipe GENERIC bridge cycle 64]
  PASS  TPipe_RegisterLambda(GENERIC)                       token=11
  PASS  TPipe_Pipe_setGenericCallbackToken                  rc=0
  PASS  TPipe_Pipe_fireGenericCallback                      rc=0
  PASS  GENERIC callback                                    fired
  PASS  callback saw correct token                          token=11
  PASS  callback received correct byte count                len=16
  PASS  callback received correct bytes                     bytes match
  PASS  TPipe_Pipe_fireGenericCallback(invalid)             rc=-2
  PASS  TPipe_Pipe_setGenericCallbackToken(0L=clear)        rc=0
  PASS  no-token no-op                                      not fired
```

**Full suite:** 1928 PASS / 0 FAIL (up from 1911 in cycle 63
= +17 new assertions).

## Findings during implementation

1. **All 8 callback kinds now wired through the C ABI.**
   Cycles 55-64 covered the bridge methods and
   per-container entry points for all 8 kinds. The
   underlying dispatcher (cycle 55) and CallbackRegistry
   (cycle 23) have been the only source of truth for
   signatures.

2. **fireGeneric already existed.** The cycle 55
   dispatcher built `fireGeneric(token, data: ByteArray)`
   but there was no bridge entry point to call it. Cycle
   64 just adds the missing bridge.

3. **The C side reads bytes from a CCharPointer.** The
   @CEntryPoint wrapper uses
   `CCharPointer.read(int)` to copy each byte into a
   Java `byte[]`. This is the standard C-to-Java byte
   copy pattern; for large payloads, the `CCharPointer`
   also has bulk read methods (`readArray`), but the
   per-byte loop is fine for the small payloads used in
   tests.

## Next step

All 8 callback kinds are now wired. Remaining work for
1:1 ABI coverage:

1. **Fix the AOT MultimodalContent metadata gap** so the
   pipe+callback path works end-to-end with real pipes
   (currently the test uses empty pipelines / non-execute
   paths to sidestep the gap).
2. **Audit other uncovered areas:** PcpContext as a
   handle, PathObject as a handle, LoreBook accessors,
   ProviderInterface bridge, P2PGlobalAuthMechanism,
   PathDescriptionList.

## ABI symbol count

Before cycle 64: 783 TPipe_* function symbols.
After cycle 64:  785 TPipe_* function symbols (783 + 2 new
exports).
