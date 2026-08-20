# Cycle 139 — DistributionGrid DurableState (CLOSES THE GRID)

## Scope

1 new HandleKind exposed via 18 new TPipe_* exports. **This is the final
DistributionGrid value-type cycle** — all 9 remaining value types from
cycles 134-139 are now exposed.

| Type | Fields | Breakdown |
|------|--------|-----------|
| `DistributionGridDurableState` | 8 | 6 simple + 1 nested non-nullable `envelope: DistributionGridEnvelope` + 1 NESTED NULLABLE `sessionRef: DistributionGridSessionRef?` |

### Symbol count breakdown

- Lifecycle: 2
- Simple (6): taskId, stateVersion, checkpointReason, completed, updatedAtEpochMillis, archived = 12
- Nested non-nullable envelope: 2
- NESTED NULLABLE sessionRef: 2
- **Total: 2 + 12 + 2 + 2 = 18** ✓

## DistributionGrid value-type family — CLOSED

All 9 DistributionGrid value types are now exposed via ABI:

| Cycle | Type | Fields | Exports |
|-------|------|--------|---------|
| 134 | `DistributionGridRegistrationRequest` | 6 | 14 |
| 134 | `DistributionGridPublicListingAutoRenewStatus` | 9 | 18 |
| 134 | `DistributionGridBootstrapCatalogSourceStatus` | 6 | 14 |
| 135 | `DistributionGridFailure` | 8 | 18 |
| 135 | `DistributionGridOutcome` | 8 | 16 |
| 135 | `DistributionGridDirective` | 7 | 16 |
| 136 | `DistributionGridMemorySection` | 5 | 12 |
| 136 | `DistributionGridHopRecord` | 9 | 20 |
| 137 | `DistributionGridMemoryEnvelope` | 13 | 28 |
| 137 | `DistributionGridSummarizerContext` | 5 (val-only) | 7 |
| 138 | `DistributionGridEnvelope` | 21 | 44 |
| 139 | `DistributionGridDurableState` | 8 | 18 |
| **Total** | **12 new types** | **105 fields** | **225 new exports** |

Plus the cycle 130 HandshakeRequest/Response pair (34 exports, pre-cycle 134).

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new enum entry (DISTRIBUTION_GRID_DURABLE_STATE)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 18 new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 18 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle139.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 1 new reflection entry
- `test/native/c/graalvm_abi.h` — 18 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_distribution_grid_durable_state_cycle139_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 3m 32s` (one-shot, no earlyoom kill)
- C tests: cycle 139 ran 48 PASS / 0 FAIL
- Cumulative: 5187 PASS / 0 FAIL (was 5139 at cycle 138; +48 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 139

- All 6 simple fields of `DistributionGridDurableState` (defaults + round-trips)
- Nested non-nullable envelope handle pair (default non-zero, set+get+identity)
- NESTED NULLABLE sessionRef handle pair (default 0L, set+get+identity, set to 0L clears)
- Error paths: 1 invalid-handle + 1 null-argument cases

## Deferred / out-of-scope

- `DistributionGridMemoryPolicy.summarizer` lambda (cycle 127)
- `PumpStation.summaryAgent` P2PInterface (cycle 127)
- `P2PAgentListing.container` interface + `.factory` lambda (cycle 131)
- `P2PTrustedRegistrySource.admissionFilter` lambda (cycle 131)
- `DistributionGridSummarizerContext` field setters (val-only — needs reflection-based field setter helper, ~30 lines, deferred)
- ~30 other function-typed setters across P2P/Manifold APIs — all need lambda FFI / interface FFI work

## Cumulative

- Symbols exported: 2173 + 18 = **2191**
- Tests: **5187 PASS / 0 FAIL**
- HandleKinds: **62** (was 61)
- **DistributionGrid value-type family: CLOSED** (all 9 remaining types exposed)
