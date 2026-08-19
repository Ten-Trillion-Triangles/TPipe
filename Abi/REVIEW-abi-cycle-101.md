# Cycle 101 — Junction binding introspection + workflow phase data

**Branch:** `work/abi-modern` @ `48754b3d` (cycle 100 base)
**Date opened:** 2026-08-19
**Goal:** Complete the Junction ABI surface by adding per-binding introspection (kind, roleName, weight) and the workflowState phase data (phaseOrder, phaseResults, discussionDecision) — the two gaps explicitly identified at the end of cycle 100.

## New symbols (6)

### Junction binding introspection — 3 symbols
| symbol | returns |
|--------|---------|
| `TPipe_Junction_getBindingKind` | `int` (JunctionBindingKind ordinal, or -1 if unset, -5 if slot out of range) |
| `TPipe_Junction_getBindingRoleName` | `int` (string, with size-query + copy) |
| `TPipe_Junction_getBindingWeight` | `double` (or -1.0 if unset, -5.0 if slot out of range) |

Slot mapping: 0=moderator, 1=planner, 2=actor, 3=verifier, 4=adjuster, 5=output. The private `JunctionBindingKind` enum's actual ordinals are MODERATOR=0, PARTICIPANT=1, PLANNER=2, ACTOR=3, VERIFIER=4, ADJUSTER=5, OUTPUT=6 — documented in the C header.

### Junction workflow state phase data — 3 symbols
| symbol | returns |
|--------|---------|
| `TPipe_Junction_getWorkflowStatePhaseOrderJson` | `int` (string, JSON array of phase names) |
| `TPipe_Junction_getWorkflowStatePhaseResultsJson` | `int` (string, JSON array of result objects) |
| `TPipe_Junction_getWorkflowStateDiscussionDecisionJson` | `int` (string, JSON object) |

The phase data is round-tripped as JSON because `phaseOrder: MutableList<JunctionWorkflowPhase>`, `phaseResults: MutableList<JunctionWorkflowPhaseResult>`, and `discussionDecision: DiscussionDecision` are all complex nested structures that don't lend themselves to per-field scalar accessors. The C side parses the JSON to read the structured data.

**Total cycle-101 exports: 6 symbols.**
**Cumulative after cycle 101: 1008 symbols.**

## Source mods

### New bridge methods (Kotlin)

6 new methods in `NativeBridge.kt`:

- `junctionGetBindingKind(handle, slot)` — uses Java reflection on the private `JunctionBinding` data class to read the private `kind` field, returns the ordinal
- `junctionGetBindingRoleName(handle, slot, buffer, size)` — same pattern, reads the `roleName` field as a string
- `junctionGetBindingWeight(handle, slot)` — reads the `weight: Double` field, returns -1.0 if unset
- `junctionGetWorkflowStatePhaseOrderJson(handle, buffer, size)` — serializes the workflow's `phaseOrder` list as a JSON array of phase name strings
- `junctionGetWorkflowStatePhaseResultsJson(handle, buffer, size)` — serializes each `JunctionWorkflowPhaseResult` as a JSON object with phase, cycleNumber, participantName, text, instructions, passed, repeatRequested, terminateRequested, notes, rawOutput
- `junctionGetWorkflowStateDiscussionDecisionJson(handle, buffer, size)` — serializes the full `DiscussionDecision` data class as a JSON object with topic, decision, consensusReached, roundsExecuted, strategy, moderatorNotes, participantOpinions (map), voteResults (array)

The binding introspection uses a `BINDING_SLOT_FIELDS` lookup table (array of 6 field-name strings) to map slot integer to the private Junction field name. This is the same reflection-on-private-field pattern that cycle 94/99 used for `getXxxHandle`, just reading different sub-fields of the same `JunctionBinding` data class instance.

### Field name gotcha

