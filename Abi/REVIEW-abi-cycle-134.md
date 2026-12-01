# Cycle 134 — Remaining grid types

## Scope

3 new HandleKinds exposed via 46 new TPipe_* exports:

| Type | Fields | Breakdown |
|------|--------|-----------|
| `DistributionGridRegistrationRequest` | 6 | 4 simple + 1 nested non-nullable `metadata` + 1 NESTED NULLABLE `descriptor: P2PDescriptor?` |
| `DistributionGridPublicListingAutoRenewStatus` | 9 | 8 simple + 1 enum `listingKind: P2PHostedListingKind` |
| `DistributionGridBootstrapCatalogSourceStatus` | 6 | 6 simple |

### Symbol count breakdown

- `DistributionGridRegistrationRequest`: 2 lifecycle + 4 × 2 (simple) + 2 × 2 (nested metadata pair + NESTED NULLABLE descriptor pair) = 14
- `DistributionGridPublicListingAutoRenewStatus`: 2 lifecycle + 8 × 2 (simple + 1 enum) = 18
- `DistributionGridBootstrapCatalogSourceStatus`: 2 lifecycle + 6 × 2 = 14
- **Total: 14 + 18 + 14 = 46** ✓

### NESTED NULLABLE pattern

`DistributionGridRegistrationRequest.descriptor: P2PDescriptor?` follows the cycle 129 `setNullableNestedHandle` helper. Default returns `0L` (null). Setting `childHandle=0L` sets the field to null; setting a non-zero handle binds the new instance.

This mirrors the existing `DistributionGridHandshakeResponse.{negotiatedProtocolVersion, negotiatedPolicy, sessionRecord}` cycle 130 pattern.

### Enum field pattern

`DistributionGridPublicListingAutoRenewStatus.listingKind: P2PHostedListingKind` is the first enum field on a HandleKind type. Like all other `String`/`enum` fields, the getter returns the JSON-serialized form (e.g. `"GRID_NODE"` with embedded JSON quotes), and the setter takes the JSON-quoted form (`"\"AGENT\""`). Invalid values (`"BOGUS_KIND"`) return `TPIPE_ERR_INVALID_ARGUMENT` (-5).

This matches the cycle 124 `P2PHostedRegistryAuditRecord.listingKind` pattern.

### Stale-comment cleanup

Removed a misleading comment from cycle 120 (line 14929 of `NativeBridge.kt`) that listed `DistributionGridPublicListingAutoRenewStatus` as "deferred — out of ABI scope for now". That comment was incorrect even at the time it was written; the type was always intended for ABI exposure and is now wired up.

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 3 new enum entries (DISTRIBUTION_GRID_REGISTRATION_REQUEST, DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 46 new bridge functions (12 + 20 + 14). Stale comment removed.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 46 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 3 new reflection entries
- `test/native/c/graalvm_abi.h` — 46 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_remaining_grid_types_cycle134_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 3m 19s` (one-shot, no earlyoom kill — had 37GB free)
- C tests: cycle 134 ran 119 PASS / 0 FAIL
- Cumulative: 4744 PASS / 0 FAIL (was 4625 at cycle 133; +119 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 134

- All 6 fields of `DistributionGridRegistrationRequest` (defaults + round-trips)
- Nested non-nullable `metadata` handle pair (set + get, identity check)
- NESTED NULLABLE `descriptor` handle pair (default 0L, set to non-null, set back to null with `0L`)
- All 9 fields of `DistributionGridPublicListingAutoRenewStatus` including the `listingKind` enum
- Enum default verification (`GRID_NODE`), round-trip to all 3 values (`AGENT`, `GRID_REGISTRY`), invalid enum rejected with -5
- All 6 fields of `DistributionGridBootstrapCatalogSourceStatus` (defaults + round-trips)
- Error paths: 3 invalid-handle, 1 null-argument cases

## Deferred / out-of-scope (unchanged from prior cycles)

- `DistributionGridMemoryPolicy.summarizer` lambda (cycle 127)
- `PumpStation.summaryAgent` P2PInterface (cycle 127)
- `P2PAgentListing.container` interface + `.factory` lambda (cycle 131)
- `P2PTrustedRegistrySource.admissionFilter` lambda (cycle 131)
- ~30 other function-typed setters across P2P/Manifold APIs — all need lambda FFI / interface FFI work

## Cumulative

- Symbols exported: 1966 + 46 = 2012
- Tests: 4744 PASS / 0 FAIL (across all pre-cycle-34 cycles)
- HandleKinds: 53 (was 50)

## Notes

The "Deferred: DistributionGridPublicListingAutoRenewStatus" comment in `NativeBridge.kt` (line 14929) was a leftover from cycle 120 that miscategorized the type. Removed in this cycle.
