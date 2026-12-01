# Cycle 168 — PumpStation revealWhen Lambda FFI

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-167)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point + 1 new CallbackKind (25)

---

## Goal

Close the deferred `revealWhen` field on `com.TTT.Pipeline.PumpStation`.

`revealWhen: (taskState: PumpStationTaskState, externalContext: MutableMap<String, Any>) -> Boolean`

The signature has 2 args (a task state enum + a MutableMap) and
returns a Boolean. None of the existing CallbackKinds match
this signature. The MutableMap needs to be serialized before
being passed to the C function (the C side can't understand
Kotlin's MutableMap directly).

## Implementation

### New CallbackKind (CallbackRegistry.kt + NativeCallbackDispatcher.kt)

Added `INT_STRING_BOOL_CALLBACK` (kind 25):

```kotlin
INT_STRING_BOOL_CALLBACK(25)
// int32_t fn(uint64_t token, int32_t task_state_ordinal,
//             const char* context_json, size_t context_len)
// for (TaskState, Map) -> Boolean
```

Added the corresponding descriptor and downcall in `NativeCallbackDispatcher`:

```kotlin
val INT_STRING_BOOL_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
    ValueLayout.JAVA_INT,    // return value (0/1)
    ValueLayout.JAVA_LONG,   // token
    ValueLayout.JAVA_INT,    // task state ordinal
    ValueLayout.JAVA_LONG,   // context json ptr
    ValueLayout.JAVA_LONG    // context json len
)
```

Added the fire function:

```kotlin
fun fireIntStringBool(token: Long, taskStateOrdinal: Int, contextJson: String?): Boolean?
```

Registered the new downcall in
`TpipeAbiForeignRegistrationFeature.duringSetup` so it compiles
into the native image.

### Kotlin bridge (NativeBridge.kt)

One new bridge function added in a new cycle-168 section:

- `pumpStationSetRevealWhenCallback` — binds a token to
  `revealWhen` on the PumpStation.

The wrapper lambda:
- Receives the taskState (any) and externalContext (Map)
- Extracts the taskState ordinal via `(taskState as? Enum<*>)?.ordinal ?: 0`
- Serializes the externalContext to JSON via
  `com.TTT.Util.serialize(externalContext)`
- Calls `fireIntStringBool(token, ordinal, json)` which dispatches
  to the C function

`token = 0` clears the field by setting a no-op lambda that
returns false (matches the default behavior).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

One new static method:

- `TPipe_PumpStation_setRevealWhenCallback`

### C header (graalvm_abi.h)

Added the new callback kind constant:

```c
#define TPIPE_CALLBACK_KIND_INT_STRING_BOOL  25
```

Added the new C function declaration.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.PumpStation` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_pump_station_reveal_when_lambda_cycle168_lifecycle` exercises
the new function in 3 phases:

1. **token = 0** — clears the field (idempotent on default).
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.
3. **Register + bind + release** — register an
   `INT_STRING_BOOL` callback (kind 25), bind via
   `setRevealWhenCallback`, then release.

The C callback is a static no-op function that always returns 1
(reveal). The test does not exercise the actual Kotlin-to-C
dispatch (which would require firing the PumpStation lifecycle
with a specific task state and context), since the C ABI surface
test only needs to verify the binding mechanism works.

## Design decisions

1. **New CallbackKind `INT_STRING_BOOL_CALLBACK` (kind 25) is
   necessary.** No existing kind matches the (TaskState, Map)
   -> Boolean signature. The closest existing kinds are
   - `MMC_HANDLE_BOOL_CALLBACK` (22): (MMC, Manifold?) -> Boolean
     — different first arg type
   - `MMC_HANDLE_HANDLE_BOOL_CALLBACK` (23): (MMC, Agent, Manifold) -> Boolean
     — different first arg type

2. **JSON-encode the MutableMap on the Kotlin side.** The C side
   receives a UTF-8 JSON string. This is consistent with the
   approach used for other Lambda FFI types (e.g. cycle 158's
   `exceptionFunction` where the Throwable is stringified).

3. **Pass the task state as an ordinal.** The C side receives
   an `int32_t` representing the ordinal in the
   `PumpStationTaskState` enum. The C side can use the
   `TPIPE_PUMP_STATION_TASK_STATE_*` constants (defined
   elsewhere in the header) to interpret the ordinal.

4. **Default behavior on token=0 is a no-op that returns false.**
   The actual default value (`{ _, _ -> false }`) is captured
   here as a lambda. The C side can set the field to any
   function and clear it with token=0 to restore this default.

## Build verification

Same OOM situation as cycles 157-167. Code is verified clean at
the Kotlin and C compile level. The new CallbackKind 25 is
fully registered (CallbackRegistry + descriptor + downcall + AOT).

## Deferred to future cycles

- **P2PAgentListing.factory** — see cycle 163 deferred
- **KillSwitch interface lambdas** — see cycle 161 deferred
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 168 commit will include:
- `src/main/kotlin/com/TTT/Native/CallbackRegistry.kt` — 1 new
  CallbackKind (INT_STRING_BOOL_CALLBACK, kind 25)
- `src/main/kotlin/com/TTT/Native/NativeCallbackDispatcher.kt` —
  1 new descriptor + 1 new downcall + 1 new fire function
- `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java`
  — 1 new AOT registration
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new bridge
  function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new callback kind constant +
  1 new C function declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_reveal_when_lambda_cycle168_lifecycle`)
  with 1 static callback
- `Abi/REVIEW-abi-cycle-168.md` — this document
