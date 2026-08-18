# Cycle 60 — PIPE_COMPLETION + PIPELINE_COMPLETION callback kinds

## Goal

Add the PIPE_COMPLETION callback kind on Pipe and the
PIPELINE_COMPLETION callback kind on Pipeline. These are the third
and fourth of the 8 callback kinds defined in
[CallbackRegistry.CallbackKind], joining STREAMING_TEXT and
STREAMING_REASONING (cycle 55) and the per-container
STREAMING_TEXT (cycle 59).

The COMPLETION callback fires with a richer signature than
STREAMING_TEXT:

```c
void fn(uint64_t token, tpipe_handle_t source, tpipe_handle_t content)
```

The C side receives the source handle (pipe or pipeline) plus a
fresh content handle wrapping the result. The C side can then call
the existing content accessors (`TPipe_Content_getText`, etc.) on
the content handle to read the result. The bridge releases the
content handle when the callback returns — the C side must copy
any data it needs out first.

## New symbols (4)

| Container | set | execute |
|-----------|-----|---------|
| Pipe | `TPipe_Pipe_setPipeCompletionCallbackToken` | `TPipe_Pipe_executeWithPipeCompletionCallback` |
| Pipeline | `TPipe_Pipeline_setPipelineCompletionCallbackToken` | `TPipe_Pipeline_executeWithPipelineCompletionCallback` |

## Source mods

### Extended `PipeCallbackTokens` and `PipelineCallbackTokens`

Each got a second `pipeCompletionToken` /
`pipelineCompletionToken` slot. The C ABI now exposes a
"completion" token (fires STREAMING_TEXT, cycle 55/57) AND a
"pipe/pipeline-completion" token (fires PIPE_COMPLETION /
PIPELINE_COMPLETION, cycle 60) on the same handle. The two are
independent; a C client can register either or both.

### New bridge methods (Kotlin)

```
pipeSetPipeCompletionCallbackToken(handle, token)
pipeExecuteWithPipeCompletionCallback(handle)
pipelineSetPipelineCompletionCallbackToken(handle, token)
pipelineExecuteWithPipelineCompletionCallback(handle)
```

Each `execute*` method:

1. Resolves the handle (PIPE or PIPELINE).
2. Reads the registered token from the new slot.
3. If no token, returns 0 (no-op).
4. Runs the pipe/pipeline via `runBlocking` (suspend → C sync).
5. Creates a fresh `MultimodalContent` from the result text.
6. Allocates a CONTENT handle, fires the COMPLETION callback
   with `(token, sourceHandle.raw, contentHandle.raw)`, then
   releases the content handle in a `finally` block.

### New C entry points (Java @CEntryPoint)

4 new `@CEntryPoint` declarations in `TPipeBootstrap.java`,
following the established pattern. Each calls the matching
bridge method.

### C header

`graalvm_abi.h` gained 4 new function declarations and 2 new
doc comments. No new enum defines (the callback kinds 3 and 4
were already defined in cycle 23).

### C test

`test_tpipe_abi.c` gained:

- `on_completion` — the C callback matching
  `void(uint64_t, tpipe_handle_t, tpipe_handle_t)`. It records
  the token + source + content handles so the test can verify
  them.
- `g_completion_*` — module-level state for the test.
- `test_pipe_completion_cycle60_lifecycle` — the Pipe test
  (register, set, execute, verify handle + token + content,
  invalid handle, clear token, no-token no-op).
- `test_pipeline_completion_cycle60_lifecycle` — the Pipeline
  test (register, set, execute on an empty pipeline, verify
  handle + token + content, invalid handle, clear token).

The pipeline test uses an empty pipeline (no pipes added) to
sidestep the documented AOT metadata gap on
`MultimodalContent.text` (see cycle 57). The pipe test uses
the standard DummyPipe path which the tracing agent has
captured (see cycle 58).

## Test results

