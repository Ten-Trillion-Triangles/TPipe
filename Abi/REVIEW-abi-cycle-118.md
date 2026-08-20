# Cycle 118 — Close deferred listing fields

## Scope

6 new TPipe_* exports closing the 3 deferred `listing` nested
fields from cycles 113 and 116. Now that `P2PHostedRegistryListing`
is exposed as a HandleKind (cycle 117), the cycle 114 handle-aliasing
pattern applies.

| Parent | Child | Symbols |
|---|---|---|
| `P2PHostedRegistryMutationResult` | `P2PHostedRegistryListing?` | 2 |
| `P2PHostedRegistryPublishRequest` | `P2PHostedRegistryListing` | 2 |
| `P2PHostedRegistryUpdateRequest` | `P2PHostedRegistryListing` | 2 |
| **Total** | | **6** |

## Closing the deferred work

| Cycle | Field deferred | Closed this cycle? |
|---|---|---|
| 113 | `P2PHostedRegistryMutationResult.listing` | ✓ |
| 116 | `P2PHostedRegistryPublishRequest.listing` | ✓ |
| 116 | `P2PHostedRegistryUpdateRequest.listing` | ✓ |
| 117 | `P2PHostedRegistryListing.gridNodeAdvertisement` | No (need `DistributionGridNodeAdvertisement` HandleKind first) |
| 117 | `P2PHostedRegistryListing.gridRegistryAdvertisement` | No (need `DistributionGridRegistryAdvertisement` HandleKind first) |

The two remaining deferred fields are blocked on a separate cycle to
expose the two grid advertisement types.

## Test coverage

- `P2PHostedRegistryMutationResult.listing`: default null (0), set
  via `setListingHandle`, identity preserved, reference aliasing
  (mutating the listing via its per-field setter is visible via the
  original handle).
- `P2PHostedRegistryPublishRequest.listing`: default non-null,
  stable identity across `getListingHandle` calls, replacement works.
- `P2PHostedRegistryUpdateRequest.listing`: same pattern.
- Error paths: null handle returns -3, invalid handle returns 0.

## Cumulative stats

- **Cumulative symbols:** 1438 → 1444 (+6)
- **Cumulative PASS:** 3649 → 3685 (+36 new assertions)
- **Cumulative FAIL:** 0
- **Cumulative deferred nested fields still pending:** 2 (the grid
  advertisement fields from cycle 117)

## What this unlocks

The C side can now fully construct a `P2PHostedRegistryPublishRequest`
or `P2PHostedRegistryUpdateRequest` and pass it to the existing
`TPipe_P2PHostedRegistry_publish` / `TPipe_P2PHostedRegistry_update`
functions (which existed before cycles 110–118) with all fields
accessible. The `P2PHostedRegistryMutationResult.listing` round-trip
also closes a gap from cycle 113.

## Next candidates

- Cycle 119: Expose `DistributionGridNodeAdvertisement` (7 fields + 3
  nested types) and `DistributionGridRegistryAdvertisement` (5 fields
  + 2 nested types). Closes the remaining 2 cycle 117 deferred
  fields. ~25-40 symbols per type.
- Cycle 120: P2P hosted registry facet types
  (`P2PHostedRegistryFacetRequest`, `P2PHostedRegistryFacetBucket`,
  `P2PHostedRegistryFacetResult`). ~15-20 symbols.
- Cycle 121: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`). ~20-30 symbols.
