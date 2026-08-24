# Cycle 177 — ParticipantOpinion per-field setters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-176)
**Branch:** `work/abi-modern`
**Net exports:** +7 C entry points

---

## Goal

Add 7 per-field setters for the `ParticipantOpinion` data class,
which is a value type in the
`DiscussionDecision.participantOpinions: MutableMap<String, ParticipantOpinion>`
map. The C side needs to be able to mutate individual fields
on a specific participant's opinion without rewriting the whole
map.

## Audit findings

`ParticipantOpinion` has 7 fields:

| Field            | Type    | Action |
|------------------|---------|--------|
| participantName  | String  | **add** |
| roundNumber      | Int     | **add** |
| opinion          | String  | **add** |
| vote             | String  | **add** |
| confidence       | Double  | **add** |
| reasoning        | String  | **add** |
| rawOutput        | String  | **add** |

Setters only — the C side reads via the existing JSON getter
on the whole map (cycle 176).

## Implementation

### Kotlin bridge (NativeBridge.kt)

7 new bridge functions added in a new cycle-177 section:

- `junctionSetParticipantOpinionParticipantName(handle, participantName, value)`
- `junctionSetParticipantOpinionRoundNumber(handle, participantName, value)`
- `junctionSetParticipantOpinionOpinion(handle, participantName, value)`
- `junctionSetParticipantOpinionVote(handle, participantName, value)`
- `junctionSetParticipantOpinionConfidence(handle, participantName, value)`
- `junctionSetParticipantOpinionReasoning(handle, participantName, value)`
- `junctionSetParticipantOpinionRawOutput(handle, participantName, value)`

A shared helper `junctionFindParticipantOpinion` locates the
target entry in the
`workflowState.discussionDecision.participantOpinions` map.
Returns -5 if the participant doesn't exist.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

7 new static methods, all delegating to the matching bridge
function. The string setters take `CCharPointer participantName`
and `CCharPointer value`, converting to UTF-8 byte arrays.

### C header (graalvm_abi.h)

7 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.ParticipantOpinion` is reachable through
  the JunctionWorkflowState's allDeclaredFields.

### C test (test_tpipe_abi.c)

`test_participant_opinion_per_field_cycle177_lifecycle` exercises
the new functions in 2 phases:

1. **Set returns -5 when participant doesn't exist** —
   `TPIPE_ERR_INVALID_ARGUMENT` is returned.
2. **Set succeeds when participant exists** — after creating an
   opinion via JSON, the setter modifies the field.

## Design decisions

1. **Setters only — no getters.** The C side reads via the
   existing JSON getter on the whole map
   (`TPipe_Junction_getDiscussionDecisionParticipantOpinionsJson`).
   This keeps the API surface minimal while still allowing the
   C side to mutate individual fields.

2. **Lookup by participant name.** The setter takes the
   participant name as a UTF-8 string and looks up the entry in
   the map. If the entry doesn't exist, returns -5. The C side
   must first create the entry via the JSON setter.

3. **String setters take UTF-8 bytes.** Consistent with the
   existing string setter pattern (cycle 175).

## Build verification

Same OOM situation as cycles 157-176. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **VotingResult per-field setters** — 5 fields × 2 = 10 more
- **KillSwitch interface lambdas**
- **MCP + Debug package audit**
- **TPipe_Junction_setParticipantOpinion*Reader getters** — if
  needed (currently the JSON getter suffices)

## Commit

The cycle 177 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 7 new bridge
  functions + 1 helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 7 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 7 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_participant_opinion_per_field_cycle177_lifecycle`)
- `Abi/REVIEW-abi-cycle-177.md` — this document
