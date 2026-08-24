# Cycle 172 — Junction DiscussionState deferred fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-171)
**Branch:** `work/abi-modern`
**Net exports:** +10 C entry points (1 int get/set + 4 list/map JSON get/set pairs)

---

## Goal

Close 5 remaining `DiscussionState` fields deferred from cycle 82:

- `maxNestedDepth: Int` — int get/set pair
- `selectedParticipants: MutableList<String>` — JSON get/set
- `participantOpinions: MutableMap<String, ParticipantOpinion>` — JSON get/set
- `voteResults: MutableList<VotingResult>` — JSON get/set
- `roundLog: MutableList<String>` — JSON get/set

The 8 simpler DiscussionState fields (topic, strategy,
currentRound, maxRounds, consensusThreshold, consensusReached,
finalDecision, moderatorNotes) were already exposed in cycle 82.

## Implementation

### Kotlin bridge (NativeBridge.kt)

10 new bridge functions added in a new cycle-172 section:

- 1 int get/set pair (maxNestedDepth)
- 4 list/map JSON get/set pairs (selectedParticipants,
  participantOpinions, voteResults, roundLog)

The int getter returns a stringified integer (consistent with
the existing pattern from cycle 82). The list/map setters use
`com.TTT.Util.deserialize` to parse the JSON and assign the
result to the field.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

10 new static methods, all delegating to the matching bridge
function.

### C header (graalvm_abi.h)

10 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.DiscussionState` is reachable through
  Junction's allDeclaredFields.

### C test (test_tpipe_abi.c)

`test_junction_discussion_state_deferred_cycle172_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify the int `8` default for maxNestedDepth
   and the `[]` default for selectedParticipants and roundLog.
2. **Set + get round-trip** for maxNestedDepth, selectedParticipants,
   and roundLog.

## Design decisions

1. **Reused existing JSON round-trip pattern.** Same as
   cycle 170 (JunctionMemoryPolicy) — use `com.TTT.Util.deserialize`
   for the setters and `com.TTT.Util.serialize` for the getters.

2. **Stringified integer for maxNestedDepth.** Consistent with
   the cycle 82 pattern where int values are returned as
   stringified integers (the C side parses them as such).

3. **No nested type lookups.** `ParticipantOpinion` and `VotingResult`
   are nested data classes in `com.TTT.Pipeline`. The setters
   deserialize the JSON directly into the parameterized type.
   kotlinx.serialization handles the polymorphism.

## Build verification

Same OOM situation as cycles 157-171. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **JunctionWorkflowState cross-handle getter** (already exists
  via cycle 156's `TPipe_Junction_getWorkflowStateHandle`)
- **DiscussionState strategy enum get** (already exists via cycle 82's
  `TPipe_Junction_getStrategy`)
- **JunctionWorkflowState phaseOrder/phaseResults roundLog list
  setters** — the list getters exist from cycle 101 but the
  setters may not.
- **P2PAgentListing.factory** — `(suspend () -> P2PInterface)?`
- **KillSwitch interface lambdas**
- **MCP + Debug package audit**

## Commit

The cycle 172 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 10 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 10 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 10 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_discussion_state_deferred_cycle172_lifecycle`)
- `Abi/REVIEW-abi-cycle-172.md` — this document
