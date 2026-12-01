# Cycle 135 — DistributionGrid Outcome/Failure/Directive

## Scope

3 new HandleKinds exposed via 50 new TPipe_* exports:

| Type | Fields | Breakdown |
|------|--------|-----------|
| `DistributionGridFailure` | 8 | 7 simple + 1 enum `kind: DistributionGridFailureKind` |
| `DistributionGridOutcome` | 8 | 6 simple + 2 enums (status, returnMode) + 1 NESTED NULLABLE `terminalFailure: DistributionGridFailure?` |
| `DistributionGridDirective` | 7 | 5 simple + 1 enum `kind: DistributionGridDirectiveKind` + 1 NESTED NULLABLE `targetTransport: P2PTransport?` + 1 List<String> `alternatePeerIds` |

### Symbol count breakdown

- `DistributionGridFailure`: 2 lifecycle + 8 × 2 (simple + 1 enum) = 18
- `DistributionGridOutcome`: 2 lifecycle + 6 × 2 (simple + 2 enums) + 1 × 2 (NESTED NULLABLE terminalFailure) = 16
- `DistributionGridDirective`: 2 lifecycle + 5 × 2 (simple + 1 enum) + 1 × 2 (List<String>) + 1 × 2 (NESTED NULLABLE targetTransport) = 16
- **Total: 18 + 16 + 16 = 50** ✓

### Enum fields

- `Failure.kind` (DistributionGridFailureKind: HANDSHAKE_REJECTED, SESSION_REJECTED, TRUST_REJECTED, POLICY_REJECTED, ROUTING_FAILURE, WORKER_FAILURE, TRANSPORT_FAILURE, VALIDATION_FAILURE, DURABILITY_FAILURE, UNKNOWN)
- `Outcome.status` (DistributionGridOutcomeStatus: SUCCESS, FAILURE, REJECTED)
- `Outcome.returnMode` (DistributionGridReturnMode: RETURN_TO_SENDER, RETURN_TO_ORIGIN, RETURN_TO_TRANSPORT, RETURN_AFTER_LOCAL_WORK, RETURN_FAILURE_UPSTREAM)
- `Directive.kind` (DistributionGridDirectiveKind: RUN_LOCAL_WORKER, HAND_OFF_TO_PEER, RETURN_TO_SENDER, RETURN_TO_ORIGIN, RETURN_TO_TRANSPORT, RETRY_SAME_PEER, TRY_ALTERNATE_PEER, REJECT, TERMINATE)

All follow the cycle 124 `P2PHostedRegistryAuditRecord.listingKind` JSON-quoted pattern. Invalid enum values return `TPIPE_ERR_INVALID_ARGUMENT` (-5).

### NESTED NULLABLE fields (cycle 129 `setNullableNestedHandle` pattern)

- `Outcome.terminalFailure: DistributionGridFailure?` — default 0L (null); set with childHandle=0L clears; set with non-zero binds.
- `Directive.targetTransport: P2PTransport?` — same pattern.

### Reused HandleKinds

- `P2PTransport` (exposed in earlier cycle) is used as nested nullable in Directive.
- `DistributionGridFailure` (newly exposed in cycle 135) is used as nested nullable in Outcome — first cross-reference within a single cycle.

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 3 new enum entries (DISTRIBUTION_GRID_FAILURE, DISTRIBUTION_GRID_OUTCOME, DISTRIBUTION_GRID_DIRECTIVE)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 50 new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 50 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle135.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 3 new reflection entries
- `test/native/c/graalvm_abi.h` — 50 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_distribution_grid_outcome_failure_directive_cycle135_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 3m 12s` (one-shot, no earlyoom kill)
- C tests: cycle 135 ran 144 PASS / 0 FAIL
- Cumulative: 4888 PASS / 0 FAIL (was 4744 at cycle 134; +144 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 135

- All 8 fields of `DistributionGridFailure` (defaults + round-trips for all, plus 3 different enum values + invalid enum rejection)
- All 8 fields of `DistributionGridOutcome` including both enums (round-trips to multiple values), the NESTED NULLABLE `terminalFailure` handle pair (set, get, clear with 0L), invalid enum rejection on both enums
- All 7 fields of `DistributionGridDirective` including the enum (round-trips), the NESTED NULLABLE `targetTransport` handle pair, the List<String> `alternatePeerIds` round-trip, invalid enum rejection
- Error paths: 3 invalid-handle + 3 null-argument cases

## Deferred / out-of-scope (unchanged)

- `DistributionGridMemoryPolicy.summarizer` lambda (cycle 127)
- `PumpStation.summaryAgent` P2PInterface (cycle 127)
- `P2PAgentListing.container` interface + `.factory` lambda (cycle 131)
- `P2PTrustedRegistrySource.admissionFilter` lambda (cycle 131)
- ~30 other function-typed setters — all need lambda FFI / interface FFI work

## Remaining DistributionGrid value types (6 of 9 left after this cycle)

| Type | Fields | Notes |
|------|--------|-------|
| `DistributionGridEnvelope` | 21 | Large; uses 3 nested P2PTransport + 1 MultimodalContent + several nested HandleKinds |
| `DistributionGridDurableState` | 8 | Wraps Envelope + 1 NESTED NULLABLE SessionRef |
| `DistributionGridHopRecord` | 9 | 7 simple + 2 enums |
| `DistributionGridMemoryEnvelope` | 13 | Simple-ish |
| `DistributionGridMemorySection` | 5 | All simple (smallest) |
| `DistributionGridSummarizerContext` | 5 | All `val` fields (no setters possible?) |

## Cumulative

- Symbols exported: 2012 + 50 = 2062
- Tests: 4888 PASS / 0 FAIL
- HandleKinds: 56 (was 53)
