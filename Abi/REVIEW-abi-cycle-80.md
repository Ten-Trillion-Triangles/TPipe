# Cycle 80 — Pipeline scalar field accessors

## Goal

Continue the cycle 79 audit on the Pipeline class. 5 new symbols
that close the remaining small scalar / map fields on
[com.TTT.Pipeline.Pipeline] that the C ABI was missing.

## New symbols (5)

| symbol | purpose |
|--------|---------|
| `TPipe_Pipeline_setUpdateGlobalContext` | setter for the bool flag |
| `TPipe_Pipeline_getPipelineContainer` | string repr of `Any?` field |
| `TPipe_Pipeline_setPipelineContainer` | sentinel-string setter |
| `TPipe_Pipeline_getPipeMetadataJson` | serialize the map |
| `TPipe_Pipeline_clearPipeMetadata` | clear the map in-place |

## Source mods

### New bridge methods (Kotlin)

5 new methods in `NativeBridge.kt`. All use reflection on the
private fields of `Pipeline` because the existing
`pipelineGetUpdateGlobalContext` / `pipelineGetPipeMetadataCount`
already use that pattern. The fields are private, so direct
property access is not possible.

`pipelineGetPipelineContainer` returns the container's
`toString()` (typed as `Any?` — typically a Manifold/Junction/
Splitter reference). For null containers it returns the literal
string `"null"` so the C side has a stable, parseable value.

`pipelineSetPipelineContainer` wraps the C string into a
`java.util.concurrent.atomic.AtomicReference` to satisfy the
`Any?` type. An empty C string clears the field back to null.
Production code that needs to bind a real Manifold/Junction
should go through the Kotlin API; the C ABI's
`pipelineSetPipelineContainer` is for diagnostics / round-trip
testing.

### AOT fix: NULL bufferSize handling

The C entry points added in cycle 79 followed the older pattern
that calls `bufferSize.read()` even when the C side passes
`NULL` for `bufferSize`. This segfaults in native-image
(NPE → SIGSEGV). Cycle 80 adopts the newer `readOutBuf` /
`writeOutResult` helper pattern used by cycles 41/42/46 etc.:

```java
if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
byte[] outBuf = readOutBuf(buffer, bufferSize.read());
int[] sizeArr = new int[] { bufferSize.read() };
int rc = NativeBridge.INSTANCE.pipelineGetPipelineContainer(handle, outBuf, sizeArr);
writeOutResult(outBuf, sizeArr, buffer, bufferSize);
return rc;
```

The `readOutBuf` helper returns null when the buffer pointer is
null, and the bridge writes the required size into the
`sizeArr` either way. The test for the negative path
(`NULL, NULL` arguments) now expects `TPIPE_ERR_NULL_ARGUMENT`
(-3) instead of `TPIPE_ERR_INVALID_HANDLE` (-2).

### New C entry points (Java @CEntryPoint)

5 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The
3 string-out params use the `readOutBuf` / `writeOutResult`
helper pattern.

### C header

`graalvm_abi.h` gained 5 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pipeline_scalar_fields_cycle80_lifecycle` covering:

* `updateGlobalContext` default + round-trip + reset
* `pipelineContainer` default = "null" + set/get + empty clears
* `pipeMetadata` count default = 0
* `pipeMetadata` JSON default = "{}"
* `clearPipeMetadata` idempotent
* 3 negative-path tests with `0xdeadbeefL` handle

## Test results

2280 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 81 will likely target Manifold /
   Junction scalar fields, mirroring cycles 79 + 80.
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (`TPipe_Pipe_getCurrentPipelineId`,
   `TPipe_Pipe_getTodoPageKey`, `TPipe_Pipe_getTodoListInstructions`,
   `TPipe_Pipe_getJsonInput`, `TPipe_Pipe_getJsonOutput`,
   `TPipe_Pipe_getLastErrorJson`, `TPipe_Pipe_getPipeMetadataJson`)
   so they don't segfault when called with NULL bufferSize.

## ABI symbol count

Before cycle 80: 887 TPipe_* function symbols.
After cycle 80:  892 TPipe_* function symbols (887 + 5 new
exports).
