# TPipe Container Trajectories & Failure Patterns

## 1. Pipe / Pipeline / Connector / MultiConnector

- **Expected Trajectory**:
  `PIPE_START (INITIALIZATION)` -> `CONTEXT_PULL` / `CONTEXT_PREPARED` -> `VALIDATION_START` -> `VALIDATION_SUCCESS` -> `PRE_INVOKE` -> `API_CALL_START` -> `API_CALL_SUCCESS` -> `POST_GENERATE` -> `TRANSFORMATION_START` -> `TRANSFORMATION_SUCCESS` -> `PIPE_SUCCESS` -> `PIPE_END`.
- **Multi-Stream Correlation**:
  - A `Pipe` broadcasts to all IDs in `activeTraceIds` and recursively propagates `traceConfig` + `activeTraceIds` to `validatorPipe`, `transformationPipe`, `branchPipe`, and `reasoningPipe`.
  - `Connector` / `MultiConnector` runs can merge child pipeline traces upward via `TraceStreamMerger.bubbleMerge(parent, child, ...)` (deduplicated by `timestamp-pipeId-eventType`).
- **Failure & Anomaly Signals**:
  - `PIPE_RETRY`: Always indicates at least one failed attempt (classified as `CRITICAL` priority and `FAILURE` node status even if a later retry succeeds).
  - `PIPE_TIMEOUT`, `API_CALL_FAILURE`, `VALIDATION_FAILURE`, `TRANSFORMATION_FAILURE`, `PIPELINE_FAILURE`, `PIPELINE_TERMINATION`.
  - `KILLSWITCH_TRIPPED`: Token budget exceeded mid-run.

---

## 2. Splitter

- **Expected Trajectory**:
  `SPLITTER_START` -> `SPLITTER_CONTENT_DISTRIBUTION` -> `SPLITTER_PARALLEL_START` -> `SPLITTER_PIPELINE_DISPATCH` -> `SPLITTER_PARALLEL_AWAIT` -> (interleaved child `PIPE_*` events if `mergeSplitterTraces = true`) -> `SPLITTER_PIPELINE_COMPLETION` / `SPLITTER_PIPELINE_CALLBACK` -> `SPLITTER_RESULT_COLLECTION` -> `SPLITTER_COMPLETION_CALLBACK` -> `SPLITTER_SUCCESS` -> `SPLITTER_END`.
- **Failure & Anomaly Signals**:
  - `SPLITTER_FAILURE` or any child `PIPE_FAILURE` / `API_CALL_FAILURE` inside a parallel branch.
  - Missing `SPLITTER_PIPELINE_COMPLETION` for one of the dispatched branches indicates a hung or timed-out branch.

---

## 3. Manifold

- **Expected Trajectory**:
  `MANIFOLD_START` -> `MANIFOLD_INIT_CHECK` -> loop (`MANIFOLD_LOOP_ITERATION`): `MANAGER_TASK_ANALYSIS` -> `MANAGER_DECISION` -> `MANAGER_AGENT_SELECTION` -> `AGENT_REQUEST_EXTRACTION` -> `AGENT_REQUEST_VALIDATION` -> `AGENT_DISPATCH` -> (`P2P_REQUEST_START` / `P2P_TRANSPORT_SEND` / `PCP_CONTEXT_TRANSFER` / `P2P_TRANSPORT_RECEIVE` / `P2P_REQUEST_SUCCESS`) -> `AGENT_RESPONSE` -> `AGENT_RESPONSE_PROCESSING` -> `TASK_PROGRESS_UPDATE` -> `TASK_COMPLETION_CHECK` -> `MANIFOLD_TERMINATION_CHECK` -> `MANIFOLD_SUCCESS` -> `MANIFOLD_END`.
- **Failure & Anomaly Signals**:
  - `MANIFOLD_LOOP_LIMIT_EXCEEDED`: Manager did not converge within max iterations.
  - `AGENT_REQUEST_INVALID` or `MANIFOLD_RECOVERY_ATTEMPT`: Malformed manager dispatch or recovery fallback.
  - `P2P_COMMUNICATION_FAILURE` / `P2P_REQUEST_FAILURE`: Remote agent transport failure.
  - `MANIFOLD_FAILURE`.

---

## 4. Junction

- **Expected Trajectory**:
  - **Discussion mode**: `JUNCTION_START` -> rounds (`JUNCTION_ROUND_START` -> `JUNCTION_PARTICIPANT_DISPATCH` -> `JUNCTION_PARTICIPANT_RESPONSE` -> `JUNCTION_VOTE_TALLY` -> `JUNCTION_CONSENSUS_CHECK` -> `JUNCTION_ROUND_END`) -> `JUNCTION_SUCCESS` -> `JUNCTION_END`.
  - **Workflow mode**: `JUNCTION_WORKFLOW_START` -> `JUNCTION_PHASE_START` -> `JUNCTION_HANDOFF` -> `JUNCTION_PHASE_END` -> `JUNCTION_WORKFLOW_SUCCESS` -> `JUNCTION_WORKFLOW_END`.
  - May pause/resume via `JUNCTION_PAUSE` / `JUNCTION_RESUME`.
- **Failure & Anomaly Signals**:
  - `JUNCTION_FAILURE`, `JUNCTION_WORKFLOW_FAILURE`.
  - Repeated `JUNCTION_CONSENSUS_CHECK` without convergence, or `Dispatches > Responses` in the Participant Interactions table.

