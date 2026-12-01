# Cycle 47 — Trace accessors on 7 containers

## Goal

Ship the 3 trace-accessor triples on the 7 container types that the
cycle 39 audit identified as missing: Pipeline, Manifold, Junction,
Connector, MultiConnector, Splitter, DistributionGrid.

`PumpStation` already has `getTraceId` from earlier cycles. Connector
and MultiConnector do not expose `getFailureAnalysis`; the other 5 do.

## New symbols (19)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Pipeline_getTraceReport` | `pipelineGetTraceReport` | `Pipeline.getTraceReport(format)` |
| `TPipe_Pipeline_getFailureAnalysis` | `pipelineGetFailureAnalysis` | `Pipeline.getFailureAnalysis()` |
| `TPipe_Pipeline_getTraceId` | `pipelineGetTraceId` | `Pipeline.getTraceId()` |
| `TPipe_Manifold_getTraceReport` | `manifoldGetTraceReport` | `Manifold.getTraceReport(format)` |
| `TPipe_Manifold_getFailureAnalysis` | `manifoldGetFailureAnalysis` | `Manifold.getFailureAnalysis()` |
| `TPipe_Manifold_getTraceId` | `manifoldGetTraceId` | `Manifold.getTraceId()` |
| `TPipe_Junction_getTraceReport` | `junctionGetTraceReport` | `Junction.getTraceReport(format)` |
| `TPipe_Junction_getFailureAnalysis` | `junctionGetFailureAnalysis` | `Junction.getFailureAnalysis()` |
| `TPipe_Junction_getTraceId` | `junctionGetTraceId` | `Junction.getTraceId()` |
| `TPipe_Connector_getTraceReport` | `connectorGetTraceReport` | `Connector.getTraceReport(format)` |
| `TPipe_Connector_getTraceId` | `connectorGetTraceId` | `Connector.getTraceId()` |
| `TPipe_MultiConnector_getTraceReport` | `multiConnectorGetTraceReport` | `MultiConnector.getTraceReport(format)` |
| `TPipe_MultiConnector_getTraceId` | `multiConnectorGetTraceId` | `MultiConnector.getTraceId()` |
| `TPipe_Splitter_getTraceReport` | `splitterGetTraceReport` | `Splitter.getTraceReport(format)` |
| `TPipe_Splitter_getFailureAnalysis` | `splitterGetFailureAnalysis` | `Splitter.getFailureAnalysis()` |
| `TPipe_Splitter_getTraceId` | `splitterGetTraceId` | `Splitter.getTraceId()` |
| `TPipe_DistributionGrid_getTraceReport` | `distributionGridGetTraceReport` | `DistributionGrid.getTraceReport(format)` |
| `TPipe_DistributionGrid_getFailureAnalysis` | `distributionGridGetFailureAnalysis` | `DistributionGrid.getFailureAnalysis()` |
| `TPipe_DistributionGrid_getTraceId` | `distributionGridGetTraceId` | `DistributionGrid.getTraceId()` |

`getTraceReport` takes a `TraceFormat` ordinal (0=JSON, 1=HTML,
2=MARKDOWN, 3=CONSOLE). The existing `TPIPE_TRACE_FORMAT_*` #defines
from cycle 40 are reused.

`getFailureAnalysis` returns the JSON literal `"null"` when tracing is
off (the default for newly-created containers). When tracing is on and
the run produced a `FailureAnalysis`, it returns the serialized JSON
object with the standard `FailureAnalysis` shape (lastSuccessfulPipe,
failurePoint, failureReason, contextAtFailure, suggestedFixes,
executionPath).

`getTraceId` returns a UUID-shaped identifier unique per container
instance.

## Source mods

None on the TPipe side. All 3 methods are public on their respective
container classes; `TraceFormat` is the existing `com.TTT.Debug.TraceFormat`
enum (cycle 40 already exposed its ordinals); `FailureAnalysis` is the
existing `com.TTT.Debug.FailureAnalysis` `@Serializable` data class.

## Findings during implementation