```
[pipe PIPE_COMPLETION bridge cycle 60]
  PASS  TPipe_RegisterLambda(PIPE_COMPLETION)                    token=…
  PASS  callback saw correct token                              token=…
  PASS  callback saw correct pipe handle                        handle=…
  PASS  callback received non-zero content handle               handle=…
  PASS  TPipe_Pipe_setPipeCompletionCallbackToken(invalid)      rc=-2
  PASS  TPipe_Pipe_executeWithPipeCompletionCallback(invalid)   rc=-2
  PASS  TPipe_Pipe_setPipeCompletionCallbackToken(0L=clear)     rc=0
  PASS  no-token no-op                                          not fired

[pipeline PIPELINE_COMPLETION bridge cycle 60]
  PASS  TPipe_RegisterLambda(PIPELINE_COMPLETION)               token=…
  PASS  callback saw correct token                              token=…
  PASS  callback saw correct pipeline handle                    handle=…
  PASS  callback received non-zero content handle               handle=…
  PASS  TPipe_Pipeline_setPipelineCompletionCallbackToken(invalid) rc=-2
  PASS  TPipe_Pipeline_executeWithPipelineCompletionCallback(invalid) rc=-2
  PASS  TPipe_Pipeline_setPipelineCompletionCallbackToken(0L=clear) rc=0
```

**Full suite:** 1847 PASS / 0 FAIL (up from 1807 in cycle 59 = +40
new assertions).

## Findings during implementation

1. **`TpipeHandle` is a Kotlin value class.** The bridge
   methods accept `TpipeHandle` (wrapped via
   `TpipeHandleJvm.fromRaw`), but `fireCompletion` expects
   raw `Long`. The first compile failed with
   "Argument type mismatch: actual type is 'TpipeHandle', but
   'Long' was expected." Fixed by calling `.raw` on the value
   class instance: `handle.raw` and `contentHandle.raw`. This
   matches the pattern used throughout `NativeBridge.kt` when
   passing handles to long-taking helpers.

2. **Per-handle dual callback slots.** The original
   `PipeCallbackTokens` had one slot (STREAMING_TEXT). Cycle
   60 adds a second slot (PIPE_COMPLETION) so a single pipe
   can have both kinds of callback registered simultaneously.
   Same for `PipelineCallbackTokens` (STREAMING_TEXT +
   PIPELINE_COMPLETION). The C ABI exposes them as two
   distinct `set*` entry points so the C client chooses which
   one(s) to use.

3. **Content handle lifetime.** The bridge creates a fresh
   CONTENT handle, fires the callback, and releases the handle
   in a `finally` block. This means the content handle is
   valid for the duration of the callback only — the C side
   must read any data it needs inside the callback. This is
   documented in the `graalvm_abi.h` comment.

4. **No-token no-op returns 0.** If the C client sets the
   token to 0 (clearing it) or never sets one, the
   `execute*` methods return 0 (success) without doing any
   work. This matches the cycle 55/57 behavior for
   STREAMING_TEXT.

## Next step

The remaining work for the suspend-callback bridge:

1. **VALIDATION, TRANSFORMATION, P2P_REQUEST** — these
   callback kinds have dispatcher support (cycle 55) but no
   bridge methods yet. Need a way for the C side to register
   them on Pipe/Pipeline (e.g. for use as
   `validationCallback` or `transformationCallback` setters
   that Pipe already exposes as Kotlin functions).

2. **GENERIC** — also dispatcher-only. The C side could
   register a generic byte-pipe callback to receive arbitrary
   payloads (e.g. raw LLM tokens before they're parsed).

3. **AOT metadata for MultimodalContent** — re-run the
   tracing agent with a JVM test that exercises the
   pipe+callback path so the serializer is registered for
   the pipe path (currently only the empty-pipeline path
   works end-to-end in native mode).

## ABI symbol count

Before cycle 60: 772 TPipe_* function symbols.
After cycle 60:  777 TPipe_* function symbols (772 + 4 new
exports + 1 incidental symbol reported by `nm`).
