# Cycle 178 — VotingResult per-field setters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-177)
**Branch:** `work/abi-modern`
**Net exports:** +5 C entry points

---

## Goal

Add 5 per-field setters for the `VotingResult` data class, which
is a value type in the
`DiscussionDecision.voteResults: MutableList<VotingResult>` list.

## Audit findings

`VotingResult` has 5 fields:

| Field         | Type                       | Action |
|---------------|----------------------------|--------|
| option        | String                     | **add** |
| weight        | Double                     | **add** |
| percentage    | Double                     | **add** |
| supporters    | MutableList<String>        | **add** |
| thresholdMet  | Boolean                    | **add** |

Setters only — the C side reads via the existing JSON getter
on the whole list (cycle 176).

## Implementation

### Kotlin bridge (NativeBridge.kt)

5 new bridge functions added in a new cycle-178 section:

- `junctionSetVotingResultOption(handle, index, value)`
- `junctionSetVotingResultWeight(handle, index, value)`
- `junctionSetVotingResultPercentage(handle, index, value)`
- `junctionSetVotingResultSupportersJson(handle, index, value)`
- `junctionSetVotingResultThresholdMet(handle, index, value)`

A shared helper `junctionGetVotingResults` returns the
`JunctionWorkflowState` (or null on invalid handle / disabled
feature). The setters do the index validation and return -5 if
out of range.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

5 new static methods, all delegating to the matching bridge
function. The bool setter takes int (0/1).

### C header (graalvm_abi.h)

5 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.VotingResult` is reachable through
  the JunctionWorkflowState's allDeclaredFields.

### C test (test_tpipe_abi.c)

`test_voting_result_per_field_cycle178_lifecycle` exercises the
new functions in 2 phases:

1. **Set returns -5 when index is out of range** —
   `TPIPE_ERR_INVALID_ARGUMENT` is returned.
2. **Set succeeds when index is valid** — after creating a vote
   result via JSON, the setter modifies the field at index 0.

## Design decisions

1. **Setters only — no getters.** The C side reads via the
   existing JSON getter on the whole list
   (`TPipe_Junction_getDiscussionDecisionVoteResultsJson`).

2. **Index-based lookup.** The C side provides an int index
   into the `voteResults` list. The bridge validates the index
   and returns -5 if out of range. The C side must first create
   entries via the JSON setter.

3. **Setters take native types (no JSON for primitives).** The
   int and double setters take native `int` and `double` values
   directly. The list setter (supporters) uses JSON. The string
   setter (option) takes UTF-8 bytes. Consistent with the
   existing setter patterns.

## Build verification

Same OOM situation as cycles 157-177. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **KillSwitch interface lambdas**
- **MCP + Debug package audit**
- **More Manifold / Pipe / Splitter private fields**

## Commit

The cycle 178 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 5 new bridge
  functions + 1 helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 5 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_voting_result_per_field_cycle178_lifecycle`)
- `Abi/REVIEW-abi-cycle-178.md` — this document
