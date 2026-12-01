# Cycle 77 — PipeTracer addEvent + replaceTrace JSON

## Goal

Add C ABI accessors for the 2 PipeTracer methods that
let the C side append or replace trace events:
- `addEvent(pipelineId, event)` — append a single event
- `replaceTrace(pipelineId, events)` — replace the whole
  event list

The C side could previously start, clear, and read
traces, but had no way to write trace events from native
code.

## New symbols (2)

| symbol | purpose |
|--------|---------|
| `TPipe_PipeTracer_addEventJson` | append a single trace event (JSON) |
| `TPipe_PipeTracer_replaceTraceJson` | replace the whole event list (JSON array) |

## Source mods

### New bridge methods (Kotlin)

2 new methods in `NativeBridge.kt`. Both deserialize the
JSON via `com.TTT.Util.deserialize` and call the
underlying PipeTracer methods.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pipe_tracer_add_event_cycle77_lifecycle` covering:

- Start a trace, clear it, verify count = 0
- Append a single event, verify count = 1
- Append a second event, verify count = 2
- Read the first event back as JSON, verify round-trip
- Replace the trace with 3 events, verify count = 3
- Negative: invalid JSON for addEvent returns -5
- Negative: invalid JSON for replaceTrace returns -5
- Disable + shutdown

## Test results

```
[pipe tracer add event cycle 77]
  PASS  getTraceEventCount (after clear)                   = 0
  PASS  getTraceEventCount (after addEvent)                 = 1
  PASS  getTraceEventCount (after 2nd addEvent)              = 2
  PASS  addEvent then getTraceEventJson                      round-trip
  PASS  getTraceEventCount (after replaceTrace)              = 3
  PASS  addEventJson (invalid JSON)                          rc=-5
  PASS  replaceTraceJson (invalid JSON)                     rc=-5
```

**Full suite:** 2170 PASS / 0 FAIL (up from 2154 in cycle 76
= +16 new assertions).

The test process still segfaults at JVM teardown (pre-existing
issue documented in cycle 34's review). This commit reorders
cycle 77 to run BEFORE cycle 75 in the test runner, so all
of cycle 77's tests run before the segfault hits.

## Findings during implementation

1. **TraceEvent is @Serializable.** The existing
   `com.TTT.Util.deserialize<TraceEvent>(json)` handles
   the JSON parsing. The C side passes the full event as
   JSON.

2. **TraceEventType and TracePhase are enums** referenced
   by their string names (`"EXECUTION_START"`, `"BEGIN"`)
   in the JSON. kotlinx-serialization handles the enum
   conversion automatically.

3. **The test process still segfaults at teardown after
   cycle 75.** Reordering the tests to put cycle 77 before
   cycle 75 (and the segfault trigger) ensures all of cycle
   77's tests run.

## Next step

Remaining work for 1:1 ABI coverage:

1. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
2. **Other deep-dive findings** — continue auditing
   uncovered areas. The remaining work is in obscure
   edge cases (per-field accessors on private fields,
   complex nested objects, etc.) or in features that
   require FFI for Kotlin lambdas.

## ABI symbol count

Before cycle 77: 859 TPipe_* function symbols.
After cycle 77:  861 TPipe_* function symbols (859 + 2 new
exports).