---

## 5. DistributionGrid

- **Expected Trajectory**:
  `DISTRIBUTION_GRID_INIT` -> `DISTRIBUTION_GRID_VALIDATION_START` -> `DISTRIBUTION_GRID_VALIDATION_SUCCESS` -> `DISTRIBUTION_GRID_START` -> discovery/registry ops (`DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_PULL`, `DISTRIBUTION_GRID_REGISTRY_PROBE`, `DISTRIBUTION_GRID_REGISTRY_REGISTRATION`, `DISTRIBUTION_GRID_REGISTRY_QUERY`, `DISTRIBUTION_GRID_DISCOVERY_ADMISSION`) -> `DISTRIBUTION_GRID_POLICY_EVALUATION` -> `DISTRIBUTION_GRID_ROUTER_DECISION` -> either local (`DISTRIBUTION_GRID_LOCAL_WORKER_DISPATCH` -> `DISTRIBUTION_GRID_LOCAL_WORKER_RESPONSE`) or remote (`DISTRIBUTION_GRID_SESSION_HANDSHAKE` -> `DISTRIBUTION_GRID_MEMORY_ENVELOPE` -> `DISTRIBUTION_GRID_PEER_HANDOFF` -> `DISTRIBUTION_GRID_PEER_RESPONSE` -> `DISTRIBUTION_GRID_RETURN_ROUTING`) -> `DISTRIBUTION_GRID_DURABILITY_CHECKPOINT` -> `DISTRIBUTION_GRID_SUCCESS` -> `DISTRIBUTION_GRID_END`.
- **Failure & Anomaly Signals**:
  - `DISTRIBUTION_GRID_VALIDATION_FAILURE`, `DISTRIBUTION_GRID_FAILURE`.
  - `DISTRIBUTION_GRID_LOOP_GUARD`: Routing cycle prevented across grid nodes.
  - Registry lease or public listing stalls (`DISTRIBUTION_GRID_REGISTRY_LEASE_RENEWAL`, `DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW`).

---

## 6. PumpStation

- **Expected Trajectory (Turn-Based State Machine)**:
  `PUMP_STATION_STARTED` -> per-turn cycle (`turnIndex = 0, 1, ...`):
  1. `PUMP_STATION_HEALTH_CHECK_STARTED` / `COMPLETED`
  2. `PUMP_STATION_JUDGE_STARTED` / `COMPLETED` (or `SKIPPED`)
  3. `PUMP_STATION_DISPATCH_STARTED` / `COMPLETED` (plus optional `PUMP_STATION_GATEWAY_*`, `PUMP_STATION_SUPERPATH_*`, `PUMP_STATION_PATH_SAFETY_*`, `PUMP_STATION_PATH_VALIDATION_COMPLETED`)
  4. `PUMP_STATION_PATH_SELECTED` -> `PUMP_STATION_PATH_STARTED` -> `PUMP_STATION_PATH_COMPLETED` (or `PATH_BATCH_*`)
  5. Optional async/nested work: `PUMP_STATION_FOREGROUND_AGENT_COMPLETED`, `PUMP_STATION_BACKGROUND_AGENT_QUEUED`, `PUMP_STATION_NESTED_P2P_COMPLETED`, `PUMP_STATION_ASYNC_TURN_APPENDED`, `PUMP_STATION_INTERVENTION_*`
  6. Memory & compaction: `PUMP_STATION_MEMORY_UPDATE_STARTED` / `COMPLETED` (`compactionPercent`), `PUMP_STATION_MEMORY_WRITE_EVALUATED`, `PUMP_STATION_COMPACTION_STARTED` / `COMPLETED`, `PUMP_STATION_SAFE_PRUNE_APPLIED` / `DRY_RUN_COMPLETED`
  7. Exit & goal validation: `PUMP_STATION_GOAL_VALIDATION_STARTED` / `COMPLETED` -> `PUMP_STATION_POST_GOAL_COMPLETED` -> `PUMP_STATION_COMPLETED` (or `SUSPENDED` / `RESUMED`).
- **Failure & Anomaly Signals**:
  - `PUMP_STATION_FAILED`, `PUMP_STATION_PATH_FAILED`.
  - `PUMP_STATION_LOOP_GUARD_TRIPPED`: Repeated path/action cycle halted.
  - `PUMP_STATION_CONTEXT_BLOWOUT_DETECTED` or sparkline `>= 90%` (`blowout 90%`).
  - `PUMP_STATION_COMPACTION_INFLATED` / `PUMP_STATION_COMPACTION_ROLLED_BACK` / `PUMP_STATION_COMPACTION_HANDED_OFF`: Compaction failed to shrink context and had to roll back or hand off.
  - `PUMP_STATION_INTERRUPT_OVERFLOW_DROPPED`, `PUMP_STATION_HARNESS_WARNING`.
  - `PUMP_STATION_RESERVE_PATH_REVEALED` / `PUMP_STATION_PATH_HIDDEN`: Dynamic path visibility shifts worth checking when expected paths stop appearing.

---

## Token Accounting Rules

- **Always exclude `KILLSWITCH_CHECK`**: Its token metadata reports cumulative spend *at the time of the check*, not incremental spend. Counting it double-counts prior API calls.
- **PumpStation**: Tokens are reported both per-event (in `ps-event-extras` chips and `inputTokens`/`outputTokens`/`totalTokens` metadata) and trace-wide in `.trace-token-card`.
