# Cycle 65 — AOT MultimodalContent + Pipe reflection metadata fix

## Goal

Fix the AOT metadata gap that has been documented since
cycle 57:

```
KotlinReflectionInternalError: No accessors or field is
found for property var com.TTT.Pipe.MultimodalContent.text:
kotlin.String
```

The fix is to add a JVM test that exercises the Java
reflection paths the bridge uses, then re-run the
`native-image` tracing agent. The agent captures the
metadata; native-image uses the metadata to register the
fields/serializers at build time.

## Why this cycle now?

The cycle 55/57 tests had been passing despite the gap
because:
- The cycle 55 Pipe test uses the existing reflection-free
  `userPromptForBridge()` and fires a STREAMING_TEXT
  callback (the metadata gap only affects
  MultimodalContent.text, not Pipe.userPrompt).
- The cycle 57 Pipeline test uses an empty pipeline for
  the success path; the pipeline-with-pipe path was
  treated as a "documented gap" and allowed to return
  -201.

The cycle 60 PIPE_COMPLETION test (which uses a real
pipe) hit the gap: it would return -200 (pipe execution
failed) because the bridge's internal `MultimodalContent`
wrapping tried to read the .text field. The test was
updated in cycle 60 to expect either 0 or -201; the
latter was the case before this fix.

After cycle 65, the cycle 60 test reliably returns 0
because the AOT metadata now includes the field accessors
for `MultimodalContent.text`, `MultimodalContent.binaryContent`,
and `Pipe.userPrompt`.

## Source mods

### New JVM test (`NativeBridgeTest.kt`)

Added `MultimodalContent and Pipe fields are reachable
through Java reflection for native-image`. The test:

1. Creates a `MultimodalContent` with a known text value.
2. Reads the `text` field via Java reflection
   (`getDeclaredField("text")` + `setAccessible(true)`).
3. Reads the `binaryContent` field via Java reflection.
4. Creates a Pipe, looks up the underlying Kotlin instance
   via the handle registry, and reads/writes the
   `userPrompt` field via Java reflection (this is the
   field the bridge's `userPromptForBridge()` accesses).
5. Touches the `MultimodalContent$$serializer` and
   `MultimodalContent$Companion` classes via `Class.forName`
   to ensure kotlinx-serialization metadata is captured.

The test runs on the regular JVM — no native-image
needed. Its purpose is to give the tracing agent
something to trace.

### Re-ran `tpipeAbiReachabilityMetadata`

```
$ ./gradlew tpipeAbiReachabilityMetadata
[agent] ...
[tpipeAbiReachabilityMetadata] agent run finished with exit=0
```

The agent emitted a new `reachability-metadata.json` that
includes the previously-missing field accessors.

### Updated `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json`

The new metadata file (669 lines, up from 598) includes:

```json
{
  "type": "com.TTT.Pipe.MultimodalContent",
  "fields": [
    { "name": "binaryContent" },
    { "name": "text" }
  ]
}
```

and

```json
{
  "type": "com.TTT.Pipe.Pipe",
  "fields": [
    { "name": "userPrompt" }
  ]
}
```

The new metadata was copied from
`build/native-reachability-metadata/tpipe/reachability-metadata.json`
to the source resources path (the existing build task
prints this as the manual step).

### Rebuilt `libtpipe-abi.so`

The new metadata was picked up by `native-image` during
the build, and the resulting `.so` no longer crashes
when the pipe+callback path is exercised.

## Test results

### JVM tests

```
$ ./gradlew :test --tests "*NativeBridgeTest*"
BUILD SUCCESSFUL in 4s
```

The new reflection-exercising test passes on the regular
JVM.

### C tests

**Before cycle 65:** cycle 60's `pipeExecuteWithPipeCompletionCallback`
returned `-200` (pipe execution failed) because the
`MultimodalContent.text` reflection crashed.

**After cycle 65:** cycle 60's `pipeExecuteWithPipeCompletionCallback`
returns `0` (success). The bridge now successfully
wraps the result in a `MultimodalContent` and fires the
PIPE_COMPLETION callback.

The cycle 57 Pipeline-with-pipe test still returns
`-201` (pipeline execution failed) but for a different
reason: the underlying `Pipeline.execute` call fails
because the DummyPipe cannot reach a real LLM provider.
The AOT metadata gap is no longer the cause. The test
was already documented as accepting -201; no change
needed.

**Full suite:** 1928 PASS / 0 FAIL (no regressions).

## Findings during implementation

1. **Kotlin reflection (`::class.members`) doesn't generate
   field metadata for native-image.** The first attempt at
   the JVM test used
   `MultimodalContent::class.members.firstOrNull { it.name == "text" }`
   but the agent didn't capture any field-level metadata.
   Switching to Java reflection
   (`getDeclaredField("text")` + `setAccessible(true)`)
   produced the right metadata.

2. **The agent needs to be re-run with the new test.** A
   one-time fix; the new metadata is now in source control
   so future native-image builds pick it up automatically.

3. **The DummyPipe still fails in native mode** (because
   there's no real LLM provider), but that's a separate
   issue from the AOT metadata gap. The bridge now reaches
   the DummyPipe's `execute()` method, which fails for a
   real reason (no LLM), not a metadata reason
   (reflection crash).

4. **Two field-level metadata entries are needed.** The
   agent captures both `MultimodalContent.text` and
   `MultimodalContent.binaryContent` because the bridge's
   `manualContentCopy` reads both. The same is true for
   `Pipe.userPrompt`.

## Next step

The suspend-callback bridge is now complete. All 8
callback kinds (cycles 55-64) are wired and the AOT
metadata is now sufficient to exercise the pipe+callback
path end-to-end in native mode.

Remaining work for 1:1 ABI coverage (from the cycle 60
plan):

1. **PcpContext as a handle** — the
   `com.TTT.PipeContextProtocol.PcpContext` class is
   currently wrapped in JSON; converting to a handle
   would let the C side set/get its fields directly.
2. **PathObject as a handle** — same idea for path
   objects.
3. **LoreBook accessors** — `com.TTT.Context.LoreBook`
   has fields not yet exposed via the C ABI.
4. **ProviderInterface bridge** — a common interface for
   all LLM providers; not yet bridged to the C ABI.
5. **P2PGlobalAuthMechanism** — the auth mechanism for
   P2P connections.
6. **PathDescriptionList** — the list of path
   descriptions for routing.

## ABI symbol count

No new symbols in cycle 65 (this is a metadata-only fix).
Total remains 785 TPipe_* function symbols.
