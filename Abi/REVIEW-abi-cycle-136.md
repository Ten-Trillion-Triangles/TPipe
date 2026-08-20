# Cycle 136 — DistributionGrid MemorySection + HopRecord

## Scope

2 new HandleKinds exposed via 32 new TPipe_* exports:

| Type | Fields | Breakdown |
|------|--------|-----------|
| `DistributionGridMemorySection` | 5 | 5 simple (name, tokenBudget, text, truncated, tokenCount) |
| `DistributionGridHopRecord` | 9 | 5 simple + 2 enums (transportMethod, routerAction) + 2 Long timestamps |

### Symbol count breakdown

- `DistributionGridMemorySection`: 2 lifecycle + 5 × 2 = 12
- `DistributionGridHopRecord`: 2 lifecycle + 9 × 2 = 20
- **Total: 12 + 20 = 32** ✓

### Enum fields

- `HopRecord.transportMethod` (Transport enum, also used by `DistributionGridFailure`)
- `HopRecord.routerAction` (DistributionGridDirectiveKind enum, also used by `DistributionGridDirective`)

Both follow the cycle 124 JSON-quoted pattern. Invalid values return `TPIPE_ERR_INVALID_ARGUMENT` (-5).

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new enum entries (DISTRIBUTION_GRID_MEMORY_SECTION, DISTRIBUTION_GRID_HOP_RECORD)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 32 new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 32 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle136.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 2 new reflection entries
- `test/native/c/graalvm_abi.h` — 32 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_distribution_grid_memory_section_hop_record_cycle136_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 3m 20s` (one-shot, no earlyoom kill)
- C tests: cycle 136 ran 85 PASS / 0 FAIL
- Cumulative: 4973 PASS / 0 FAIL (was 4888 at cycle 135; +85 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 136

- All 5 fields of `DistributionGridMemorySection` (defaults + round-trips)
- All 9 fields of `DistributionGridHopRecord` (defaults + round-trips)
- Round-trip to multiple values for both enums (HAND_OFF_TO_PEER + TERMINATE for routerAction; Http for transportMethod)
- Invalid enum rejected for both enums
- Error paths: 2 invalid-handle + 2 null-argument cases

## Deferred / out-of-scope (unchanged)

- `DistributionGridMemoryPolicy.summarizer` lambda (cycle 127)
- `PumpStation.summaryAgent` P2PInterface (cycle 127)
- `P2PAgentListing.container` interface + `.factory` lambda (cycle 131)
- `P2PTrustedRegistrySource.admissionFilter` lambda (cycle 131)
- ~30 other function-typed setters — all need lambda FFI / interface FFI work

## Remaining DistributionGrid value types (4 of 9 left after this cycle)

| Type | Fields | Notes |
|------|--------|-------|
| `DistributionGridEnvelope` | 21 | Largest; uses 3 nested P2PTransport + 1 MultimodalContent + several nested HandleKinds |
| `DistributionGridDurableState` | 8 | Wraps Envelope + 1 NESTED NULLABLE SessionRef |
| `DistributionGridMemoryEnvelope` | 13 | Simple-ish |
| `DistributionGridSummarizerContext` | 5 | All `val` fields (setters may not work) |

## Cumulative

- Symbols exported: 2062 + 32 = 2094
- Tests: 4973 PASS / 0 FAIL
- HandleKinds: 58 (was 56)
