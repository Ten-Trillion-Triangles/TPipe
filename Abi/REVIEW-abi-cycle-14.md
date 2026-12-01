# Cycle 14 — PumpStation runtime harness

## Scope

Public surface of `com.TTT.Pipeline.PumpStation`. PumpStation is the runtime
agentic harness — the orchestrator that runs the manager/worker loop, judges
task completion, dispatches paths, manages compaction, and runs the
kill-switch/token-budget enforcement. Cycle 7 exposed a small subset (name,
maxLoopIterations, etc.) and cycle 9 added a single manager-token-budget handle.
Cycle 14 closes the gap by exposing the full set of station-level config
getters/setters so a C host can construct, configure, and run a PumpStation
without touching the Kotlin source.

## Symbols added (50)

| # | C symbol                                                          | What it does                                              |
|---|-------------------------------------------------------------------|-----------------------------------------------------------|
| 1 | `TPipe_PumpStation_create`                                        | Allocate a new PumpStation handle                         |
| 2 | `TPipe_PumpStation_release`                                       | Release the handle                                        |
| 3 | `TPipe_PumpStation_tripKillSwitch`                                | Trip the kill switch (idempotent)                         |
| 4 | `TPipe_PumpStation_getTraceId`                                    | Read the trace id (empty pre-init)                        |
| 5 | `TPipe_PumpStation_requestJudgeNextTurn`                          | Set the judge-next-turn flag                              |
| 6 | `TPipe_PumpStation_pauseAt`                                       | Set a pause phase (PumpStationPausePhase ordinal)        |
| 7 | `TPipe_PumpStation_getMaxTurns` / `setMaxTurns`                   | Harness turn cap                                          |
| 8 | `TPipe_PumpStation_getMaxTurnHistorySize` / `setMaxTurnHistorySize` | Max history elements                                    |
| 9 | `TPipe_PumpStation_getPersonality` / `setPersonality`             | Personality / persona string                              |
| 10 | `TPipe_PumpStation_getSystemTask` / `setSystemTask`              | System task string                                        |
| 11 | `TPipe_PumpStation_getUserGuidelines` / `setUserGuidelines`      | User guidelines string                                    |
| 12 | `TPipe_PumpStation_getEntryUserPrompt` / `setEntryUserPrompt`    | Initial user prompt                                       |
| 13 | `TPipe_PumpStation_getTurnSummary`                                | Read turn summary (no setter — internal write only)       |
| 14 | `TPipe_PumpStation_getConcurrencyMode` / `setConcurrencyMode`    | PumpStationConcurrencyMode enum (Async/Blocking)          |
| 15 | `TPipe_PumpStation_getMemoryManagementMode` / `setMemoryManagementMode` | PumpStationMemoryManagementMode enum             |
| 16 | `TPipe_PumpStation_getCompactionStrategy` / `setCompactionStrategy` | PumpStationCompactionStrategy enum                     |
| 17 | `TPipe_PumpStation_getCompactionThreshold` / `setCompactionThreshold` | double                                              |
| 18 | `TPipe_PumpStation_getJudgeRunMode` / `setJudgeRunMode`          | PumpStationJudgeRunMode enum (Always/FlagTriggered)       |
| 19 | `TPipe_PumpStation_getSkipJudgeOnFirstTurn` / `setSkipJudgeOnFirstTurn` | bool                                              |
| 20 | `TPipe_PumpStation_getPathExecutionShape` / `setPathExecutionShape` | PathExecutionShape enum (SinglePath/MultiPath)         |
| 21 | `TPipe_PumpStation_getMaxConcurrentBackgroundAgents` / `setMaxConcurrentBackgroundAgents` | int             |
| 22 | `TPipe_PumpStation_getMaxConcurrentForegroundAgents` / `setMaxConcurrentForegroundAgents` | int             |
| 23 | `TPipe_PumpStation_getForegroundTurnInterval` / `setForegroundTurnInterval` | int                                              |
| 24 | `TPipe_PumpStation_getBackgroundTurnInterval` / `setBackgroundTurnInterval` | int                                              |
| 25 | `TPipe_PumpStation_getStopHarnessOnInvalidPathRequest` / `setStopHarnessOnInvalidPathRequest` | bool              |
| 26 | `TPipe_PumpStation_getRequirePathSelectionRationale` / `setRequirePathSelectionRationale` | bool                    |
| 27 | `TPipe_PumpStation_isHarnessReady`                               | bool (read-only)                                          |
| 28 | `TPipe_PumpStation_getSafePruneEnabled` / `setSafePruneEnabled`  | bool (SafePrune master switch)                            |
| 29 | `TPipe_PumpStation_getSafePruneSizeThreshold` / `setSafePruneSizeThreshold` | int (SafePrune min size)                       |

(50 symbols = 6 lifecycle + 4*2 string getters/setters + 4*2+1 enum pairs + 8*2 int/bool pairs + 2 standalone bools + 1 double pair + 1 read-only string + 1 set/2 set+get safePrune + 1 standalone bool isHarnessReady; double is a separate return type).

## Notable design decisions

### Bridge-field choice: prefer public setters when available, reflect otherwise

`PumpStation` exposes 22 of the 50 targets via public setters/getters
(e.g. `setMaxTurns`, `getPersonality`, `getJudgeRunMode`,
`setCompactionStrategy`, `setSafePruneEnabled` has no public setter so we
reflect on `safePruneEnabled`). The bridge uses the public path where it
exists; otherwise it reflects on the private field directly. This keeps the
TPipe source unchanged (no new public methods were added) while still
letting the C ABI round-trip the values.

