# Cycle 186 — Junction killSwitch+id + MultiConnector p2p*/killSwitch

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-185)
**Branch:** `work/abi-modern`
**Net exports:** +10 C entry points (2 Junction + 8 MultiConnector)

---

## Goal

Expose private fields on Junction and MultiConnector that were
not previously exposed via the C ABI:

**Junction (2 new):**
- `killSwitch: KillSwitch?` → cross-handle (`HandleKind.KILL_SWITCH`)
- `junctionId: String` → JSON get (val)

**MultiConnector (8 new):**
- `p2pDescriptor: P2PDescriptor?` → cross-handle
- `p2pTransport: P2PTransport?` → cross-handle
- `p2PRequirements: P2PRequirements?` → cross-handle
- `containerObject: Any?` → cross-handle (`HandleKind.PUMP_STATION` stand-in)
- `parentInterface: P2PInterface?` → cross-handle (`HandleKind.PUMP_STATION` stand-in)
- `killSwitchInputAccumulator: Int` → int getter
- `killSwitchOutputAccumulator: Int` → int getter
- `killSwitchExecutionStartTime: Long` → long getter

## Why this is mixed Junction + MultiConnector

The initial plan targeted only Junction. Investigation revealed
that the **6 Junction field accessors I had drafted were already
covered** by earlier cycles (30/155: `junctionGetIsPaused`,
`junctionGetMaxNestedDepth`, `junctionGetWorkflowRecipeOrdinal`,
`junctionGetModeratorInterventionEnabled`, `junctionGetDefaultMaxNestedDepth`,
plus the `parentInterface` cross-handle getter from cycle 156).
Only 2 Junction fields were truly new: `killSwitch` and
`junctionId`.

To keep the cycle productive, scope expanded to MultiConnector
where the analogous `p2p*` cross-handle getters and
`killSwitch*` accumulators are **not yet exposed at all**.

## Implementation

### Kotlin bridge (NativeBridge.kt)

10 new bridge functions added in a cycle-186 section:

**Junction (2):**
- `junctionGetKillSwitchHandle` — cross-handle via `junctionGetChildHandle`
- `junctionGetJunctionIdJson` — JSON get via `findJunctionField` + `serialize`

**MultiConnector (8):**
- 5 cross-handle getters via a new `multiConnectorGetChildHandle` helper
  (mirrors `junctionGetChildHandle` from cycle 156, walking
  `com.TTT.Pipeline.MultiConnector::class.java.getDeclaredField`).
- 3 killSwitch accumulator getters using direct
  `getDeclaredField` + `Field.getInt` / `Field.getLong`.

A new `multiConnectorGetChildHandle` private helper was added
since one did not previously exist for MultiConnector.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

10 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

10 new declarations after the cycle 185 Connector block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Junction` already has `allDeclaredFields: true`
- `com.TTT.Pipeline.MultiConnector` already has `allDeclaredFields: true`

### C test (test_tpipe_abi.c)

2 new test functions registered in `main()` immediately
after cycle 185 (so they run in the pre-34 window):

- `test_junction_killswitch_and_id_cycle186_lifecycle` — verifies
  Junction killSwitch handle is 0 (no kill switch attached by
  default), `junctionId` JSON is a non-empty quoted string,
  and invalid handle returns -2 for both.
- `test_multi_connector_private_fields_cycle186_lifecycle` —
  verifies all 5 cross-handle getters return 0 (no value set)
  on a fresh MultiConnector, all 3 killSwitch accumulators
  default to 0, and invalid handle returns -2.

## Design decisions

1. **`junctionGetKillSwitchHandle` uses `_killSwitch` (private
   backing field), not `killSwitch` (public override).** This
   matches the cycle 180/183/184/185 pattern of accessing the
   private backing field directly via reflection. The public
   `killSwitch` getter is already covered indirectly by the
   `killSwitchGetJsonForKind` family, but a cross-handle
   to the KillSwitch instance itself is new.

2. **5 MultiConnector cross-handle getters via a new
   `multiConnectorGetChildHandle` helper.** Mirrors
   `junctionGetChildHandle` and `manifoldGetChildHandle` from
   earlier cycles. Direct `getDeclaredField` (no hierarchy walk)
   since MultiConnector's private fields are declared on the
   class itself, not a superclass.

3. **`PUMP_STATION` stand-in for `containerObject` and
   `parentInterface`.** Both fields are typed as `Any?` and
   `P2PInterface?` respectively. PUMP_STATION is the existing
   pattern from cycles 153/155/156/179/180/182 for any
   P2PInterface-typed or Any-typed cross-handle target.

4. **Read-only killSwitch accumulators.** Consistent with
   cycles 180/183/184/185: setting them from C would corrupt
   the internal state machine.

5. **`junctionId` is a `val`, so no setter is exposed.** Just
   the JSON get.

## Build verification

Same OOM situation as cycles 157-185. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **More JunctionBindings** — still deferred (private data class)
- **More P2P lambda FFI candidates** — P2PRegistry.factory,
  P2PHostedRegistry.authMechanism, etc.
- **Debug + MCP package audit** — Trace, FailureAnalysis, PipeTracer
- **Pipe remaining private fields**
- **Connector + Splitter p2p*/killSwitch cross-handle getters**
  (Connector's `killSwitch*` accumulators are exposed via cycle
  185, but its p2p* getters are not yet.)

## Commit

The cycle 186 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 10 new bridge
  functions + 1 new `multiConnectorGetChildHandle` helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 10 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 10 new C declarations
- `test/native/c/test_tpipe_abi.c` — 2 new test functions
  registered in `main()`
- `Abi/REVIEW-abi-cycle-186.md` — this document
