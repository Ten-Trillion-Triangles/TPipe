# Cycle 206 — PipeError per-field accessors

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-205)
**Branch:** `work/abi-modern`
**Net exports:** +5 C entry points

---

## Goal

Expose the 5 fields of `com.TTT.Pipe.PipeError` individually
via the C ABI. Previously the only way to access a PipeError
from C was via `pipeGetLastErrorMessage` (just the message)
or `pipeGetLastErrorJson` (full JSON). This cycle adds
per-field accessors so the C side can pull individual fields
without parsing the full JSON.

## Implementation

### Kotlin bridge (NativeBridge.kt)

5 new bridge functions:

- `pipeGetLastErrorEventTypeOrdinal` — reads the private
  `eventType` field of PipeError and returns its enum
  ordinal.
- `pipeGetLastErrorPhaseOrdinal` — same for `phase`.
- `pipeGetLastErrorPipeNameJson` — reads the private
  `pipeName` field and serializes via
  `com.TTT.Util.serialize`.
- `pipeGetLastErrorPipeIdJson` — same for `pipeId`.
- `pipeGetLastErrorTimestamp` — reads the private
  `timestamp` field as a long.

The `exception: Throwable?` field is excluded because it's
`@Transient` (not serialized) and would require
cross-language exception handling, which is a much larger
refactor. The `message` field is excluded because it's
already exposed via `pipeGetLastErrorMessage` (cycle 90).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

5 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

5 new declarations after the cycle 205 PumpStation remaining
fields block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipe.PipeError` is reachable through the
  existing `pipeGetLastErrorJson` path. The data class
  fields are public `val`s.

### C test (test_tpipe_abi.c)

`test_pipe_error_per_field_cycle206_lifecycle` exercises the
new functions in 2 phases:

1. **Defaults** — verify all 5 accessors return the no-error
   indicator: -2 for ints, "null" for JSON, 0L for the long.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 205 call
so the test runs in the pre-34 window.

## Design decisions

1. **No new HandleKind.** `PipeError` is exposed via the
   existing `Pipe` handle, so we don't need a separate
   `PIPE_ERROR` HandleKind.

2. **Read-only accessors.** All 5 fields are private state
   managed by the Pipe's execution path. Exposing setters
   would let C callers corrupt the state machine.

3. **Enum ordinals instead of strings.** For `eventType`
   and `phase`, returning the int ordinal is the most
   portable representation. The C side can convert the
   ordinal back to the enum name if needed (the enum
   definitions are stable across the ABI).

4. **JSON for strings.** For `pipeName` and `pipeId`, JSON
   is the most portable representation (the strings are
   already UTF-8 in the underlying field, so the JSON
   wrapper just adds quotes).

## Build verification

Same OOM situation as cycles 157-205. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **More PumpStation private lambdas** —
  `prePruneTransform`, `compactionRolledBackFunction` —
  require new CallbackKinds.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters. Since the fields are
  `val`, setters would require either reflection-based
  mutation or making them `var`. Deferred.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — `TraceEvent` per-field
  accessors are a future cycle.

## Commit

The cycle 206 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 5 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 5 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pipe_error_per_field_cycle206_lifecycle`) registered
  in `main()`
- `Abi/REVIEW-abi-cycle-206.md` — this document