The earlier cycle-14 draft code reflected on `runsInBackground` and
`suppressHistoryEmit` thinking they lived on `PumpStation` — they actually
live on `PathObject`. The corrected bridge removes those 4 buggy symbols
(path-level accessors will land in a future cycle that also adds a
`PATH_OBJECT` handle kind).

### Enum ordinals exposed as `int`

`PumpStationConcurrencyMode` (2 ordinals), `PumpStationMemoryManagementMode`
(3 ordinals), `PumpStationCompactionStrategy` (3 ordinals),
`PumpStationJudgeRunMode` (2 ordinals), and `PathExecutionShape` (2 ordinals)
all round-trip via `int` ordinal. Setter with an out-of-range ordinal
returns `TPIPE_ERR_INVALID_ARGUMENT` (-5). The header file documents the
mapping in a comment block at the top of the PumpStation section.

### `pauseAt` semantics: replace, not append

`PumpStation.pauseAt(vararg phases)` replaces any previously set pause
phases. The C ABI passes a single ordinal and the bridge constructs a
`PumpStationPausePhase` vararg (single element) — equivalent to
`ps.pauseAt(phase)` in Kotlin.

### `turnSummary` is read-only via the C ABI

`turnSummary` is set internally by the compaction agent; there is no
public setter. The C ABI exposes only the getter. Future cycles may add a
getter for the in-progress compaction state if the host needs it.

### `isHarnessReady` reflects a private bool

`harnessIsReady` is `private var` with no public getter. The bridge
reflects on it directly and returns `0` (false) before `P2PInitInternal` is
called. The C test asserts this pre-init false value explicitly.

### `TPipe_PumpStation_create` returns 0 on feature-disabled

If `TpipeAbiFeature.PIPELINE.not()` at the Java layer, the create method
returns `0L` (null handle) without calling into the bridge. Same early-out
as `TPipe_Pipe_create`.

## Build environment fixes (cycle 14 blocked, then unblocked)

The native-image build at cycle 13 had been working, but the
`work/abi-modern` worktree build started failing during cycle 14 with a
cascade of `IllegalAccessError` exceptions — the GraalVM 24 launcher is a C
binary that does not read `JAVA_OPTS`; module access flags have to go
through `NATIVE_IMAGE_OPTIONS`. Cycle 14 also discovered two new
requirements: the build script was not putting `build/resources/main` on
the native-image classpath (so the jline stub configs were invisible),
and a logback `Logger` instance was leaking into the image heap, requiring
`--initialize-at-build-time=ch.qos.logback,org.slf4j,org.xml.sax.helpers`.
All four fixes are documented in `build.gradle.kts` near the affected code.

## Test results

447/447 PASS. The new test function `test_pump_station_lifecycle` covers:

- 4 string round-trips (personality, systemTask, userGuidelines, entryUserPrompt)
- 6 int round-trips (maxTurns, maxTurnHistorySize, maxConcurrentBackgroundAgents,
  maxConcurrentForegroundAgents, foregroundTurnInterval, backgroundTurnInterval)
- 1 double round-trip (compactionThreshold)
- 4 bool round-trips (skipJudgeOnFirstTurn, stopHarnessOnInvalidPathRequest,
  requirePathSelectionRationale, safePruneEnabled)
- 1 int round-trip (safePruneSizeThreshold)
- 5 enum round-trips with full ordinal coverage (2+3+3+2+2 = 12 values)
- `pauseAt` with valid and invalid phase ordinal
- `requestJudgeNextTurn` (idempotent)
- `tripKillSwitch` (idempotent)
- `getTraceId` (pre-init empty string)
- `isHarnessReady` (pre-init false)
- Release + invalid-handle release
- `TPipe_init` + `TPipe_shutdown`

80 new assertions, all passing.

## Files changed

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — added `PUMP_STATION` enum entry
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 50 new bridge methods under "PumpStation (Cycle 14)"
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 50 new `@CEntryPoint` declarations + `readOutBuf`/`writeOutResult` helper methods
- `test/native/c/graalvm_abi.h` — 50 new function declarations + 5 enum ordinal #defines
- `test/native/c/test_tpipe_abi.c` — new `test_pump_station_lifecycle` function
- `build.gradle.kts` — fixed `JAVA_OPTS` → `NATIVE_IMAGE_OPTIONS` for module exports, added `build/resources/main` to classpath, added `--initialize-at-build-time` for logback/slf4j/xml.sax
- `Abi/REVIEW-abi-cycle-14.md` — this document

## Deferred to future cycles

- Path-level accessors (`runsInBackground`, `suppressHistoryEmit`,
  `maxConcurrentAgents`, etc.) live on `PathObject`, not `PumpStation`. They
  need a new `PATH_OBJECT` handle kind and a path-list iterator — not in
  cycle 14 scope.
- `PathSafetyAgent`, `InterventionAgent`, `HealthAgent`, `LorebookAgent`,
  `SummaryAgent`, `GoalAgent`, `PostGoalAgent` slots — exposed as separate
  Pipeline/P2PInterface handles via `addWorker`/`addParticipant`/`setRouter`
  in cycle 22.
- Compaction cursor / lorebook cursor / safe-prune strategy —
  v3 internals, not user-facing.
