# Cycle 124 — P2P hosted registry audit types

## Scope

46 new TPipe_* exports covering the 3 P2P hosted registry audit data
classes:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `P2PHostedRegistryAuditRecord` (8 simple: 4 strings, 2 enums, 1 nullable enum, 1 long) | 2 | 8 × 2 | 18 |
| `P2PHostedRegistryAuditQuery` (6 simple + 2 List<enum>) | 2 | 8 × 2 | 18 |
| `P2PHostedRegistryAuditQueryResult` (3 simple + 1 List<AuditRecord>) | 2 | 4 × 2 | 10 |
| **Total** | | | **46** |

## Two follow-on issues from cycle 123, addressed here

### Issue A: Field-name "listingKinds" re-collision

`P2PHostedRegistryAuditQuery.listingKinds` is
`MutableList<P2PHostedListingKind>`, while
`P2PHostedRegistryFacetResult.listingKinds` (cycle 123) is
`MutableList<P2PHostedRegistryFacetBucket>`. Same field name,
different element type. The cycle 123 dispatch case put the kind check
on a single `"listingKinds"` branch, so I split the case into its own
match arm and routed on `(kind, fieldName)` explicitly.

### Issue B: AOT-stripped `P2PHostedRegistryAuditRecord` `$$serializer`

Same AOT bug as cycle 123's FacetBucket. `Util.serialize` returns
`""` for an AuditRecord instance at runtime, producing `[,]` for a
2-record list. Fixed by hand-building the JSON in the
`optionFieldGetJson` List branch (cycle 123 FacetBucket pattern). Set
path's `Util.deserialize<MutableList<AuditRecord>>` works without
changes because the inline static call site keeps `$$serializer`
reachable.

## First nullable-enum round-trip working

`AuditRecord.moderationState: P2PHostedModerationState?` is the first
nullable enum to round-trip through the C ABI. The existing
`optionFieldSetJson`/`optionFieldGetJson` dispatch handles it
without code changes:

- Set with `"null"` → top-level `text == "null" -> null` guard passes
  `null` directly to the setter, which sets the field to null
- Set with `"\"HIDDEN\""` → enum branch deserializes to enum value
- Get when null → top-level `value == null -> "null"` guard
- Get when non-null → `value is Enum<*>` branch emits `"HIDDEN"`

The test exercises all four paths plus a set-after-null sequence.

## Test coverage

The new C test `test_p2p_hosted_registry_audit_types_cycle124_lifecycle`
covers:

- `AuditRecord` (18 assertions):
  - 8 default assertions (including `moderationState` default = `null`)
  - 8 round-trip assertions for all 8 fields
  - Nullable enum: set null, get "null", set valid, get valid
  - Invalid enum returns -5
- `AuditQuery` (18 assertions):
  - 8 default assertions (including `actions`/`listingKinds` default
    `[]`, `limit` default `100`)
  - 2 List<enum> round-trips (`actions`, `listingKinds`)
  - 3 scalar round-trips (`listingId`, `offset`, `limit`)
  - Invalid enum returns -5
- `AuditQueryResult` (10 assertions):
  - 4 default assertions (including `results` default `[]`)
  - 3 scalar round-trips (`accepted`, `rejectionReason`, `totalCount`)
  - 1 List<AuditRecord> round-trip with 2-record JSON
    (verifies the AOT-stripped serializer hand-build in get path)
- Error paths: null handle, NULL_ARGUMENT, double release

## Test-only fixes (not code issues)

Two test failures first run were corrected in the test file:

1. `AuditRecord.moderationState` default is `null` (not `"ACTIVE"` as
   I had assumed from the data class name)
2. `P2PHostedListingKind` enum has only 3 values:
   `AGENT`, `GRID_NODE`, `GRID_REGISTRY`. My test used `TOOL`, which
   is not a valid value. Replaced with the 3 valid values.

Both were test-only issues; no production code was wrong.

## Build environment note

Same as cycle 123: build needs ~9-10GB. Killed 4 gradle daemons
(11GB+ freed) before the build. Completed in 3m 41s.

## Cumulative stats

- **Cumulative symbols:** 1590 → 1636 (+46)
- **Cumulative PASS:** 4009 → 4118 (+109 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 3 data class types
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`)

## Next candidates

- Cycle 125: `P2PHostedRegistryInfo` (14+ fields, including
  `protocolVersion: DistributionGridProtocolVersion` and
  `supportedListingKinds: MutableList<P2PHostedListingKind>`). May
  also add `P2PHostedRegistryQuery` as a HandleKind to close
  `P2PHostedRegistryFacetRequest.query` deferred in cycle 123.
- Cycle 126: `P2PHostedRegistryQueryResult` and other remaining
  hosted registry types.
- Cycle 127+: `DistributionGridCredentialPolicy` + remaining grid
  protocol model types.
- Cycle 128+: `P2PTrustedRegistrySource`,
  `P2PTrustedRegistrySourceStatus`, `P2PTrustedImportedAgentInfo`,
  `P2PAgentListing`.
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
- General: hand-build the get path for any remaining
  `MutableList<@Serializable data class>` that round-trips through C
  (the cycle 122 `supportedProtocolVersions` list of
  `DistributionGridProtocolVersion` is one outstanding item).
