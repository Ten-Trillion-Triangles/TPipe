# Cycle 119 — Grid advertisement types + 2 deferred fields

## Scope

22 new TPipe_* exports covering:

| Group | Symbols |
|---|---|
| `DistributionGridNodeAdvertisement` (4 simple + 2 lifecycle) | 10 |
| `DistributionGridRegistryAdvertisement` (3 simple + 2 lifecycle) | 8 |
| 2 nested handle pairs on `P2PHostedRegistryListing` | 4 |
| **Total** | **22** |

## Closing the cycle 117 deferred fields

| Field | Closed this cycle? |
|---|---|
| `P2PHostedRegistryListing.gridNodeAdvertisement` | ✓ (via `DISTRIBUTION_GRID_NODE_ADVERTISEMENT` HandleKind) |
| `P2PHostedRegistryListing.gridRegistryAdvertisement` | ✓ (via `DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT` HandleKind) |

**All deferred nested fields from cycles 113/114/116/117/118 are now
closed.** No more deferred fields pending.

## Nested fields of the grid types (deferred)

The grid types themselves have nested data class fields that are
not yet exposed as HandleKinds:

- `DistributionGridNodeAdvertisement.descriptor: P2PDescriptor?`
  (exposed cycle 115)
- `DistributionGridNodeAdvertisement.metadata: DistributionGridNodeMetadata`
  (9 fields, 2 enum, 2 List)
- `DistributionGridNodeAdvertisement.lease: DistributionGridRegistrationLease?`
  (6 fields)
- `DistributionGridRegistryAdvertisement.transport: P2PTransport`
  (exposed cycle 115)
- `DistributionGridRegistryAdvertisement.metadata: DistributionGridRegistryMetadata`
  (7 fields, 1 enum, 1 List)

`P2PDescriptor` and `P2PTransport` are exposed; the others need
their own cycles. Tracked as a follow-up.

## Test discipline

First test pass expected `TPIPE_ERR_NULL_ARGUMENT` (-3) for a null
handle on `setRegistryId`. The actual behavior is -2 because the
per-field setter goes through `optionFieldSetJson` which does the
handle lookup first (returns -2 for "invalid or released handle"
including handle=0). The lifecycle `release*` and nested handle
setters do check for handle=0 first and return -3. The
inconsistency was already documented by the cycle 110+ per-field
setter pattern. Fixed the test to expect -2 (matches actual behavior
and existing convention).

## Cumulative stats

- **Cumulative symbols:** 1444 → 1466 (+22)
- **Cumulative PASS:** 3685 → 3742 (+57 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added `DistributionGridNodeAdvertisement`,
  `DistributionGridRegistryAdvertisement`
- **Deferred nested fields pending:** 5 (all within the grid types;
  none on previously-deferred cycles)

## Next candidates

- Cycle 120: Expose the nested types within the grid types:
  - `DistributionGridNodeMetadata` (9 fields, includes 2 enum and 2 List)
  - `DistributionGridRegistrationLease` (6 fields)
  - `DistributionGridRegistryMetadata` (7 fields, includes 1 enum and 1 List)
  Plus 5 nested handle pairs on the grid types for the 5 deferred
  fields. ~50-60 symbols.
- Cycle 121: P2P hosted registry facet types
  (`P2PHostedRegistryFacetRequest`, `P2PHostedRegistryFacetBucket`,
  `P2PHostedRegistryFacetResult`). ~15-20 symbols.
- Cycle 122: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`). ~20-30 symbols.
