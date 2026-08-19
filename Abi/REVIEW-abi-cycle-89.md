# Cycle 89 — NULL bufferSize backport to cycle 79 Pipe entry points

## Goal

Backport the NULL-safe pattern (used in cycles 80/82/84/85/86/87/88)
to the 7 cycle-79 string-out Pipe entry points that still used
the old `bufferSize.read()` pattern. Without the backport,
calling any of these with a NULL `bufferSize` pointer segfaults
the native-image runtime.

## Entry points updated (7)

| entry point | status |
|-------------|--------|
| `TPipe_Pipe_getCurrentPipelineId` | cycle 79 → cycle 89 NULL-safe |
| `TPipe_Pipe_getTodoPageKey` | cycle 79 → cycle 89 NULL-safe |
| `TPipe_Pipe_getTodoListInstructions` | cycle 79 → cycle 89 NULL-safe |
| `TPipe_Pipe_getJsonInput` | cycle 79 → cycle 89 NULL-safe |
| `TPipe_Pipe_getJsonOutput` | cycle 79 → cycle 89 NULL-safe |
| `TPipe_Pipe_getLastErrorJson` | cycle 79 → cycle 89 NULL-safe |
| `TPipe_Pipe_getPipeMetadataJson` | cycle 79 → cycle 89 NULL-safe |

All 7 used the same `int[] sizeHolder + byte[] bytes +
copyBytesToCBuffer` block. Cycle 89 replaces it with the
`readOutBuf(buffer, bufferSize.read())` + `writeOutResult(...)`
pattern from cycles 80/88, plus an explicit
`if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;` guard.

## Source mods

### C entry point body (Java @CEntryPoint)

7 entry points in `TPipeBootstrap.java` updated. The body went
from:

```java
int[] sizeHolder = new int[1];
byte[] bytes = null;
if (buffer.isNonNull()) {
    sizeHolder[0] = bufferSize.read();   // SIGSEGV if bufferSize is null
    bytes = new byte[sizeHolder[0]];
}
int rc = NativeBridge.INSTANCE.pipeGetXxx(handle, bytes, sizeHolder);
if (rc == ErrorCode.OK && bytes != null) {
    copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
}
bufferSize.write(sizeHolder[0]);
```

to:

```java
if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
byte[] outBuf = readOutBuf(buffer, bufferSize.read());
int[] sizeArr = new int[] { bufferSize.read() };
int rc = NativeBridge.INSTANCE.pipeGetXxx(handle, outBuf, sizeArr);
writeOutResult(outBuf, sizeArr, buffer, bufferSize);
return rc;
```

### New C test (cycle 89)

`test_pipe_get_string_null_buffersize_cycle89_lifecycle` covers:

* 7 NULL-bufferSize calls (one per updated entry point) return -3
* Size-query pattern (NULL buffer, valid `&sz` pointer) still returns 0
  on success — the call works as a "how big?" probe
* Invalid-handle priority: with NULL bufferSize, the NULL check runs
  first (-3). With a valid bufferSize pointer, the handle lookup
  runs first (-2)

## Test results

2507 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 90 will likely target the
   PumpStation `getKillSwitchJson` parity (most containers
   expose it, PumpStation may not) and other one-off getters
   identified in the diff audit.
3. **Audit other C entry points** for the same bufferSize
   pattern that was fixed for cycle 79 Pipe — there may be a
   few stragglers in earlier cycles (e.g., cycle 12, cycle 18).

## ABI symbol count

Before cycle 89: 956 TPipe_* function symbols.
After cycle 89:  956 TPipe_* function symbols (no new exports;
pure bug-fix backport).
