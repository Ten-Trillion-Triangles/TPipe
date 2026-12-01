# Cycle 128 — DistributionGridRegistryQuery + SessionRecord

## Scope

34 new TPipe_* exports covering 2 grid protocol data classes (a
subset of the originally-suggested 6 types):

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `DistributionGridRegistryQuery` (7 fields: 1 List<Transport> + 3 List<String> + 2 scalars + 1 Boolean) | 2 | 7 × 2 | 16 |
| `DistributionGridSessionRecord` (8 fields: 6 simple + 2 nested HandleKinds) | 2 | 6 × 2 + 2 nested pairs | 18 |
| **Total** | | | **34** |

## Two issues discovered and fixed during this cycle

### Issue 1: Native-image killed by earlyoom (3 retries)

The first 3 build attempts were killed at 5.5GB free. The system
had 50GB used / 14GB available due to stale gradle/Kotlin compile
daemons that kept respawning. After killing 4 GradleDaemon
processes and 1 KotlinCompileDaemon (which together freed ~24GB),
the build completed in 2m 51s. The user authorized the additional
cleanup.

### Issue 2: Missing "acceptedTransports" dispatch case

The first test run had 1 FAIL: invalid enum test for
`setAcceptedTransports` returned 0 (success) instead of -5. The
dispatch table in `optionFieldSetJsonList` had a case for
`"supportedTransports"` (List<Transport> on
DistributionGridNodeMetadata, cycle 122) but not for
`"acceptedTransports"` (List<Transport> on RegistryQuery, cycle
128). The new field fell through to the default
`Util.deserialize<MutableList<String>>` branch, which accepted the
invalid enum name as a generic string.

Fix: added `"acceptedTransports"` case to the dispatch, mirroring
the `"supportedTransports"` pattern (hand-parse enum, return -5 on
`IllegalArgumentException`).

## Deferred types (separate cycles)

- `DistributionGridRegistryQueryResult` (4 fields, candidates is
  `List<DistributionGridNodeAdvertisement>` — AOT-stripped
  serializer, needs hand-build in get path)
- `DistributionGridHandshakeRequest` (8 fields, 4 nested HandleKinds
  including `DistributionGridNodeMetadata` — needs more
  nested-pair work)
- `DistributionGridHandshakeResponse` (5 fields, 3 NESTED NULLABLE
  HandleKinds — requires new `setNullableNestedHandle` helper
  that accepts childHandle=0L to mean "set to null")
- `DistributionGridRpcMessage` (7 fields, 1 nested + 1 NESTED
  NULLABLE — same nullable helper)

## Test coverage

The new C test `test_distribution_grid_registry_query_session_record_cycle128_lifecycle`
covers:

- `RegistryQuery` (~13 assertions): 7 defaults (all 4 List<*>
  default `[]`, requireHealthy=true, freshnessWindowSeconds=0), 4
  round-trips (registryIds, acceptedTransports, requireHealthy,
  freshnessWindowSeconds), 1 invalid-enum returns -5
- `SessionRecord` (~7 assertions): 3 defaults (sessionId="",
  expiresAtEpochMillis=0, invalidated=false), 2 round-trips
  (sessionId, invalidated), 2 nested handle pair lookups
  (negotiatedProtocolVersion, negotiatedPolicy), 1 set+get-identity
  test on negotiatedPolicy
- Error paths: null handle, NULL_ARGUMENT

## Build environment note

Build needs ~9-10GB. The user authorized killing additional
Gradle daemons and the stale Kotlin compile daemon that was holding
~16GB. After cleanup, available memory went from 14GB → 40GB and
the build completed normally.

## Cumulative stats

- **Cumulative symbols:** 1798 → 1832 (+34)
- **Cumulative PASS:** 4346 → 4399 (+53 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 2 data class types
  (DistributionGridRegistryQuery, DistributionGridSessionRecord)

## Next candidates

- Cycle 129: DistributionGridRegistryQueryResult + RpcMessage.
  RegistryQueryResult needs a hand-build for List<NodeAdvertisement>
  in the get path; RpcMessage has 1 nested nullable requiring the
  new helper.
- Cycle 130: DistributionGridHandshakeRequest + HandshakeResponse.
  4 nested HandleKinds on Request; 3 nullable nested on Response
  (requires `setNullableNestedHandle` helper).
- Cycle 131+: P2PTrustedRegistrySource, P2PTrustedRegistrySourceStatus,
  P2PTrustedImportedAgentInfo, P2PAgentListing. ~40-60 symbols.
- General: implement the `setNullableNestedHandle` helper for
  cycle 130's nullable nested fields.
- General: hand-build the get path for `P2PHostedRegistryListing`
  (deferred cycle 125) and `List<DistributionGridNodeAdvertisement>`
  (deferred cycle 129).
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
