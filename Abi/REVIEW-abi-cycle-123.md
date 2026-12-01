# Cycle 123 — P2P hosted registry facet types

## Scope

28 new TPipe_* exports covering the 3 P2P hosted registry facet data classes:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `P2PHostedRegistryFacetRequest` (lifecycle only; query deferred) | 2 | 0 (deferred) | 2 |
| `P2PHostedRegistryFacetBucket` (2 simple) | 2 | 2 × 2 | 6 |
| `P2PHostedRegistryFacetResult` (2 scalars + 7 List<FacetBucket>) | 2 | 9 × 2 | 20 |
| **Total** | | | **28** |

## Deferred field

`P2PHostedRegistryFacetRequest.query` → `P2PHostedRegistryQuery` is
deferred. Exposing it requires `P2PHostedRegistryQuery` to be a
HandleKind (24 fields of its own, including 14 List<*> and 2
nullable Boolean fields — significant AOT surface to bring up). A
later cycle (probably 124 or 125) will add `P2P_HOSTED_REGISTRY_QUERY`
as a HandleKind and then close the `query` field as a nested handle
pair on FacetRequest.

## Two issues discovered and fixed during this cycle

### Issue 1: Field-name dispatch collision (regression in P2PHostedListingMetadata)

The `optionFieldSetJson` List branch dispatches on `fieldName`, not on
the parent `kind`. My new dispatch case for the 7
`MutableList<P2PHostedRegistryFacetBucket>` fields on FacetResult
matched field names that also exist on
`P2PHostedListingMetadata` (`categories`, `tags`), which have
`MutableList<String>` element type. The first test run showed 4 FAILs
on `P2PHostedListingMetadata.setCategories` and `setTags` — the wrong
serializer was invoked.

Fix: gate the new dispatch case on
`kind == HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT`. The else branch
falls through to the default `List<String>` deserialize. The comment
in the source documents the field-name collision.

### Issue 2: AOT strips `P2PHostedRegistryFacetBucket` `$$serializer`

`Util.serialize(item)` returns `""` for a `FacetBucket` instance at
runtime because AOT strips the kotlinx-serialization `$$serializer`
companion. The set path's `Util.deserialize<MutableList<FacetBucket>>`
worked (the inline static call site pattern is enough for the inline
type parameter), but the get path's `Util.serialize(item)` returned
`""`, producing `[,]` for a 2-bucket list.

Fix: hand-build the JSON for `P2PHostedRegistryFacetBucket` in the
`optionFieldGetJson` List branch (mirroring the existing
`BudgetAllocations` hand-build for its get path). The set path's
`Util.deserialize` call site keeps `FacetBucket.$$serializer`
reachable, so set works without changes.

**Both the `MutableList<DistributionGridProtocolVersion>` get path
(cycle 122) and any other `MutableList<@Serializable data class>` get
path has the same Issue 2 bug.** Cycle 122's tests treated the get as
"structural success" (rc=0 OR rc=-1) and never verified the round-trip
value, so the bug went unnoticed. Cycle 124/125/126 may need similar
hand-builds when round-tripping list-of-data-class gets. (Not in cycle
123 scope; documenting for future cycles.)

## Test coverage

- 5 lifecycle tests (FacetRequest, FacetBucket, FacetResult create+release)
- 4 FacetBucket default assertions (value="", count=0) + 2 round-trips
- 2 FacetResult scalar default assertions (accepted=true,
  rejectionReason="") + 2 round-trips
- 7 List<FacetBucket> default `[]` assertions (one per List field)
- 2 List<FacetBucket> round-trips with multi-bucket JSON:
  - `setListingKinds` with `[{"value":"agent","count":7},{"value":"tool","count":3}]`
  - `setTags` with `[{"value":"python","count":2}]`
- Error paths:
  - `setValue(0L, ...)` returns -2 (null handle)
  - `getValue(0xdeadbeefL, NULL, NULL)` returns -3 (NULL_ARGUMENT)
  - Double release returns -2

## Build environment note

The build needs ~9-10GB of free memory. The system has 62GB total but
the user is running IntelliJ, Firefox, and other heavy processes; only
~13-20GB was available depending on the moment. `earlyoom` (10% SIGTERM
threshold) killed two build attempts during the analysis phase
(exit 143). After killing 4 stale gradle daemons (~7.5GB freed), the
build completed in 2m 33s.

## Cumulative stats

- **Cumulative symbols:** 1562 → 1590 (+28)
- **Cumulative PASS:** 3957 → 4009 (+52 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 3 data class types
  (`P2PHostedRegistryFacetRequest`, `P2PHostedRegistryFacetBucket`,
  `P2PHostedRegistryFacetResult`)

## Next candidates

- Cycle 124: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`) — 3 new HandleKinds, ~25
  symbols. Note: `P2PHostedRegistryAuditQuery.results` is a
  `MutableList<P2PHostedRegistryAuditRecord>` and will hit the same
  Issue 2 bug (AOT strips serializer) — needs the same hand-build
  treatment as FacetBucket did.
- Cycle 125: `DistributionGridCredentialPolicy` + remaining grid
  protocol model types. May also need
  `P2PHostedRegistryQuery` as a HandleKind to close
  `P2PHostedRegistryFacetRequest.query` deferred in this cycle.
- Cycle 126+: P2PTrustedRegistrySource,
  P2PTrustedRegistrySourceStatus, P2PTrustedImportedAgentInfo,
  P2PAgentListing.
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
- General: hand-build the get path for any remaining
  `MutableList<@Serializable data class>` that round-trips through
  C (the cycle 122 `supportedProtocolVersions` list of
  `DistributionGridProtocolVersion` is one — others may surface as
  the audit/credential/grid cycles land).
