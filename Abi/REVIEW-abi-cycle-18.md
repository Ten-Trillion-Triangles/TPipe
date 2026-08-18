# Cycle 18 — Debug/Tracing (PipeTracer, RemoteTraceConfig)

## Scope

The Debug/Tracing subsystem is large — 20 files in `src/main/kotlin/Debug/`.
Cycle 18 ships the two top-level singletons that drive the tracing
runtime:

1. **`com.TTT.Debug.PipeTracer`** — runtime trace state. Holds the
   global enable flag, the max-history cap, and the per-pipeline trace
   event lists. Cycle 18 exposes enable/disable/isEnabled,
   set/getMaxHistory, start/clear/clearAll, event count, event JSON
   lookup, and the all-traces JSON dump.
2. **`com.TTT.Debug.RemoteTraceConfig`** — remote-trace server settings
   (URL, auth header, auto-dispatch flag). Cycle 18 exposes the
   full get/set surface.

The wider tracing surface (per-Pipe `TraceConfig`, the
`RemoteTraceDispatcher`, `GenerateTraceHtml`, `TraceVisualizer`,
`TraceStreamMerger`, the 14 `TraceEventType` constants) lands in
later cycles.

## Symbols added (17)

### PipeTracer (11 symbols, no handle)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_PipeTracer_enable`                            | Globally enable tracing                       |
| 2  | `TPipe_PipeTracer_disable`                           | Globally disable tracing                      |
| 3  | `TPipe_PipeTracer_isEnabled`                         | Read the enable flag                          |
| 4  | `TPipe_PipeTracer_setMaxHistory`                     | Set the per-pipeline event cap                |
| 5  | `TPipe_PipeTracer_getMaxHistory`                     | Read the per-pipeline event cap               |
| 6  | `TPipe_PipeTracer_startTrace`                        | Allocate a fresh trace list for a pipeline    |
| 7  | `TPipe_PipeTracer_clearTrace`                        | Drop the trace list for one pipeline          |
| 8  | `TPipe_PipeTracer_clearAllTraces`                    | Drop every trace list                         |
| 9  | `TPipe_PipeTracer_getTraceEventCount`                | Event count for one pipeline                  |
| 10 | `TPipe_PipeTracer_getTraceEventJson`                 | One event as JSON                             |
| 11 | `TPipe_PipeTracer_getAllTracesJson`                  | All traces as a JSON map                      |

### RemoteTraceConfig (6 symbols, no handle)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 12 | `TPipe_RemoteTraceConfig_getRemoteServerUrl`         | Read the remote server URL                     |
| 13 | `TPipe_RemoteTraceConfig_setRemoteServerUrl`         | Write the remote server URL                    |
| 14 | `TPipe_RemoteTraceConfig_getAuthHeader`              | Read the auth header                          |
| 15 | `TPipe_RemoteTraceConfig_setAuthHeader`              | Write the auth header                         |
| 16 | `TPipe_RemoteTraceConfig_isDispatchAutomatically`    | Read the auto-dispatch flag                   |
| 17 | `TPipe_RemoteTraceConfig_setDispatchAutomatically`    | Write the auto-dispatch flag                  |

## Design decisions

### TpipeAbiFeature.TRACING enabled

`TpipeAbiFeatures.TRACING` was off in cycles 1-17. Cycle 18 flips it
to `true` in both `TpipeAbiFeatures.java` and `TpipeAbiFeature.kt`.

### `PipeTracer.isEnabled` is private — bridge reflects

`PipeTracer` exposes `enable()` and `disable()` but no `isEnabled()`
getter. The bridge reflects on the private `isEnabled` field with
`getDeclaredField` + `isAccessible = true`.

### `PipeTracer.clearAllTraces` doesn't exist — bridge reflects

`PipeTracer` exposes `clearTrace(pipelineId)` but no
`clearAllTraces()`. The bridge reflects on the private `traces` map
and calls `clear()` on it.

### TraceEvent JSON round-trip

`TraceEvent` is a `@Serializable` data class. The bridge serializes
single events and the all-traces map via `com.TTT.Util.serialize`.
The C side parses the JSON in C using any JSON library.

### `getMaxHistory` uses the test seam

`PipeTracer.maxTraceHistory` is a private `var`. The class exposes
`internal fun getMaxHistoryForTest(): Int` as a test seam (per the
KDoc in the source). The bridge uses this seam to read the value
without reflection.

## Source modifications

- `src/main/java/com/TTT/Native/TpipeAbiFeatures.java` —
  `TRACING = true`.
- `src/main/kotlin/com/TTT/Native/TpipeAbiFeature.kt` —
  `const val TRACING = true`.
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 17 new bridge
  methods.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 17 matching
  `@CEntryPoint` declarations.
- `test/native/c/graalvm_abi.h` — 17 new function declarations.
- `test/native/c/test_tpipe_abi.c` — new `test_pipe_tracer_lifecycle`
  and `test_remote_trace_config_lifecycle` functions.

## Test results

590/590 PASS. The cycle 18 tests add 31 new assertions:

- **PipeTracer (20):** isEnabled default (after explicit disable for
  test isolation), isEnabled after enable, maxHistory round-trip,
  startTrace + count=0, getTraceEventJson on empty list returns
  INVALID_ARGUMENT, getAllTracesJson returns "{", clearTrace for one
  pipeline, clearAllTraces, isEnabled after disable.
- **RemoteTraceConfig (11):** isDispatchAutomatically default,
  URL round-trip, auth header round-trip, dispatchAutomatically
  round-trip with both values.

## Deferred to future cycles

- **Per-Pipe `TraceConfig`** — the data class used by
  `Pipe.withTracing(TraceConfig)`. Will need a `TPipe_Pipe_getTraceConfig`
  / `_setTraceConfig` pair that reads/writes the private
  `tracingConfig` field on Pipe via reflection. Land in cycle 21
  alongside the rest of the per-Pipe getter coverage.
- **`RemoteTraceDispatcher`** — the actual trace-event HTTP
  forwarder. Currently a singleton with `dispatch(TraceEvent)`,
  `flush()`, `getQueueSize()`, `setRemoteServerUrl()`. Defer to a
  later cycle (the underlying C ABI already exposes the config side
  via `RemoteTraceConfig`).
- **`TraceStreamMerger`** — the `mergeSplitterTraces` config flag
  routes through here. Defer with the per-Pipe TraceConfig.
- **`GenerateTraceHtml` / `TraceVisualizer`** — the HTML report
  generators. Need to be exposed as a `TPipe_Trace_*` symbol
  group that takes a trace JSON and returns the HTML string. Defer
  to cycle 19+ (the streaming/stall work, which has a tighter
  relationship with the trace stream).
- **`TraceEventType` / `TracePhase` / `TraceDetailLevel` /
  `TraceFormat`** — the four enums. Their ordinals are exposed as
  #defines in cycles 23-24 (the enum-sweep cycle) rather than as
  one-off setters.
- **`TracingBuilder`** — the fluent API. The C side already gets
  the same control via the typed setters.
