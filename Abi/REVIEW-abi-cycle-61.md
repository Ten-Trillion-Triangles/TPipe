# Cycle 61 — Pipe VALIDATION callback kind

## Goal

Add the VALIDATION callback kind on Pipe. This is the fifth of
the 8 callback kinds defined in
[CallbackRegistry.CallbackKind].

The VALIDATION callback fires BEFORE pipe execution with a
content handle wrapping the user prompt. The C side reads the
content (e.g. via `TPipe_Content_getText`), runs any validation
checks (length limits, profanity, content policy, etc.), and
returns:

- `1` (valid) — bridge proceeds to execute the pipe
- `0` (invalid) — bridge returns `-204` (VALIDATION_REJECTED)
  without running the pipe

This gives C clients a way to gate pipe execution on a custom
validator without bridging the validator logic into the JVM
side.

## New symbols (2)

| set | execute |
|-----|---------|
| `TPipe_Pipe_setValidationCallbackToken` | `TPipe_Pipe_executeWithValidationCallback` |

Plus 1 new error code:

- `TPIPE_ERR_VALIDATION_REJECTED = -204` (added to
  `ErrorCode.java` and `graalvm_abi.h`).

## Source mods

### Extended `PipeCallbackTokens`

Added a third slot `validationToken` for the VALIDATION
callback. The C ABI now exposes three independent callback
slots on a single pipe:

1. `completionToken` — STREAMING_TEXT (cycle 55)
2. `pipeCompletionToken` — PIPE_COMPLETION (cycle 60)
3. `validationToken` — VALIDATION (cycle 61, this cycle)

The C client can register any combination of these.

### New bridge methods (Kotlin)

```
pipeSetValidationCallbackToken(handle, token)
pipeExecuteWithValidationCallback(handle)
```

`pipeExecuteWithValidationCallback`:

1. Resolves the handle.
2. Reads the validation token (if any).
3. Reads the user prompt via the existing reflection-free
   `userPromptForBridge()`.
4. If a token is registered, wraps the prompt in a
   `MultimodalContent`, allocates a CONTENT handle, and fires
   the validator:
   - 1 (valid) → continue
   - 0 (invalid) → release the content handle, return -204
   - -1 (kind mismatch / exception) → release the content
     handle, return -1 (UNKNOWN)
5. Runs the pipe via `runBlocking`.
6. Returns 0 on success, -200 on pipe failure, -204 on
   validation rejection.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 2 new function declarations + 1 new
`TPIPE_ERR_VALIDATION_REJECTED` define + a doc comment block
explaining the contract.

### C test

`test_tpipe_abi.c` gained:

- `on_validation` — the C callback matching
  `int32_t(uint64_t, tpipe_handle_t)`. It records the token +
  content handle for the test to verify, and returns
  `g_validation_decision` (1 or 0) so the test can switch
  between valid and invalid at will.
- `g_validation_*` — module-level state.
- `test_pipe_validation_cycle61_lifecycle` — covers:
  - Register, set, execute (valid path → 0)
  - Callback fired + correct token + non-zero content handle
  - Re-register with rejection → -204
  - Callback fired on reject path
  - Invalid handle returns -2
  - Clear token (0) → no-op, no callback fired, pipe runs

## Test results

```
[pipe VALIDATION bridge cycle 61]
  PASS  TPipe_RegisterLambda(VALIDATION)                     token=7
  PASS  TPipe_Pipe_setValidationCallbackToken                rc=0
  PASS  TPipe_Pipe_executeWithValidationCallback (valid)     rc=0
  PASS  VALIDATION callback                                  fired
  PASS  callback saw correct token                           token=7
  PASS  callback received non-zero content handle            handle=…
  PASS  TPipe_Pipe_executeWithValidationCallback (reject)   rc=-204
  PASS  VALIDATION callback                                  fired then rejected
  PASS  TPipe_Pipe_setValidationCallbackToken(invalid)      rc=-2
  PASS  TPipe_Pipe_executeWithValidationCallback(invalid)   rc=-2
  PASS  TPipe_Pipe_setValidationCallbackToken(0L=clear)     rc=0
  PASS  no-token no-op                                       not fired
```

**Full suite:** 1869 PASS / 0 FAIL (up from 1847 in cycle 60
= +22 new assertions).

## Findings during implementation

1. **The pre-existing `preValidationFunction` on Pipe takes
   `(context, content) -> context` and returns a
   `ContextWindow`.** This is fundamentally different from the
   C callback signature `int32_t(token, content) -> int`. The
   cycle 61 bridge does NOT call into the existing
   `preValidationFunction`; it adds a new C-ABI-only
   validation slot. The two are independent and a single pipe
   can have both. Wiring the C callback into the existing
   preValidationFunction would require a translation shim
   (int → ContextWindow) and is a separate design decision.

2. **No-token no-op is the right default.** If the C client
   clears the token (or never sets one), the bridge runs the
   pipe unconditionally. This matches the cycle 55/57/60
   behavior — no token = no callback = no behavior change.

3. **Validator runs in the FFM downcall thread.** The
   `fireValidation` call uses the FFM `Linker.downcallHandle`
   path, which blocks the calling thread until the C callback
   returns. For long-running C validators, this could become
   a latency issue. The C side is expected to keep validators
   fast (e.g. simple string checks). For heavier validation,
   the C side should queue the work and return promptly.

## Next step

The remaining work for the suspend-callback bridge:

1. **TRANSFORMATION** — fire a C callback that takes a
   content handle and returns a content handle with the
   transformed content. The bridge uses the returned content
   as the new user prompt.
2. **P2P_REQUEST** — the P2PInterface.executeP2PRequest
   method on Pipe; bridge to fire the C callback.
3. **GENERIC** — raw byte-pipe for arbitrary payloads.

## ABI symbol count

Before cycle 61: 777 TPipe_* function symbols.
After cycle 61:  779 TPipe_* function symbols (777 + 2 new
exports).
