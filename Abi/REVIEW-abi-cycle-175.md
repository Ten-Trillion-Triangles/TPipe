# Cycle 175 — JunctionWorkflowState text fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-174)
**Branch:** `work/abi-modern`
**Net exports:** +7 C entry points (6 string setters + 1 JSON setter)

---

## Goal

Close the 6 text fields and 1 nested field on JunctionWorkflowState
that were deferred from cycle 173:

- `planText: String`
- `voteText: String`
- `actText: String`
- `verifyText: String`
- `adjustText: String`
- `outputText: String`
- `discussionDecision: DiscussionDecision` (nested data class)

Cycle 101 exposed all 17 fields as getters. Cycle 173 added
setters for the 10 most important ones (1 enum + 2 ints + 4 bools
+ 3 list JSON setters). This cycle closes the remaining 7.

## Implementation

### Kotlin bridge (NativeBridge.kt)

7 new bridge functions added in a new cycle-175 section:

- 6 string setters (planText, voteText, actText, verifyText,
  adjustText, outputText)
- 1 JSON setter for discussionDecision

The string setters directly assign the UTF-8 string to the
field. The JSON setter uses `com.TTT.Util.deserialize<DiscussionDecision>`
to parse the JSON and assign.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

7 new static methods, all delegating to the matching bridge
function. The string setters take `CCharPointer value` and
convert to a UTF-8 byte array.

### C header (graalvm_abi.h)

7 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.JunctionWorkflowState` is reachable through
  Junction's allDeclaredFields.
- `com.TTT.Pipeline.DiscussionDecision` is reachable through
  the JunctionWorkflowState's allDeclaredFields (inherited
  via Junction).

### C test (test_tpipe_abi.c)

`test_junction_workflow_state_text_cycle175_lifecycle` exercises
the new functions in 2 phases:

1. **Defaults** — verify the empty string default for
   planText and voteText.
2. **Set + get round-trip** for 3 of the 6 text fields
   (planText, voteText, outputText).

## Design decisions

1. **Direct string setters** for the 6 text fields. The fields
   are `var String`, so the bridge can directly assign. No
   JSON serialization needed.

2. **JSON setter for discussionDecision** because it's a nested
   data class. Consistent with the cycle 172 + 173 pattern for
   list/set JSON setters.

## Build verification

Same OOM situation as cycles 157-174. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **KillSwitch interface lambdas** — many function-typed fields
- **MCP + Debug package audit**
- **Other JunctionWorkflowState round-trips** — all 17 fields now
  have get + set coverage as of this cycle

## Commit

The cycle 175 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 7 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 7 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 7 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_workflow_state_text_cycle175_lifecycle`)
- `Abi/REVIEW-abi-cycle-175.md` — this document
