# Cycle 120 — 3 grid metadata types + 5 nested handle pairs

## Scope

44 new TPipe_* exports covering:

| Group | Fields | Symbols |
|---|---|---|
| `DistributionGridRegistrationLease` (6 simple) | 6 × 2 + 2 lifecycle | 14 |
| `DistributionGridRegistryMetadata` (5 simple; skip List<X>) | 5 × 2 + 2 lifecycle | 12 |
| `DistributionGridNodeMetadata` (3 simple; skip List<X> + 2 inner data classes) | 3 × 2 + 2 lifecycle | 8 |
| 5 nested handle pairs (closes cycle 119 deferred) | 5 × 2 | 10 |
| **Total** | | **44** |

## Closing the cycle 119 deferred fields

| Field | Closed this cycle? |
|---|---|
| `DistributionGridNodeAdvertisement.descriptor` → `P2PDescriptor?` | ✓ |
| `DistributionGridNodeAdvertisement.metadata` → `DistributionGridNodeMetadata` | ✓ |
| `DistributionGridNodeAdvertisement.lease` → `DistributionGridRegistrationLease?` | ✓ |
| `DistributionGridRegistryAdvertisement.transport` → `P2PTransport` | ✓ |
| `DistributionGridRegistryAdvertisement.metadata` → `DistributionGridRegistryMetadata` | ✓ |

**All 5 cycle-119-deferred nested fields are now closed.**

## Still deferred (next cycles)

Within the 3 metadata types and the grid types themselves, some
fields are still deferred:

- `DistributionGridNodeMetadata.supportedProtocolVersions: MutableList<DistributionGridProtocolVersion>` — needs a generic `List<data-class>` setter (cycle 121)
- `DistributionGridNodeMetadata.roleCapabilities: MutableList<String>` — could use the default `MutableList<String>` dispatch
- `DistributionGridNodeMetadata.registryMemberships: MutableList<String>` — same
- `DistributionGridNodeMetadata.supportedTransports: MutableList<Transport>` — needs a `List<enum>` setter case for the field
- `DistributionGridNodeMetadata.defaultTracePolicy: DistributionGridTracePolicy` — needs the data class exposed (6 fields, 2 List<String>)
- `DistributionGridNodeMetadata.defaultRoutingPolicy: DistributionGridRoutingPolicy` — needs the data class exposed (9 fields, 2 enums, 1 P2PTransport?)
- `DistributionGridRegistryMetadata.supportedProtocolVersions: MutableList<DistributionGridProtocolVersion>` — same as above

These are all the next-cycles' work. The C side currently has
read-access to the defaults of the List fields (they serialize as
JSON arrays via the existing `List<*>` branch in `optionFieldGetJson`).
Write-access for List<X> is the main remaining work.

## Cumulative stats

- **Cumulative symbols:** 1466 → 1510 (+44)
- **Cumulative PASS:** 3742 → 3843 (+101 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 3 data class types +
  `DistributionGridRegistryMode` enum
- **Deferred fields still pending (within grid types):** 7 (4 List fields,
  2 inner data class references, 1 cross-class List field)

## Next candidates

- Cycle 121: Expose `DistributionGridTracePolicy` (6 fields, 2 List<String>)
  and `DistributionGridRoutingPolicy` (9 fields, 2 enums, 1 nested
  P2PTransport?). Then add nested handle pairs on
  `DistributionGridNodeMetadata` for the 2 inner data classes. ~30-40
  symbols.
- Cycle 122: Add the 4 `MutableList<*>` fields that were skipped this
  cycle. Needs a generic `List<data-class>` setter dispatch. ~8 symbols
  per field × 4 fields = ~32 symbols. Plus any enum List fields.
- Cycle 123: P2P hosted registry facet types
  (`P2PHostedRegistryFacetRequest`, `P2PHostedRegistryFacetBucket`,
  `P2PHostedRegistryFacetResult`). ~15-20 symbols.
- Cycle 124: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`). ~20-30 symbols.
