# Cycle 19 — Streaming/Stall detection

## Scope

The streaming-stall subsystem consists of:

- **`com.TTT.Pipe.StreamingStallDetector`** — runtime detector that
  tracks token-arrival intervals and uses statistical deviation
  (μ + k·σ) to detect abnormally long silences.
- **`com.TTT.Pipe.StreamingStallConfig`** — serializable config
  (windowSize, stddevMultiplier, stallMinSilenceMs, maxStallRetries,
  warmupTokenCount).
- **`com.TTT.Pipe.StreamingCallbackBuilder`** — fluent builder for
  constructing a `StreamingCallbackManager`.

`StreamingStallDetector` takes a `suspend (StallEvent) -> Unit` callback
in its constructor. Wiring a C function pointer to a `suspend` slot
requires the suspend-callback bridge, which is still deferred (cycles
22+).

Cycle 19 ships only the per-Pipe stall-detector config surface. The
detector instance + the stall-event callback land in a later cycle
alongside the rest of the suspend-callback bridge.

## Symbols added (4)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_Pipe_getEnableStallDetector`                 | Read the per-pipe enable flag                 |
| 2  | `TPipe_Pipe_setEnableStallDetector`                 | Write the per-pipe enable flag                |
| 3  | `TPipe_Pipe_getStallDetectorConfigJson`             | Read the config as JSON                       |
| 4  | `TPipe_Pipe_setStallDetectorConfigJson`             | Write the config from JSON                    |

## Design decisions

### `StreamingStallConfig` exchanged as JSON

`StreamingStallConfig` is a serializable data class with five
fields. Rather than wire 10 typed accessors (5 fields × 2 directions),
the C ABI exchanges it as JSON via
`com.TTT.Util.serialize` / `deserialize`. The C side parses the
JSON in C using any library; the bridge handles the
kotlinx-serialization round trip.

### Per-Pipe state, not a singleton

The stall-detector config lives on `Pipe` (var `enableStallDetector`,
var `stallDetectorConfig`). The C ABI takes a Pipe handle, so the
cycle 19 symbols follow the same handle-based pattern as the rest of
the Pipe surface (e.g. `TPipe_Pipe_setName`).

### Suspension bridge still deferred

The `StreamingStallDetector` constructor takes a `StallCallback`
(`suspend (StallEvent) -> Unit`). The C side would have to register
a function pointer via `TPipe_RegisterLambda` and we'd have to
write a coroutine-dispatcher that wraps the C call as a `suspend`
function. Both pieces are deferred to the cycle that wires the
full suspend-callback bridge (planned for cycle 22+).

## Source modifications

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 new bridge
  methods.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4 matching
  `@CEntryPoint` declarations.
- `test/native/c/graalvm_abi.h` — 4 new function declarations.
- `test/native/c/test_tpipe_abi.c` — new `test_stall_detector_lifecycle`
  function.

## Test results

603/603 PASS. The cycle 19 tests add 13 new assertions:

- **Stall detector (13):** default enable flag = 0, set to 1 + readback,
  setStallDetectorConfigJson with a custom config (windowSize=100,
  stddevMultiplier=2.5, stallMinSilenceMs=5000, maxStallRetries=5,
  warmupTokenCount=30) + getStallDetectorConfigJson contains
  `windowSize`, `100`, `maxStallRetries`, `5`, set to 0 (disable) +
  readback, malformed JSON returns INVALID_ARGUMENT, release pipe
  cleanly.

## Deferred to future cycles

- **`StreamingStallDetector` instance lifecycle** — create a
  detector for a pipe, feed it tokens, observe `StallEvent`
  firings. Needs the suspend-callback bridge for the
  `StallCallback`.
- **`StallEvent` JSON emission** — when the detector fires, the
  C side needs to receive the event. The Pipe already has a
  `stallDetector` field (private); the C ABI needs a way to
  subscribe to events, which is the suspend-callback bridge
  problem.
- **`StreamingCallbackBuilder`** — the fluent builder for
  callback managers. Same suspend-callback bridge problem.
- **`PipeTimeoutManager.handleStallSignal`** — the retry logic
  that fires when a stall is detected. Currently coupled to the
  suspend-typed callback. Defer to the same cycle as the
  StreamingStallDetector instance surface.
