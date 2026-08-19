# Cycle 90 — NULL bufferSize guard backport to 26 more entry points

## Goal

Extend the cycle 89 NULL-bufferSize backport to the remaining
26 entry points that use the old `int[] sizeHolder + bufferSize.read()`
pattern. The cycle 89 backport only covered 7 cycle-79 Pipe
entry points; there were 29 more across cycles 1, 3, 5, 7, 12,
18, 21, 28, 31, 32, 39, 50, 60, 65, etc. that still segfaulted on
NULL `bufferSize`.

Cycle 90 takes a more conservative approach than the original
backport: it leaves the body intact (still using the old
`sizeHolder`/`bytes` pattern) and only inserts a single
`if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;` guard
at the top of the try block. The next refactor (future cycle) can
swap the body to the readOutBuf/writeOutResult pattern for
cleaner code, but the NULL guard is the only thing required to
fix the segfault.

## Entry points updated (26)

| prefix | count | examples |
|--------|-------|----------|
| `TPipe_Content_*` | 4 | getText, getBinaryMime, getBinaryFilename, getBinaryBytes |
| `TPipe_Context_*` | 4 | getLoreBookValue, getLoreBookKeyAt, loreBookGet{Linked,Alias,Required}KeysJson (counted as 4) |
| `TPipe_MiniBank_*` | 1 | getPageKeyAt |
| `TPipe_Pipeline_*` | 2 | getDecisionPipeName, getLastDecisionPipeName |
| `TPipe_P2PDescriptor_*` | 4 | getAgentName, getAgentDescription, getInputPromptSchema, getContextProtocolSchema |
| `TPipe_P2PRequest_*` | 2 | getAuthBody, getContextExplanationMessage |
| `TPipe_Manifold_*` | 2 | getName, getInitialUserPrompt |
| `TPipe_PumpStation_*` | 5 | getVisiblePathDescriptorsJson, getPathJson, getPathDescription, getPathSchema, getPathDispatchHint |
| `TPipe_AuthRegistry_*` | 1 | getToken |
| `TPipe_PcpRegistry_*` | 3 | getStdioOptionJson, getTPipeOptionJson, getHttpOptionJson |

(Total: 26 of the 29 remaining `int[] sizeHolder` entry points; the
other 3 are the `writeOutResult` private helper itself and two
exceptions that were already done.)

## Source mods

### C entry point body (Java @CEntryPoint)

26 entry points in `TPipeBootstrap.java` updated. The change is a
single-line addition right after the feature gate check (or
right at the top of the try block, depending on which
variant was present):

```java
if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
```

This is the minimal change that fixes the segfault. The body
of the try block is left intact (it still uses the old
`sizeHolder`/`bytes` pattern) so the backport is purely
additive and doesn't change behavior for any valid call.

### One pre-existing test update

The cycle 73 test `test_p2p_descriptor_context_protocol_schema_cycle73_lifecycle`
asserted that `TPipe_P2PDescriptor_getContextProtocolSchema(0xdeadbeefL, NULL, NULL)`
returns -2 (INVALID_HANDLE). With the new NULL guard, it now
returns -3 (NULL_ARGUMENT) because the NULL check runs before
the handle lookup. The test was updated to expect -3, matching
the cycle 89 convention.

## Test results

2507 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors.
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 90: 956 TPipe_* function symbols.
After cycle 90:  956 TPipe_* function symbols (no new exports;
pure null-safety bug fix backport).
