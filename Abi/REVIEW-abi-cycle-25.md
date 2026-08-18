# Cycle 25 — Per-handle P2PInterface accessors

## Scope

Cycle 22 shipped the P2PInterface state accessors (`p2pDescriptor`,
`p2pTransport`, `p2pRequirements`) on Pipe. Three other
container types also implement P2PInterface and have the same
state fields: **Manifold**, **Junction**, **DistributionGrid**.
Cycle 25 ships the same JSON round-trip on all three (18
symbols total).

PumpStation also implements P2PInterface but does not store any
P2PInterface state of its own (it inherits the default no-op
implementations from the interface). It has no P2PInterface
state to expose.

## Symbols added (18)

### Manifold (6 symbols)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_Manifold_getP2pDescriptionJson`              | Read the P2P descriptor as JSON               |
| 2  | `TPipe_Manifold_setP2pDescriptionJson`              | Write the P2P descriptor from JSON            |
| 3  | `TPipe_Manifold_getP2pTransportJson`                | Read the P2P transport as JSON                |
| 4  | `TPipe_Manifold_setP2pTransportJson`                | Write the P2P transport from JSON             |
| 5  | `TPipe_Manifold_getP2pRequirementsJson`             | Read the P2P requirements as JSON             |
| 6  | `TPipe_Manifold_setP2pRequirementsJson`             | Write the P2P requirements from JSON          |

### Junction (6 symbols)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 7  | `TPipe_Junction_getP2pDescriptionJson`               | Read the P2P descriptor as JSON               |
| 8  | `TPipe_Junction_setP2pDescriptionJson`               | Write the P2P descriptor from JSON            |
| 9  | `TPipe_Junction_getP2pTransportJson`                 | Read the P2P transport as JSON                |
| 10 | `TPipe_Junction_setP2pTransportJson`                 | Write the P2P transport from JSON             |
| 11 | `TPipe_Junction_getP2pRequirementsJson`              | Read the P2P requirements as JSON             |
| 12 | `TPipe_Junction_setP2pRequirementsJson`              | Write the P2P requirements from JSON          |

### DistributionGrid (6 symbols)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 13 | `TPipe_DistributionGrid_getP2pDescriptionJson`      | Read the P2P descriptor as JSON               |
| 14 | `TPipe_DistributionGrid_setP2pDescriptionJson`      | Write the P2P descriptor from JSON            |
| 15 | `TPipe_DistributionGrid_getP2pTransportJson`        | Read the P2P transport as JSON                |
| 16 | `TPipe_DistributionGrid_setP2pTransportJson`        | Write the P2P transport from JSON             |
| 17 | `TPipe_DistributionGrid_getP2pRequirementsJson`     | Read the P2P requirements as JSON             |
| 18 | `TPipe_DistributionGrid_setP2pRequirementsJson`     | Write the P2P requirements from JSON          |

## Design decisions

### Same JSON round-trip pattern as cycle 22

The `p2pDescriptor`, `p2pTransport`, `p2pRequirements` fields
are `private` on each of the three container types (same as
Pipe). The bridge reflects on the container's class to find
the field, reads it for the getter, and writes it for the
setter. P2PRequirements gained `@Serializable` in cycle 22 so
the JSON round-trip works for all three.

### No `P2P_INTERFACE` handle kind

Cycle 22's review noted that a separate `P2P_INTERFACE` handle
kind was deferred. The per-handle accessors in cycle 25 make
this even less necessary: every P2PInterface implementation
(Pipe, Manifold, Junction, DistributionGrid) now has a typed
C ABI surface reachable through its specific handle kind.
The `P2P_INTERFACE` kind would only be needed for the case
where the C side holds a reference to a P2PInterface whose
concrete type is not known. That case doesn't currently
happen in the public TPipe surface, so the kind stays deferred.

## Source modifications

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 18 new bridge
  methods (6 per container × 3 containers).
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 18
  matching `@CEntryPoint` declarations.
- `test/native/c/graalvm_abi.h` — 18 new function declarations.
- `test/native/c/test_tpipe_abi.c` — new
  `test_container_p2p_interface_lifecycle` function.

## Test results

643/643 PASS (3 consecutive runs). The cycle 25 tests add 22
new assertions:

- **Manifold (7):** default descriptor returns INVALID_HANDLE,
  set+get descriptor round-trip, set+get transport round-trip,
  set+get requirements round-trip, Manifold release.
- **Junction (7):** same 7 assertions.
- **DistributionGrid (8):** same 7 assertions + malformed JSON
  returns INVALID_ARGUMENT, DistributionGrid release.

## Deferred to future cycles

- **PumpStation P2PInterface** — no P2P state fields of its own.
  Defer indefinitely.
- **PathObject P2PInterface** — PathObject is a class that
  implements P2PInterface. It would need a `PATH_OBJECT` handle
  kind, which is on the cycle 22 deferred list.
- **Container P2P_RECURSIVE methods** — `setTokenBudgetRecursive`,
  `setPipeSettingsRecursively`, `propagateStreamingCallback`, etc.
  are P2PInterface methods on the containers. They take typed
  parameters (TokenBudgetSettings, PipeSettings) that the C ABI
  can already construct. Cycle 26+ can land these.
- **`addWorker` / `addParticipant` / `setRouter` / `setWorker`** —
  the P2PInterface methods that take a `P2PInterface` parameter.
  The host would need to construct a `P2PInterface` instance
  from a C handle. Cycle 26+ can land these once a
  `P2P_INTERFACE` handle kind exists.
