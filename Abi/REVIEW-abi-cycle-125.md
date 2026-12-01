# Cycle 125 — P2PHostedRegistryInfo + Query + QueryResult

## Scope

62 new TPipe_* exports covering the 3 hosted-registry data classes
(Info, Query, QueryResult) plus 1 deferred-field closure
(P2PHostedRegistryFacetRequest.query) and 24 pre-existing Info symbols
that were broken because the HandleKind didn't exist:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `P2PHostedRegistryInfo` (24 existing symbols re-enabled — was broken) | 2 | 11 × 2 + 2 nested pair | 0 new (24 re-enabled) |
| `P2PHostedRegistryQuery` (24 fields: 14 simple + 5 List<enum> + 2 nullable Boolean + 1 enum + 2 scalar timestamps) | 2 | 24 × 2 | 50 |
| `P2PHostedRegistryQueryResult` (4 simple; results deferred) | 2 | 4 × 2 | 10 |
| `P2PHostedRegistryFacetRequest.query` closure (cycle 123 deferred) | — | 2 nested pair | 2 |
| **New symbols** | | | **62** |

## Three issues discovered and fixed during this cycle

### Issue 1: Duplicate HandleKind

The first build attempt failed with "Overload resolution ambiguity
between candidates: static enum entry P2P_HOSTED_REGISTRY_INFO". An
earlier cycle (113) had declared `P2P_HOSTED_REGISTRY_INFO` in the
HandleKind enum but never wired up the bridge functions, Java
wrappers, or C header. This cycle's edit added INFO again.

Fix: removed the duplicate declaration. P2P_HOSTED_REGISTRY_INFO
existed since cycle 113; the missing wiring was the bridge functions
(which the earlier cycle had also added but I duplicated, so the final
state matches what was already there). P2P_HOSTED_REGISTRY_QUERY and
P2P_HOSTED_REGISTRY_QUERY_RESULT had not been declared in any prior
cycle, so they were added fresh.

### Issue 2: optionFieldSetJson method too large (JVM 64KB limit)

After cycle 125's dispatch additions, the `optionFieldSetJson`
function exceeded the JVM 64KB method size limit ("Method too large:
com/TTT/Native/NativeBridge.optionFieldSetJson"). Fix: extracted the
List branch's 11-case `when` block into a private helper
`optionFieldSetJsonList`. The helper handles all 11 List field-name
dispatch cases (each potentially with kind-based sub-dispatch) and
returns the deserialized value (or -5 on enum-validation errors).

This reduced `optionFieldSetJson` to under the limit. The caller
checks for the `Int(-5)` sentinel and bails with -5 instead of
passing the Int to the setter (which would fail with "Illegal
arguments for reflective invocation").

### Issue 3: -5 error code passed as a list value to the setter

The refactored `optionFieldSetJsonList` returns -5 as the function
return value to signal an enum-validation error. But the caller
unconditionally assigned the return to `arg`, which is the value
passed to the setter. So the setter was being called with an `Int`
value where a `List` was expected, causing 7 FAILs in the first
test run (one for each new enum-validating List field).

Fix: caller checks `if (listResult is Int && listResult == -5)
return -5` before assigning to arg. This preserves the original
"return -5 on error" semantics from before the refactor.

### Cycle 122 latent bug fixed

Added hand-build for `DistributionGridProtocolVersion` in the
`optionFieldGetJson` List branch (cycle 122 latent bug). The
`supportedProtocolVersions` get path on
`DistributionGridNodeMetadata` now produces real content
(`{"major":1,"minor":0,"patch":0}`) instead of empty strings.

## Two test-only fixes (not code issues)

1. `P2PHostedRegistrySortMode.RECENT` doesn't exist; valid values are
   `RELEVANCE`, `UPDATED_AT`, `CREATED_AT`, `TITLE`. Test now uses
   `UPDATED_AT`.
2. (No second issue this cycle — the bulk of the failures were the
   -5 sentinel bug from issue 3.)

## Deferred field

`P2PHostedRegistryQueryResult.results` is deferred. The element type
is `P2PHostedRegistryListing`, which has 9+ fields including 5 nested
HandleKinds (some nullable). Hand-building the JSON in the get path
would require recursive handling of all nested types. A future cycle
will need a generic approach (e.g. a recursive "snapshot" serializer
that walks the object graph and emits nested handle references). The
set path works without changes (the inline static call site keeps
the `Listing.$$serializer` reachable), so a user can set a list of
Listings through the default `Util.deserialize<MutableList<String>>`
fallback if they're willing to deserialize JSON without a hand-build
for the get path. (This isn't currently exposed; the get path returns
empty content for unhandled types.)

## Test coverage

The new C test `test_p2p_hosted_registry_info_query_result_cycle125_lifecycle`
covers:

- `Info` (~14 assertions): lifecycle, 6 default assertions
  (registryName, supportedListingKinds, requireAuthForRead,
  requireAuthForWrite, durableStoreKind, auditEnabled), 2 round-trips
  (registryName, requireAuthForRead), protocolVersion nested handle
  pair with stable identity check
- `Query` (~25 assertions): 12 default assertions (textQuery,
  listingKinds, categories, tags, transportMethods, requiresAuth
  null, contextProtocols, supportedContentTypes, moderationStates,
  verifiedOnly, limit, sortMode), 5 List<enum> round-trips
  (listingKinds, transportMethods, contextProtocols,
  supportedContentTypes, moderationStates), 4 invalid-enum tests
  (each List<enum> field), nullable Boolean round-trip + null
  round-trip, 3 scalar round-trips (textQuery, offset, sortMode)
- `QueryResult` (~5 assertions): 3 defaults, 2 round-trips
  (totalCount, hasMore)
- `FacetRequest.query` closure: 2 assertions (default handle is
  non-zero; set then get returns same handle)
- Error paths implicit

## Build environment note

Build needs ~9-10GB. Killed 4 stale gradle daemons (~7.5GB freed)
before each build. Two builds failed during this cycle — one for
the duplicate HandleKind, one for the method-too-large error. After
fixing both, the third build (with the helper extraction and -5
sentinel fix) completed in 3m 12s.

## Cumulative stats

- **Cumulative symbols:** 1636 → 1698 (+62)
- **Cumulative PASS:** 4118 → 4223 (+105 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 2 data class types
  (`P2PHostedRegistryQuery`, `P2PHostedRegistryQueryResult`).
  `P2PHostedRegistryInfo` was already in the AOT config from cycle
  113.

## Next candidates

- Cycle 126: `DistributionGridCredentialPolicy` (5+ fields) + any
  remaining grid protocol types. ~30-50 symbols.
- Cycle 127: `P2PTrustedRegistrySource`, `P2PTrustedRegistrySourceStatus`,
  `P2PTrustedImportedAgentInfo`, `P2PAgentListing`. Some fields are
  function-typed (lambda FFI). ~40-60 symbols + lambda work.
- Cycle 128+: P2PHostedRegistryListingStats, P2PHostedRegistryStatus,
  P2PHostedRegistryRpcMessage, DistributionGridCredentialPolicy.
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
- General: hand-build the get path for
  `P2PHostedRegistryListing` (deferred this cycle). Will need a
  recursive "snapshot" serializer approach.
- General: the `optionFieldSetJson` helper pattern can be applied to
  the `optionFieldGetJson` if it grows too large. Currently
  manageable.
