# Cycle 130 — DistributionGridHandshakeRequest + Response

## Scope

34 new TPipe_* exports covering 2 grid protocol data classes that
close the grid RPC envelope surface:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `DistributionGridHandshakeRequest` (8 fields: 4 simple + 2 List + 4 nested) | 2 | 5 × 2 + 4 nested | 22 |
| `DistributionGridHandshakeResponse` (5 fields: 2 simple + 3 NESTED NULLABLE) | 2 | 2 × 2 + 3 nullable nested | 12 |
| **Total** | | | **34** |

## No issues this cycle

The first build attempt succeeded. The
`setNullableNestedHandle` helper added in cycle 129 worked out of
the box for the 3 NESTED NULLABLE fields on `HandshakeResponse`
(`negotiatedProtocolVersion`, `negotiatedPolicy`, `sessionRecord`).
The 4 non-nullable nested fields on `HandshakeRequest` used the
existing `setNestedHandle` / `getNestedHandle` helpers.

## Test coverage

The new C test `test_distribution_grid_handshake_request_response_cycle130_lifecycle`
covers:

- `HandshakeRequest` (~12 assertions): 5 defaults (requesterNodeId="",
  registryId="", supportedProtocolVersions=[...], acceptedTransports=[Tpipe],
  requestedSessionDurationSeconds=3600), 3 round-trips (requesterNodeId,
  registryId, requestedSessionDurationSeconds), 4 nested handle pair
  lookups, 1 set+get-identity test on tracePolicy
- `HandshakeResponse` (~10 assertions): 2 defaults (accepted=false,
  rejectionReason=""), 3 nested-nullable defaults (all 0L = null),
  1 round-trip (accepted), 2 set+get+nullify sequences on
  negotiatedPolicy and sessionRecord
- Error paths: null handle, NULL_ARGUMENT

## Cumulative stats

- **Cumulative symbols:** 1862 → 1896 (+34)
- **Cumulative PASS:** 4447 → 4503 (+56 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 2 data class types
  (DistributionGridHandshakeRequest, DistributionGridHandshakeResponse)

## Next candidates

- Cycle 131+: P2PTrustedRegistrySource, P2PTrustedRegistrySourceStatus,
  P2PTrustedImportedAgentInfo, P2PAgentListing. Some fields are
  function-typed (lambda FFI work needed). ~40-60 symbols.
- Cycle 132: P2PHostedRegistryListingStats + Status + RpcMessage.
  These HandleKinds already exist but aren't wired up. ~30-40 symbols.
- General: implement recursive "snapshot" serializer for nested
  HandleKinds (so hand-built JSON doesn't have to stub nested fields
  as null).
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
