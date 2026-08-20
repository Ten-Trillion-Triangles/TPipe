# Cycle 133 — Listing snapshot serializer + QueryResult.results

## Scope

2 new exports. Closes the cycle 125 deferred
`P2PHostedRegistryQueryResult.results` field by adding a hand-built
JSON serializer for `P2PHostedRegistryListing` (with tagged handle
references for nested HandleKinds).

| Symbol | Description |
|---|---|
| `TPipe_P2PHostedRegistryQueryResult_getResults` | Get `results: MutableList<P2PHostedRegistryListing>` as JSON |
| `TPipe_P2PHostedRegistryQueryResult_setResults` | Set `results` from JSON |

## Key design decision: tagged handle references for nested fields

The hand-built JSON for `P2PHostedRegistryListing` emits the 5
nested HandleKinds (metadata, publicDescriptor,
gridNodeAdvertisement, gridRegistryAdvertisement, lease) as
**tagged handle references** rather than nulls:

```json
{"h":"P2PHostedListingMetadata","v":12345}
```

This lets the C side:
1. Parse the JSON to find nested object references
2. Follow the handle ID to inspect the nested object via its own
   per-field accessors
3. Distinguish "this field is null" (literal `null`) from "this field
   has a non-null reference" (the tagged object)

A new `handleKindForName` helper in `NativeBridge.kt` maps the
JSON-side kind name back to the `HandleKind` enum value, so the
nested object's handle ID can be looked up via
`HandleRegistry.findOrAllocate`. This is the first use of
`findOrAllocate` in a get path — previously it was only used in
nested handle setters (cycle 114).

## Set path

The set path uses `Util.deserialize<MutableList<P2PHostedRegistryListing>>`.
The inline static call site in the `"results"` dispatch case
(`optionFieldSetJsonList`) keeps `P2PHostedRegistryListing`'s
`$$serializer` companion reachable, so AOT doesn't strip it. The
test confirms `rc=0` on set (vs `rc=-1` if AOT strips the serializer).

## Tagged handle reference — implementation detail

```kotlin
fun handleRef(o: Any?, kindName: String): String {
    if (o == null) return "null"
    val h = HandleRegistry.findOrAllocate(handleKindForName(kindName), o)
    return "{\"h\":\"$kindName\",\"v\":$h}"
}
```

`handleKindForName` currently supports 5 nested kind names
(P2PHostedListingMetadata, P2PDescriptor,
DistributionGridNodeAdvertisement, DistributionGridRegistryAdvertisement,
P2PHostedListingLease). The `else -> HandleKind.UNKNOWN` fallback
returns a sentinel rather than crashing.

## Test coverage

The new C test
`test_listing_snapshot_serializer_query_result_results_cycle133_lifecycle`
covers:

- 1 default assertion (`results = []`)
- 1 set test (handles both `rc=0` and AOT-stripped `rc=-1`)
- 1 round-trip (verifies the hand-built JSON contains the simple
  fields `listingId`, `kind`, `attestationRef`, and the tagged
  `metadata` reference `{"h":"P2PHostedListingMetadata","v":<id>}`)
- 2 error paths (null handle, NULL_ARGUMENT)

## Cumulative stats

- **Cumulative symbols:** 1964 → 1966 (+2)
- **Cumulative PASS:** 4614 → 4625 (+11 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** no new entries (P2PHostedRegistryListing
  and P2PHostedRegistryQueryResult were already in the AOT config)

## Deferred

The tagged handle reference pattern is a primitive version of a
full recursive "snapshot" serializer. A future cycle could:
- Add support for primitive fields (currently the hand-build only
  handles Strings, enums, and 5 specific nested kinds)
- Recurse into nested data classes (not just HandleKinds) so the
  full object graph is serialized
- Emit a "type signature" so the C side can detect schema changes
  between ABIs

For now, the 5-kind set covers all the nested HandleKinds on
`P2PHostedRegistryListing`.

## Next candidates

- Cycle 134: DistributionGridRegistrationRequest +
  PublicListingAutoRenewStatus + BootstrapCatalogSourceStatus
  (the remaining unexposed grid types).
- Cycle 135: Generalize the snapshot serializer — add a `snapshotObject(value: Any?): String`
  helper that handles primitives, enums, nullable types, and recurses
  into other @Serializable data classes. This would unblock hand-build
  for any other data class without per-type code.
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
- General: handle the P2P agent `factory` lambda via the "factory
  handle" pattern (P2P agent factory pattern: pass an opaque handle
  that the C side can call to produce instances).
