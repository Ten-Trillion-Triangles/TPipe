# Cycle 159 — Junction binding cross-handle fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-158)
**Branch:** `work/abi-modern`
**Net exports:** +4 C entry points (cross-handle getters on JunctionBinding slots)

---

## Goal

Close the 4 cross-handle fields on each JunctionBinding slot that were
deferred from cycle 101. Cycle 101 (binding introspection) exposed 3
per-slot fields (kind, roleName, weight) but left the 4 cross-handle
fields (component, descriptor, transport, requirements) unexposed.

## Audit findings

`JunctionBinding` is a `private data class` on `Junction` with 7 fields:

| Field         | Type               | Existing exposure            | Action |
|---------------|--------------------|------------------------------|--------|
| roleName      | String             | `junctionGetBindingRoleName` (101) | skip |
| component     | P2PInterface       | none                         | **add** |
| kind          | JunctionBindingKind| `junctionGetBindingKind` (101) | skip |
| weight        | Double             | `junctionGetBindingWeight` (101) | skip |
| descriptor    | P2PDescriptor      | none                         | **add** |
| transport     | P2PTransport       | none                         | **add** |
| requirements  | P2PRequirements    | none                         | **add** |

Four fields receive new per-slot cross-handle getters. The slot
convention matches cycle 101 (0=moderator..5=output).

## Implementation

### Kotlin bridge (NativeBridge.kt)

Four new bridge functions plus a shared helper:

- `junctionGetBindingComponentHandle` → PUMP_STATION (stand-in for P2PInterface)
- `junctionGetBindingDescriptorHandle` → P2P_DESCRIPTOR
- `junctionGetBindingTransportHandle` → P2P_TRANSPORT
- `junctionGetBindingRequirementsHandle` → P2P_REQUIREMENTS

The shared helper `junctionGetBindingObject(handle, slot)` encapsulates
the slot validation + reflection lookup of the 6 named binding fields
(`moderatorBinding`, `plannerBinding`, `actorBinding`, `verifierBinding`,
`adjusterBinding`, `outputBinding`). The new entry points reuse this
helper, then do a second reflective field-get on the binding object
itself to extract the desired field (`component`, `descriptor`, etc.).

For each returned object, the bridge first checks
`HandleRegistry.findByTarget(obj)` — if the object is already registered
(via a previous create/release cycle or a different cross-handle
getter), the existing handle is returned to keep identity stable. If
not, a fresh handle is allocated with the appropriate HandleKind.

The `component` field is a `P2PInterface` whose concrete type is one of
the pipeline containers (Pipeline, Manifold, Junction, Splitter,
PumpStation, Connector, MultiConnector, DistributionGrid). Per the
cycle 153/155/156 pattern, we allocate a PUMP_STATION handle pointing
to the component object as a generic stand-in. The C side can downcast
to the specific HandleKind if it knows the runtime type.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

Four new `TPipe_Junction_getBinding*Handle` static methods, all guarded
by `!TpipeAbiFeatures.PIPELINE → FEATURE_DISABLED`. Each delegates to
the matching bridge function.

### C header (graalvm_abi.h)

Four new declarations:

- `tpipe_handle_t TPipe_Junction_getBindingComponentHandle(...)`
- `tpipe_handle_t TPipe_Junction_getBindingDescriptorHandle(...)`
- `tpipe_handle_t TPipe_Junction_getBindingTransportHandle(...)`
- `tpipe_handle_t TPipe_Junction_getBindingRequirementsHandle(...)`

Each takes `(thread, handle, slot)`. Returns:
- 0 if the binding is unset
- -2 on invalid handle
- -5 on out-of-range slot
- -7 when PIPELINE feature is disabled

### AOT reflection (reachability-metadata.json)

Added one new entry:

- `com.TTT.Pipeline.JunctionBinding` (`allDeclaredFields: true`, `allDeclaredMethods: true`)

This ensures the reflective field access on the private JunctionBinding
data class compiles into the native image. Junction itself already has
`allDeclaredFields: true` from prior cycles, and the 6 named binding
slot fields are reachable through it.

### C test (test_tpipe_abi.c)

`test_junction_binding_cross_handles_cycle159_lifecycle` exercises the
new functions in three phases:

1. **Defaults** — On a fresh Junction, all 6 binding slots are unset.
   For each slot 0-5, all 4 cross-handle getters return 0 (24 PASS
   assertions).
2. **Out-of-range slot** — All 4 getters return -5 for slot 6 or -1.
3. **Invalid handle** — All 4 getters return -2 for `0xdeadbeefL`.

The C test does not exercise the "set binding then read back" round-trip
because setting a binding requires calling into Junction's
private addBinding API, which is not currently exposed as a C entry
point. The default-unset case is the main test: it proves the new
functions correctly handle the binding field lookup without
NullPointerException.

## Design decisions

1. **PUMP_STATION as P2PInterface stand-in for the `component` field.**
   Same pattern as cycles 153, 155, 156. The component field is
   `P2PInterface` whose concrete type varies (Pipeline, Manifold, etc.).
   Allocating a PUMP_STATION handle is the standard approach in the ABI.
   The C side can downcast if needed (e.g. via the existing
   `TPipe_Pipeline_setKillSwitchJson` style cast).

2. **Reused the existing BINDING_SLOT_FIELDS table from cycle 101.**
   The 6-element array is shared between the cycle 101 per-slot
   getters (kind, roleName, weight) and the cycle 159 cross-handle
   getters. No code duplication.

3. **New `junctionGetBindingObject` helper** encapsulates the common
   slot validation + reflection logic. Each new bridge function calls
   the helper, then does one additional `getDeclaredField` on the
   binding object to extract the specific field. This keeps each
   bridge function to ~10 lines.

4. **Did not add a `setBinding*` setter.** Setting a binding requires
   constructing a JunctionBinding (which is a private class) and
   calling a private Junction method. The cycle 101 deferred setters
   for the same reason. This cycle focuses on the getter side.

## Build verification

Same OOM situation as cycles 157 and 158. Code is verified clean at
the Kotlin and C compile level. The build script change from cycle 157
(`-J-Xmx4g`) is still in place.

## Deferred to future cycles

- **JunctionBinding setters** — would require making JunctionBinding
  public or adding a new `addBinding` C entry point. The current cycle
  focuses on the getter side; the setter side is a separate design
  question (does the C side construct a JunctionBinding and pass it
  in, or does the C side pass primitive fields and have the Kotlin
  side construct the binding?).
- **Other Junction deferred fields** — `workflowState.phaseResults`
  (Map), `discussionState` (full state) — already exposed as JSON
  via cycle 156.
- **P2P lambda FFI candidates** (deferred from cycle 158) —
  `P2PAgentListing.factory`, `P2PHostedRegistry.authMechanism`,
  `Splitter.onPipeLineFinish`, `Splitter.onSplitterFinish`,
  `PumpStation.outputCaptureFunction`, `PumpStation.revealWhen`,
  `KillSwitch` interface lambdas.

## Commit

The cycle 159 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4 new bridge
  functions + 1 shared helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4 new @CEntryPoint
  wrappers
- `test/native/c/graalvm_abi.h` — 4 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_binding_cross_handles_cycle159_lifecycle`) with
  28+ assertions across 3 phases
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` —
  1 new AOT entry (JunctionBinding)
- `Abi/REVIEW-abi-cycle-159.md` — this document
