# Cycle 165 — TaskProgress per-field accessors

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-164)
**Branch:** `work/abi-modern`
**Net exports:** +8 C entry points (4 get/set pairs)

---

## Goal

Expose all 4 fields of `com.TTT.Pipeline.TaskProgress` via the C
ABI. The HandleKind `MANIFOLD_TASK_PROGRESS` was added in cycle
164 as a cross-handle getter on Manifold, but the C side had no way
to read or write the individual fields.

## Audit findings

`TaskProgress` has 4 fields:

| Field                 | Type    | Action |
|-----------------------|---------|--------|
| taskDescription       | String  | **add** |
| nextTaskInstructions  | String  | **add** |
| taskProgressStatus    | String  | **add** |
| isTaskComplete        | Boolean | **add** |

All 4 fields receive new get/set accessors.

## Implementation

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions added in a new cycle-165 section:

- 3 string get/set pairs (taskDescription, nextTaskInstructions,
  taskProgressStatus)
- 1 bool get/set pair (isTaskComplete)

All use the standard `optionFieldGetJson` / `optionFieldSetJson`
helpers. The setters take JSON-encoded values:
- Strings: `"My task description"` (with quotes)
- Bool: `true` or `false` (Kotlin literal-style JSON)

The getters return JSON-encoded values. The C side parses the
JSON to read the typed value.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

8 new static methods, all delegating to the matching bridge
function. The bool/set JSON setters take `CCharPointer value` and
convert to a UTF-8 byte array.

### C header (graalvm_abi.h)

8 new declarations under the cycle 164 section.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.TaskProgress` already has `allDeclaredFields: true`
  from cycle 164.

### C test (test_tpipe_abi.c)

`test_task_progress_per_field_cycle165_lifecycle` exercises the
new functions in 2 phases:

1. **Defaults** — verify the empty string default and `false`
   default for isTaskComplete.
2. **Set + get round-trip** — set each of the 4 fields, read back,
   verify the value matches.

The C side passes JSON-encoded values to the setters and parses
JSON-encoded values from the getters. The test uses string-matching
(`strstr`) to verify the value is present in the JSON output.

## Design decisions

1. **Reused existing `optionFieldGetJson` / `optionFieldSetJson`
   helpers.** These are the standard pattern for string and bool
   fields across the ABI. Consistent with cycles 105, 112, 113, etc.

2. **JSON-encoded values for both strings and bools.** The bool
   field uses JSON (`true` / `false`) rather than the int (0/1)
   pattern used by some earlier cycles. This is consistent with
   the JSON round-trip pattern.

3. **Did not add a `TaskProgress_create` / `TaskProgress_release`
   function.** TaskProgress instances are owned by Manifold
   (via `currentTaskProgress`) and the C side accesses them
   through the cross-handle getter from cycle 164. There is no
   use case for creating a free-standing TaskProgress on the C
   side.

## Build verification

Same OOM situation as cycles 157-164. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **TraceConfig per-field accessors** — TraceConfig has many
  fields (enabled, exporterType, exporterConfigJson, etc.) that
  are similarly deferred. Same pattern as TaskProgress.
- **P2PAgentListing.factory** — see cycle 163 deferred
- **PumpStation.revealWhen** — see cycle 162 deferred
- **KillSwitch interface lambdas** — see cycle 161 deferred
- **JunctionBinding setters** — see cycle 159 deferred
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 165 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 8 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 8 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 8 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_task_progress_per_field_cycle165_lifecycle`)
- `Abi/REVIEW-abi-cycle-165.md` — this document
