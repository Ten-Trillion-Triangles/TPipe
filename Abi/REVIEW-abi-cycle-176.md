# Cycle 176 — DiscussionDecision per-field accessors

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-175)
**Branch:** `work/abi-modern`
**Net exports:** +16 C entry points (8 fields × 2 get/set)

---

## Goal

Expose all 8 fields of `com.TTT.Pipeline.DiscussionDecision`
via the C ABI. The existing
`TPipe_Junction_getWorkflowStateDiscussionDecisionJson` returns
the whole decision as JSON; per-field accessors provide
granular control for the C side.

## Audit findings

`DiscussionDecision` has 8 fields:

| Field                 | Type                                | Action |
|-----------------------|-------------------------------------|--------|
| topic                 | String                              | **add** |
| decision              | String                              | **add** |
| consensusReached      | Boolean                             | **add** |
| roundsExecuted        | Int                                 | **add** |
| strategy              | DiscussionStrategy enum             | **add** |
| moderatorNotes        | String                              | **add** |
| participantOpinions   | MutableMap<String, ParticipantOpinion> | **add** |
| voteResults           | MutableList<VotingResult>           | **add** |

All 8 fields receive new get/set accessors.

## Implementation

### Kotlin bridge (NativeBridge.kt)

16 new bridge functions added in a new cycle-176 section:

- 3 string get/set pairs (topic, decision, moderatorNotes)
- 1 bool get/set pair (consensusReached)
- 1 int get/set pair (roundsExecuted)
- 1 strategy string get + 1 strategy int ordinal set
- 1 map JSON get/set pair (participantOpinions)
- 1 list JSON get/set pair (voteResults)

All setters mutate the existing
`workflowState.discussionDecision` field on the Junction. No
new HandleKind is needed because `DiscussionDecision` is always
a child of `JunctionWorkflowState`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

16 new static methods, all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

16 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.DiscussionDecision` is reachable through
  the JunctionWorkflowState's allDeclaredFields.

### C test (test_tpipe_abi.c)

`test_discussion_decision_per_field_cycle176_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify the empty string default for topic and
   the false default for consensusReached.
2. **Set + get round-trip** for 3 of the 8 fields
   (topic, consensusReached, roundsExecuted).

## Design decisions

1. **Strategy set takes int ordinal.** The strategy is a
   DiscussionStrategy enum. The C side passes the ordinal, the
   bridge uses reflection to get the enum constant and sets the
   field. Consistent with the cycle 173 recipe pattern.

2. **Map and list setters use JSON round-trip.** The
   participantOpinions map and voteResults list are complex
   data types, so JSON serialization is the cleanest approach.

3. **All setters mutate the existing workflowState.discussionDecision.**
   No new HandleKind is needed because the decision is always
   a child of the workflow state. This is a "fake cross-handle"
   pattern — the C side uses a Junction handle but the actual
   mutation is on the workflow state child.

## Build verification

Same OOM situation as cycles 157-175. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **ParticipantOpinion per-field accessors** — 7 fields × 2 = 14
- **VotingResult per-field accessors** — 5 fields × 2 = 10
- **KillSwitch interface lambdas**
- **MCP + Debug package audit**

## Commit

The cycle 176 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 16 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 16 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 16 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_discussion_decision_per_field_cycle176_lifecycle`)
- `Abi/REVIEW-abi-cycle-176.md` — this document