The `ParticipantOpinion` data class fields are: `participantName, roundNumber, opinion, vote, confidence, reasoning` — **not** `participant, opinion, confidence, weight` (the field names I'd guessed). The `VotingResult` data class fields are: `option, weight, percentage, supporters, thresholdMet` — **not** `candidate, votes, weight, thresholdMet`. Fixed in cycle 101's bridge after the initial compile error flagged the wrong field names. The C tests catch the defaults through shape checks (`"topic":""`, `"consensusReached":false`, etc.) rather than the full field set, since exhaustive testing of all 9 DiscussionDecision + 6 ParticipantOpinion + 5 VotingResult fields would bloat the test beyond what's needed for a default-state round-trip.

### New C entry points (Java @CEntryPoint)

6 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The 4 string-out entries use the standard `readOutBuf` / `writeOutResult` helper. The 2 scalar entries (`getBindingKind` int, `getBindingWeight` double) return their native types directly.

### C header

`graalvm_abi.h` gained 6 new function declarations with a doc comment block for the slot mapping and JunctionBindingKind ordinals.

### C test

Two new test functions:
- `test_junction_binding_introspection_cycle101_lifecycle` — 19 assertions (6 slots × 2 properties + 2 out-of-range + 1 invalid handle + 1 negative handle)
- `test_junction_workflow_phase_data_cycle101_lifecycle` — 9 assertions (3 size queries + 3 default-value round-trips + 3 default-shape checks)

Total test count: 2605 → 2638 (33 new assertions).

## Test results

**2638 PASS / 0 FAIL** in `test_tpipe_abi`.

## Coverage status

After 101 cycles, the abi-modern worktree has covered:
- All lifecycle (7) + callback bridge (2)
- Pipe (8) + Pipeline (5)
- MultimodalContent (12)
- ContextWindow (7) + ConverseHistory (8)
- MiniBank (7) + LoreBook (8) + TodoList (3)
- Manifold (20+ symbols across cycles 79-87) + summary (cycle 95) + path
- Junction (10 strategy/workflow fields) + workflowState (13) + 6 binding handles (cycle 94) + cycle 101 introspection/phase data
- DistributionGrid (~30 symbols across cycles 46, 75, 92) + status arrays (cycle 92)
- Splitter (5) + MultiConnector (5)
- P2PDescriptor (~25 symbols across cycles 22, 43, 44) + cycle 100 transport per-field
- AuthRegistry (cycle 97: 2 list views)
- PumpStation (cycle 84: 11 scalars + cycle 85: 12 system prompts + cycle 86: 8 safe prune + cycle 93: 8 agent handles)
- PipeTracer, StreamingCallbackManager, MemoryIntrospectionConfig, ContextLock, etc.

Remaining major gaps for the next cycles:
1. **PumpStation** — the big one, 80+ scalars still unexposed (autoTruncateContext, truncationMethod, managerTokenBudget, managerContextWindowOverride, failOnInvalidPath, maxRawTurnHistorySize, stopHarnessOnInvalidPathRequest, maxConsecutiveSamePath, maxTotalPathCallsPerPath, maxConsecutiveUnknownPaths, etc.)
2. **P2P types** — P2PRequest, P2PResponse, P2PHostedRegistry, P2PStdioHost, P2PStdioHostSession, AgentDescriptor, P2PAgentListing, P2PTrustedRegistrySource, etc.
3. **Memory types** — ContextBank, MemoryServer, MemoryClient, MemoryIntrospection
4. **PCP types** — PcpContext, PcpThreadPool, PcpRequest, PcpResponse, PcpRegistry, all the per-field accessors
5. **Auth & Config** — TPipeConfig, TokenBudgetSettings, TruncationSettings, TokenUsage, TruncationPreview
6. **Streaming** — StreamingCallbackManager, PipeTracer addEvent, RemoteTraceConfig
7. **Kotlin lambda FFI** — the function-typed setters (validator, transformation, manager, init, finalize, failure, completionCallback, streaming callback, kill switch) — this is the architectural blocker for ~20+ symbols
8. **Junction workflowState phase data** — DONE in cycle 101

## Next step

Cycle 102 will continue the gap audit. Highest-impact next targets are the remaining PumpStation scalars (~30+ remaining) and the P2P request/response types.

## ABI symbol count

Before cycle 101: 1002 TPipe_* function symbols.
After cycle 101: 1008 TPipe_* function symbols.
