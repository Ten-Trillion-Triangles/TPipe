# Cycle 113 — P2P hosted registry status/info/mutation

## Scope

40 new TPipe_* exports covering 3 P2P hosted registry models, with
nested-data-class fields intentionally skipped (see below):

| Class | Fields covered | Fields skipped | Symbols |
|---|---|---|---|
| `P2PHostedRegistryStatus` | 5 (registryName, durableStoreKind, auditEnabled, operatorManaged, lastExpirySweepMillis) | `stats` (nested `P2PHostedRegistryListingStats`) | 12 |
| `P2PHostedRegistryInfo` | 10 (registryName, supportedListingKinds, 3 auth bools, 2 counts, durableStoreKind, auditEnabled, operatorManaged) | `protocolVersion` (nested `DistributionGridProtocolVersion`) | 22 |
| `P2PHostedRegistryMutationResult` | 2 (accepted, rejectionReason) | `listing` and `lease` (nullable nested) | 6 |
| **Total** | | | **40** |

## Why some fields are skipped

The four skipped fields are all nested data classes:

1. `P2PHostedRegistryStatus.stats: P2PHostedRegistryListingStats` —
   same AOT kotlinx-serialization gap as cycle 111's
   `AgentRequest.pcpRequest`. AOT strips the auto-generated
   `*$$serializer` for nested data classes that aren't reachable
   through a static call site, so `Util.serialize` returns `{}` on
   get and silently accepts a no-op on set.

2. `P2PHostedRegistryInfo.protocolVersion: DistributionGridProtocolVersion`
   — same root cause. Hand-building the JSON for this would require
   ~15 lines per direction (get + set) for a class with multiple
   nested fields of its own.

3. `P2PHostedRegistryMutationResult.listing: P2PHostedRegistryListing?` —
   same gap, plus it's a *nullable* nested data class. The right
   approach is handle aliasing (`HandleRegistry.findByTarget`) which
   is a separate cycle of work.

4. `P2PHostedRegistryMutationResult.lease: P2PHostedListingLease?` —
   same as above. The lease class IS already exposed (cycle 112) so
   handle aliasing is feasible, but deferring the aliasing
   infrastructure to a dedicated cycle keeps the work focused.

The four skipped fields together are ~14 symbols. Tracked as a
follow-up cycle: a "nested data class aliasing" cycle that adds
`getStats`/`setStats` etc. plus the underlying handle-aliasing
infrastructure.

## New AOT pattern: List<enum> deserialization

`supportedListingKinds: MutableList<P2PHostedListingKind>` is the
first `List<enum>` field. The existing List dispatch in
`optionFieldSetJson` defaulted to `Util.deserialize<MutableList<String>>`
which can't deserialize enum values.

Added a field-name dispatch in the List branch:
```kotlin
"supportedListingKinds" -> {
    val raw = text.trim().removePrefix("[").removeSuffix("]")
    if (raw.isBlank()) mutableListOf<...>()
    else {
        val result = mutableListOf<...>()
        for (item in raw.split(",")) {
            val name = item.trim().removeSurrounding("\"")
            try { result.add(...valueOf(name)) }
            catch (e: IllegalArgumentException) {
                return -5.also { TpipeNative.setLastError(-5, "Invalid $enumName value: '$name'") }
            }
        }
        result
    }
}
```

The test verifies:
- Default `["AGENT", "GRID_NODE", "GRID_REGISTRY"]` round-trips
- Set/get with `["AGENT"]` round-trips
- Set with `["BOGUS"]` returns `-5 INVALID_ARGUMENT`

This pattern can be extended for other `List<enum>` fields with
similar field-name cases, or generalized via reflection on the
field's declared element type.

## Cumulative stats

- **Cumulative symbols:** 1314 → 1354 (+40)
- **Cumulative PASS:** 3328 → 3413 (+85 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added `com.TTT.P2P.{P2PHostedRegistryStatus,
  P2PHostedRegistryInfo, P2PHostedRegistryMutationResult}`

## Next candidates

- Cycle 114: Handle-aliasing infrastructure for nested data class
  fields. Adds `TPipe_<Parent>_getStats`/`setStats` style accessors
  that return/accept a handle to the nested object rather than JSON.
  Closes the gap on the 4 skipped fields in this cycle and unlocks
  ~30+ similar nested fields across the public surface.
- Cycle 115: P2P hosted registry request/response envelopes
  (`P2PHostedRegistryPublishRequest`, `P2PHostedRegistryUpdateRequest`,
  etc.). Mostly String/Long, ~30-50 symbols.
- Cycle 116: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`). ~20-30 symbols.