1. **`bufferSize.read()` segfault on NULL pointer.** The first cycle 47
   build segfaulted when the C test called any of the new entry points
   with `buffer=NULL, bufferSize=NULL`. GraalVM's `CIntPointer.read()`
   on a NULL pointer segfaults; the existing `try { ... } catch
   (Throwable t) { ... }` wrapper catches the resulting NPE inside
   the JVM bytecode, but the crash happens in the C-to-Java transition
   shim, before the catch block runs.

   Fix: each of the 19 new Java entry points now does an explicit
   `if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;` before
   the first `bufferSize.read()`. The C test was also updated to pass
   a real `int dummy_sz` (not NULL) on the invalid-handle /
   invalid-ordinal paths so the negative-result checks still work as
   documented.

   This is a defensive-only change; it does not affect any caller
   that was previously passing a valid `bufferSize` pointer (which is
   the documented convention).

2. **`getFailureAnalysis` returns `"null"` JSON literal when tracing
   is off.** Same convention as the cycle 39 P2P nullable accessors
   (`P2PDescriptor.requestTemplate`, `P2PRequest.pcpRequest`, etc.).
   The C test checks that the size is 5 (4 chars + NUL) and the value
   is `"null"`. The bridge serializes the nullable
   `FailureAnalysis?` Kotlin return as either the JSON object or
   `null` depending on the runtime value.

3. **Trace IDs are stable UUIDs.** Each container's `getTraceId()`
   returns the same identifier for the lifetime of the container
   instance. The cycle 47 test creates a fresh container, captures
   the ID, and uses it as a sanity-check that the C ABI returns
   a non-empty 37-char string. UUIDs from the test were of the form
   `d14fc823-5571-4eef-bafa-2ae67ce4781b` (36 chars + NUL = 37).

4. **4 TraceFormat variants work on the Pipeline.** The first cycle
   47 build verified JSON (`[]` — empty trace), HTML (a full
   `<!DOCTYPE html>` 4.5 KB report), MARKDOWN (a 115-byte
   `# TPipe Trace Report` block), and CONSOLE (a 31-byte
   `=== TPipe Execution Trace ===` banner). The other 6 containers
   were only tested with JSON since their reports share the same
   rendering pipeline.

## Test results

```
[trace accessors cycle 47]
  PASS  TPipe_Pipeline_getTraceReport                fmt=0 size -> 3
  PASS  TPipe_Pipeline_getTraceReport                fmt=0 value="[]"
  PASS  TPipe_Pipeline_getTraceReport                fmt=1 size -> 4584
  PASS  TPipe_Pipeline_getTraceReport                fmt=1 value="<!DOCTYPE html>..."
  PASS  TPipe_Pipeline_getTraceReport                fmt=2 size -> 115
  PASS  TPipe_Pipeline_getTraceReport                fmt=2 value="# TPipe Trace Report..."
  PASS  TPipe_Pipeline_getTraceReport                fmt=3 size -> 31
  PASS  TPipe_Pipeline_getTraceReport                fmt=3 value="=== TPipe Execution Trace ==="
  PASS  TPipe_Pipeline_getTraceId                    size query -> 37
  PASS  TPipe_Pipeline_getTraceId                    value="d14fc823-5571-4eef-bafa-2ae67ce4781b"
  PASS  TPipe_Pipeline_getFailureAnalysis            == "null" (tracing off)
  PASS  TPipe_Pipeline_getTraceReport                invalid format ordinal -> -5
  PASS  TPipe_Pipeline_getTraceReport                invalid handle -> -2
  PASS  TPipe_Pipeline_getTraceId                    invalid handle -> -2
  PASS  TPipe_Pipeline_getFailureAnalysis            invalid handle -> -2
  PASS  TPipe_Pipeline_release                       rc=0
  (same pattern repeats for Manifold, Junction, Connector,
   MultiConnector, Splitter, DistributionGrid; 115 PASSes total
   for cycle 47)
```

**Full suite:** 1407 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 47 result.

## ABI symbol count

Before cycle 47: 644 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 47:  663 TPipe_* function symbols (644 + 19 new) + 284
TPIPE_* defines (unchanged).
