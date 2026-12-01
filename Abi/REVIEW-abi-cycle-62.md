# Cycle 62 — Pipe TRANSFORMATION callback kind

## Goal

Add the TRANSFORMATION callback kind on Pipe. This is the
sixth of the 8 callback kinds defined in
[CallbackRegistry.CallbackKind].

The TRANSFORMATION callback fires BEFORE pipe execution with
a content handle wrapping the user prompt. The C side reads
the content (e.g. via `TPipe_Content_getText`), performs a
transformation (lowercase, summarize, translate, redact, etc.),
creates a new content handle via
`TPipe_Content_create + TPipe_Content_setText`, and returns
the new handle. The bridge reads the transformed text from
the returned handle, releases it, and uses the transformed
text as the new user prompt for pipe execution.

This is a powerful feature: it lets C clients modify the
prompt that goes to the LLM (or any downstream pipe) without
implementing the transformation in Kotlin/Java. Combined with
cycle 61's VALIDATION kind, the C client can build a full
pre-execution pipeline: validate the prompt, then transform
it, then run the pipe.

## New symbols (2)

| set | execute |
|-----|---------|
| `TPipe_Pipe_setTransformationCallbackToken` | `TPipe_Pipe_executeWithTransformationCallback` |

## Source mods

### Extended `PipeCallbackTokens`

Added a fourth slot `transformationToken` for the
TRANSFORMATION callback. The C ABI now exposes four
independent callback slots on a single pipe:

1. `completionToken` — STREAMING_TEXT (cycle 55)
2. `pipeCompletionToken` — PIPE_COMPLETION (cycle 60)
3. `validationToken` — VALIDATION (cycle 61)
4. `transformationToken` — TRANSFORMATION (cycle 62, this cycle)

The C client can register any combination.

### New bridge methods (Kotlin)

```
pipeSetTransformationCallbackToken(handle, token)
pipeExecuteWithTransformationCallback(handle)
```

`pipeExecuteWithTransformationCallback`:

1. Resolves the handle.
2. Reads the transformation token (if any).
3. Reads the user prompt via `userPromptForBridge()`.
4. If a token is registered:
   a. Wraps the prompt in a `MultimodalContent` and
      allocates a CONTENT handle (the source).
   b. Fires the transformer with `(token, sourceHandle)`.
   c. Releases the source handle.
   d. If the transformer returns 0 (null handle), returns
      -1 (UNKNOWN).
   e. Looks up the returned handle, verifies it's a
      CONTENT handle, reads the text. If the handle is
      invalid, returns -5 (INVALID_ARGUMENT) after
      attempting release.
   f. Releases the returned content handle.
5. Runs the pipe with the (possibly transformed) prompt.
6. Returns 0 on success, -200 on pipe failure.

### C callback signature

```c
tpipe_handle_t fn(uint64_t token, tpipe_handle_t content);
```

The C side receives a content handle (source) and returns a
NEW content handle with the transformed content. The C side
creates the new handle via `TPipe_Content_create` +
`TPipe_Content_setText`. The bridge will release the
returned handle after reading its text; the C side MUST NOT
release the returned handle (doing so would be a double-free).

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block explaining the contract (including the
ownership rule for the returned handle).

### C test

`test_tpipe_abi.c` gained:

- `on_transformation` — the C callback matching
  `tpipe_handle_t(uint64_t, tpipe_handle_t)`. It reads
  the source text, creates a new content handle, sets the
  transformed text ("TRANSFORMED: hello world"), and
  returns the new handle.
- `g_transformation_*` — module-level state.
- `test_pipe_transformation_cycle62_lifecycle` — covers:
  - Register, set, execute — pipe runs with the
    transformed prompt
  - Callback fired + correct token + non-zero content
    handle
  - Result text contains "TRANSFORMED:" (proves the
    transformed prompt was used)
  - Invalid handle returns -2
  - Clear token (0) → no-op, pipe runs with original
    prompt

## Test results

```
[pipe TRANSFORMATION bridge cycle 62]
  PASS  TPipe_RegisterLambda(TRANSFORMATION)                 token=9
  PASS  TPipe_Pipe_setTransformationCallbackToken            rc=0
  PASS  TPipe_Pipe_executeWithTransformationCallback        rc=0
  PASS  TRANSFORMATION callback                              fired
  PASS  callback saw correct token                           token=9
  PASS  callback received non-zero content handle            handle=…
  PASS  transformed prompt used                              result="…TRANSFORMED: hello world"
  PASS  TPipe_Pipe_setTransformationCallbackToken(invalid)  rc=-2
  PASS  TPipe_Pipe_executeWithTransformationCallback(invalid) rc=-2
  PASS  TPipe_Pipe_setTransformationCallbackToken(0L=clear) rc=0
  PASS  no-token no-op                                       not fired
```

**Full suite:** 1888 PASS / 0 FAIL (up from 1869 in cycle 61
= +19 new assertions).

## Findings during implementation

1. **TpipeHandle is a value class.** The `lookup` and
   `release` methods on `HandleRegistry` take `TpipeHandle`,
   not raw `Long`. The C-side handle is a raw `Long`; the
   bridge has to wrap it: `TpipeHandle(rawLong)`. The
   first compile failed with "Argument type mismatch:
   actual type is 'Long', but 'TpipeHandle' was expected."
   Fixed by wrapping the raw handle before the lookup call.

2. **Returned content handle ownership.** The C callback
   returns a handle that the bridge owns. The bridge reads
   the text immediately and releases the handle. This
   sidesteps the cross-language ownership question (does
   the C side own it? does the JVM?) by giving the bridge
   full ownership. Documented in the C header comment.

3. **No transformation = no callback = no behavior change.**
   When the C client clears the token or never sets one,
   the bridge runs the pipe with the original prompt.
   This matches the cycle 55/57/60/61 behavior.

4. **Validator + transformer can coexist.** A C client can
   register BOTH a VALIDATION token (cycle 61) and a
   TRANSFORMATION token (cycle 62). The order of execution
   is: validate first (if both are set), then transform,
   then run the pipe. This matches the typical request
   pipeline: check the input, then normalize it.

## Next step

The remaining work for the suspend-callback bridge:

1. **P2P_REQUEST** — the P2PInterface.executeP2PRequest
   method on Pipe; bridge to fire the C callback with a
   P2PRequest content handle, the C side returns a
   P2PResponse content handle.
2. **GENERIC** — raw byte-pipe for arbitrary payloads
   (e.g. raw LLM tokens before they're parsed into
   strings).

## ABI symbol count

Before cycle 62: 779 TPipe_* function symbols.
After cycle 62:  781 TPipe_* function symbols (779 + 2 new
exports).
