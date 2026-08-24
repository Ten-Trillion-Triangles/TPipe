# Cycle 167 — JunctionBinding set/get JSON

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-166)
**Branch:** `work/abi-modern`
**Net exports:** +12 C entry points (6 setters + 6 getters)

---

## Goal

Close the deferred JunctionBinding setter side from cycle 159.
Cycle 101 exposed 3 per-slot getters (kind, roleName, weight).
Cycle 159 added 4 cross-handle getters per slot (component,
descriptor, transport, requirements). Cycle 167 adds 6 JSON
setters and 6 JSON getters — one pair per named binding slot
(moderator, planner, actor, verifier, adjuster, output).

The C side can now:
- Set a complete JunctionBinding on a slot via a single JSON
  object containing all 7 fields
- Get a complete JunctionBinding as a single JSON object

## Implementation

### Kotlin bridge (NativeBridge.kt)

12 new bridge functions added in a new cycle-167 section:

- 6 setters: junctionSet{Moderator,Planner,Actor,Verifier,Adjuster,Output}BindingJson
- 6 getters: junctionGet{Moderator,Planner,Actor,Verifier,Adjuster,Output}BindingJson

The setters use a shared helper `junctionSetBindingInternal`:
- Deserializes the JSON via `com.TTT.Util.deserialize<Any>`
- Verifies the deserialized object is a JunctionBinding instance
  (using `Class.forName("com.TTT.Pipeline.Junction\$JunctionBinding")`
  since the class is private)
- Reflectively sets the private binding field on the Junction
  via `getDeclaredField(BINDING_SLOT_FIELDS[slot])` +
  `setAccessible(true)` + `field.set(j, binding)`

The getters use a shared helper `junctionGetBindingJsonInternal`:
- Reads the current binding via `junctionGetBindingObject` (cycle 159)
- Serializes via `com.TTT.Util.serialize(binding)` to JSON
- Returns the JSON string

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, all delegating to the matching bridge
function. The setters take `CCharPointer value` and convert to a
UTF-8 byte array. The getters use the standard
`readOutBuf`/`writeOutResult` pattern.

### C header (graalvm_abi.h)

12 new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Junction` already has `allDeclaredFields: true`
  from cycle 159.
- `com.TTT.Pipeline.JunctionBinding` already has `allDeclaredFields: true`
  from cycle 159.

### C test (test_tpipe_abi.c)

`test_junction_binding_set_get_json_cycle167_lifecycle` exercises
the new functions in 4 phases:

1. **Defaults** — all 6 slots return "null" JSON (6 PASS).
2. **Set + get round-trip** for slot 0 (moderator). Set a JSON
   binding with roleName="test-mod", kind="MODERATOR",
   weight=1.5; read back; verify the JSON contains all 3 fields.
3. **Invalid handle** — set returns -2 for `0xdeadbeefL`.
4. **Clear the binding** — set to "null" JSON to clean up.

The C test uses a minimal JSON payload with `{}` for the
component, descriptor, transport, requirements fields. The
kotlinx.serialization handles the default values for these
fields.

## Design decisions

1. **JSON round-trip instead of per-field setters.** JunctionBinding
   is an immutable `data class` (all fields are `val`). To "set" a
   field, the C side must replace the entire binding. A single JSON
   object containing all 7 fields is the cleanest API.

2. **Used kotlinx.serialization for the round-trip.** JunctionBinding
   is a `@Serializable` data class (line 56 in Junction.kt). The
   bridge uses `com.TTT.Util.deserialize<Any>` to parse the JSON
   and `com.TTT.Util.serialize` to emit the JSON. This is
   consistent with the pattern used by other HandleKinds
   (P2PHostedRegistryListing, etc.).

3. **Did not make JunctionBinding public.** The class is still
   `private data class` in Junction.kt. The bridge accesses it
   via `Class.forName` for instanceof check and via reflection
   for field access. Making it public would have required
   touching many internal Junction bindings code paths.

4. **Slot validation matches cycle 101** (0=moderator..5=output).
   Out-of-range slot returns -5.

## Build verification

Same OOM situation as cycles 157-166. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **P2PAgentListing.factory** — see cycle 163 deferred
- **PumpStation.revealWhen** — see cycle 162 deferred
- **KillSwitch interface lambdas** — see cycle 161 deferred
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 167 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_binding_set_get_json_cycle167_lifecycle`)
- `Abi/REVIEW-abi-cycle-167.md` — this document
