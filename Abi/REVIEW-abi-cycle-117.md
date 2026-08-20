# Cycle 117 — P2PHostedRegistryListing

## Scope

16 new TPipe_* exports for the central hosted-registry listing type:

| Group | Symbols |
|---|---|
| `P2PHostedRegistryListing` (create/release) | 2 |
| `listingId` (String, get+set) | 2 |
| `kind` (P2PHostedListingKind enum, get+set) | 2 |
| `moderationState` (P2PHostedModerationState enum, get+set) | 2 |
| `attestationRef` (String, get+set) | 2 |
| `getMetadataHandle` / `setMetadataHandle` (P2PHostedListingMetadata) | 2 |
| `getPublicDescriptorHandle` / `setPublicDescriptorHandle` (P2PDescriptor) | 2 |
| `getLeaseHandle` / `setLeaseHandle` (P2PHostedListingLease) | 2 |
| **Total** | **16** |

## What this unblocks

`P2PHostedRegistryListing` is the central entity for hosted
registries. The previously-deferred `listing` nested fields can now
be handled:

- `P2PHostedRegistryMutationResult.listing: P2PHostedRegistryListing?`
  (deferred since cycle 113, deferred again in cycle 114) — now
  cycle 118 can add `getListingHandle`/`setListingHandle` since
  the type is exposed.
- `P2PHostedRegistryPublishRequest.listing: P2PHostedRegistryListing`
  (deferred since cycle 116) — same fix in cycle 118.
- `P2PHostedRegistryUpdateRequest.listing: P2PHostedRegistryListing`
  (deferred since cycle 116) — same fix in cycle 118.

## Deferred: 2 grid advertisement fields

`P2PHostedRegistryListing` has two more nested types that aren't
exposed as HandleKinds:

- `gridNodeAdvertisement: DistributionGridNodeAdvertisement?`
  (7 fields, 3 nested types including P2PDescriptor)
- `gridRegistryAdvertisement: DistributionGridRegistryAdvertisement?`
  (5 fields, 2 nested types)

These types need their own cycles to be exposed as HandleKinds
first. Tracked as a follow-up.

## Test coverage

- 4 simple per-field defaults verified (listingId empty, kind AGENT,
  moderationState ACTIVE, attestationRef empty)
- 4 set+get round-trips
- Invalid enum value ("BOGUS") returns `-5 INVALID_ARGUMENT`
- 3 nested handle pairs verified: `metadata` (non-null, default),
  `publicDescriptor` (null default → set → identity preserved),
  `lease` (null default → set → identity preserved)
- Stable identity test: second `getMetadataHandle` returns same handle
- Reference aliasing: mutating metadata via child handle works
- Lifecycle: create → set → release → second release = -2, release(0) = -3
- Error paths: setMetadataHandle(0, 0) = -3, getMetadataHandle(deadbeef) = 0

## Cumulative stats

- **Cumulative symbols:** 1422 → 1438 (+16)
- **Cumulative PASS:** 3602 → 3649 (+47 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added `P2PHostedRegistryListing`
- **Cumulative deferred nested fields still pending:** 4
  (2 from cycle 113, 2 from cycle 116). All blocked on exposing
  their nested types as HandleKinds.

## Next candidates

- Cycle 118: Close the deferred nested fields. Add
  `getListingHandle`/`setListingHandle` on
  `P2PHostedRegistryMutationResult` (cycle 113 deferred), and on
  `P2PHostedRegistryPublishRequest` / `P2PHostedRegistryUpdateRequest`
  (cycle 116 deferred). 6 symbols.
- Cycle 119: Expose `DistributionGridNodeAdvertisement` (7 fields + 3
  nested) and `DistributionGridRegistryAdvertisement` (5 fields + 2
  nested) so cycle 117's deferred grid fields can be handled.
  ~20-30 symbols per type.
- Cycle 120: P2P hosted registry facet types
  (`P2PHostedRegistryFacetRequest`, `P2PHostedRegistryFacetBucket`,
  `P2PHostedRegistryFacetResult`). ~15-20 symbols.
- Cycle 121: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`). ~20-30 symbols.
