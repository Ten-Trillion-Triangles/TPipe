# Cycle 121 — 2 inner data classes + 2 nested handle pairs

## Scope

38 new TPipe_* exports covering:

| Group | Fields | Symbols |
|---|---|---|
| `DistributionGridTracePolicy` (5 simple; skip 2 List<String>) | 5 × 2 + 2 lifecycle | 12 |
| `DistributionGridRoutingPolicy` (7 simple + 1 enum + 1 nested handle) | 7 × 2 + 2 + 2 + 2 lifecycle | 22 |
| 2 nested handle pairs on `DistributionGridNodeMetadata` (closes cycle 120 deferred) | 2 × 2 | 4 |
| **Total** | | **38** |

## Closing the cycle 120 deferred fields

| Field | Closed this cycle? |
|---|---|
| `DistributionGridNodeMetadata.defaultTracePolicy` → `DistributionGridTracePolicy` | ✓ |
| `DistributionGridNodeMetadata.defaultRoutingPolicy` → `DistributionGridRoutingPolicy` | ✓ |

**The 2 cycle 120 deferred fields are now closed.**

## Still deferred (within grid types)

The `MutableList<*>` fields are still skipped:

- `DistributionGridNodeMetadata.supportedProtocolVersions: MutableList<DistributionGridProtocolVersion>` (×2 places)
- `DistributionGridNodeMetadata.roleCapabilities: MutableList<String>`
- `DistributionGridNodeMetadata.registryMemberships: MutableList<String>`
- `DistributionGridNodeMetadata.supportedTransports: MutableList<Transport>`
- `DistributionGridRegistryMetadata.supportedProtocolVersions: MutableList<DistributionGridProtocolVersion>`
- `DistributionGridTracePolicy.allowedStorageClasses: MutableList<String>` (×2)

These are the next cycle's work. They need a generic `List<data-class>`
setter dispatch (which doesn't exist yet — the existing list
dispatch only handles String, PcPRequest, Permissions, P2PHostedListingKind,
and Map<String, Pair<String, String>> per the cycle 111/112 work).

## Test coverage

- 4 `DistributionGridTracePolicy` defaults + 2 round-trips + lifecycle
- 8 `DistributionGridRoutingPolicy` defaults (including 2 enum defaults
  verified: `RETURN_TO_SENDER`, `RETURN_FAILURE_UPSTREAM`) + 2 round-trips
  + invalid enum returns -5
- Nested handle pair `explicitReturnTransport` (default null, set works,
  identity preserved)
- 2 nested handle pairs on `DistributionGridNodeMetadata`:
  - `defaultTracePolicy` (non-null default, set works, identity preserved)
  - `defaultRoutingPolicy` (non-null default, set works, identity preserved)
- Reference aliasing: mutating the trace policy via its per-field
  setter is visible via the parent `DistributionGridNodeMetadata`'s
  handle
- Error paths: null handle returns -2 (per-field setters), invalid
  handle returns 0 (getters)

## Cumulative stats

- **Cumulative symbols:** 1510 → 1548 (+38)
- **Cumulative PASS:** 3843 → 3915 (+72 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 2 data class types +
  `DistributionGridReturnMode` enum

## Next candidates

- Cycle 122: Add the 6 `MutableList<*>` fields that are still deferred.
  Needs a generic `List<data-class>` setter dispatch and a
  `List<enum>` setter case. ~12-20 symbols. After this, all grid
  types will be fully exposed.
- Cycle 123: P2P hosted registry facet types
  (`P2PHostedRegistryFacetRequest`, `P2PHostedRegistryFacetBucket`,
  `P2PHostedRegistryFacetResult`). ~15-20 symbols.
- Cycle 124: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`). ~20-30 symbols.
- Cycle 125: DistributionGridCredentialPolicy (5+ fields) and the
  remaining grid protocol model types not yet covered. Likely a
  bigger cycle to fully cover the grid protocol surface.
