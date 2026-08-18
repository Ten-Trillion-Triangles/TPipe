# Cycle 22 — PipeError + P2PInterface accessors

## Scope

Cycle 22 ships the P2PInterface state accessors on Pipe plus the
lastError message accessor:

1. **`com.TTT.P2P.P2PInterface`** — Pipe implements this interface. The
   three private state fields (p2pDescriptor, p2pTransport,
   p2pRequirements) are exposed via JSON round-trip.
2. **`com.TTT.Pipe.PipeError`** — the @Transient field `lastError`
   on Pipe is exposed as a message string.
3. **`com.TTT.P2P.P2PRequirements`** — added the missing
   `@Serializable` annotation so the C ABI's JSON round-trip works.

The `P2P_INTERFACE` handle kind that was on the cycle plan is
deferred. All P2PInterface methods on Pipe are reachable through
the existing `PIPE` handle; a separate `P2P_INTERFACE` kind would
only be useful for cases where the C side holds a non-Pipe reference
to a P2PInterface, which doesn't currently happen.

## Symbols added (7)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_Pipe_getP2pDescriptionJson`                  | Read the P2P descriptor as JSON               |
| 2  | `TPipe_Pipe_setP2pDescriptionJson`                  | Write the P2P descriptor from JSON            |
| 3  | `TPipe_Pipe_getP2pTransportJson`                    | Read the P2P transport as JSON                |
| 4  | `TPipe_Pipe_setP2pTransportJson`                    | Write the P2P transport from JSON             |
| 5  | `TPipe_Pipe_getP2pRequirementsJson`                 | Read the P2P requirements as JSON             |
| 6  | `TPipe_Pipe_setP2pRequirementsJson`                 | Write the P2P requirements from JSON          |
| 7  | `TPipe_Pipe_getLastErrorMessage`                    | Read the most recent error message (or -2 if none) |

## Design decisions

### P2PInterface state exchanged as JSON

`P2PDescriptor`, `P2PTransport`, and `P2PRequirements` are all
serializable data classes (cycle 22 adds `@Serializable` to
`P2PRequirements` since it was missing). The C ABI exchanges them
as JSON via `com.TTT.Util.serialize` / `deserialize`. The fields
on Pipe are `private`, so the bridge reflects on the base class
to find them.

### `P2PRequirements` was missing `@Serializable`

`P2PDescriptor` has `@Serializable` but `P2PRequirements` did
not. The C ABI's `setP2pRequirementsJson` call returned -5
(INVALID_ARGUMENT) on the first run because `Util.deserialize`
returned null for a non-serializable class. Cycle 22 adds the
annotation. This is the only source-side change beyond the
bridge / Java wrapper / C header / C tests.

### `getLastErrorMessage` returns the message, not the full PipeError

`Pipe.lastError: PipeError?` is `@Transient` so it cannot be
JSON-serialized. The bridge reflects on the field, reads the
`message` property of the `PipeError` instance (which falls back
to "Unknown error" if the exception has no message), and returns
the string. If `lastError` is null (no error has happened), the
bridge returns -2 (INVALID_HANDLE) so the C side can distinguish
"no error" from "error with empty message".

### Reflect on the Pipe base class for inherited fields

The P2P state fields are `private` on `Pipe` and the C ABI gets
a `DummyPipe` subclass instance. The bridge uses
`com.TTT.Pipe.Pipe::class.java.getDeclaredField("name")` to
look up the field on the base class directly, then reads/writes
it from/to the subclass instance. Same pattern as cycle 21.

## Source modifications

- `src/main/kotlin/P2P/P2PRequirements.kt` — added `@Serializable`
  annotation (4 lines including comment).
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 7 new bridge
  methods.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 7 matching
  `@CEntryPoint` declarations.
- `test/native/c/graalvm_abi.h` — 7 new function declarations.
- `test/native/c/test_tpipe_abi.c` — new
  `test_pipe_p2p_interface_lifecycle` function.

## Test results

643/643 PASS. The cycle 22 tests add 19 new assertions:

- **P2PInterface (19):** default descriptor returns INVALID_HANDLE
  (null), set+get descriptor round-trip, set+get transport
  round-trip, set+get requirements round-trip, default
  lastErrorMessage returns INVALID_HANDLE (null), three
  malformed-JSON checks for INVALID_ARGUMENT, pipe release,
  shutdown.

## Deferred to future cycles

- **`P2P_INTERFACE` handle kind** — useful only for the case
  where the C side holds a non-Pipe reference to a P2PInterface.
  All current handle kinds (PIPE, MANIFOLD, JUNCTION,
  DISTRIBUTION_GRID, etc.) already implement P2PInterface, so
  the C side reaches those methods through the typed handle.
- **Container-level P2PInterface accessors** — Manifold,
  Junction, DistributionGrid, PumpStation each have their own
  p2pDescriptor / p2pTransport / p2pRequirements. Cycle 23 can
  ship these as `TPipe_<Container>_getP2pDescriptionJson` etc.
- **`addWorker` / `addParticipant` / `setRouter` / `setWorker`**
  — the P2PInterface methods that take a `P2PInterface` parameter.
  These need a `P2P_INTERFACE` handle kind (or a generic way to
  wrap any P2PInterface as a handle). Defer to cycle 23 alongside
  the new handle kind.
- **`PipeError` JSON serialization** — currently we only expose
  the `message` field. The full `PipeError` data class has
  `eventType`, `phase`, `pipeName`, `pipeId`, `timestamp` that the
  C side might want. Cycle 23+ can add `getLastErrorJson` that
  returns these fields as a JSON object.
- **`TPipe_Pipe_clearLastError`** — once `lastError` is read, the
  C side has no way to clear it. Trivial to add in cycle 23.
