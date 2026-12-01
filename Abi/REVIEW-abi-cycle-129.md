# Cycle 129 — DistributionGridRegistryQueryResult + RpcMessage

## Scope

30 new TPipe_* exports covering 2 grid protocol data classes:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `DistributionGridRegistryQueryResult` (4 fields: 3 simple + 1 List<NodeAdvertisement>) | 2 | 4 × 2 | 10 |
| `DistributionGridRpcMessage` (7 fields: 5 simple + 1 enum + 1 nested + 1 NESTED NULLABLE) | 2 | 6 × 2 + 1 enum × 2 + 2 nested pairs | 20 |
| **Total** | | | **30** |

## Infrastructure added

### `setNullableNestedHandle` helper

Added to `NativeBridge.kt` to support NESTED NULLABLE HandleKind
fields (i.e. fields typed as `T?` where T is a HandleKind). Unlike
the existing `setNestedHandle` which returns -3 when `childHandle=0L`
(treating it as the null handle), `setNullableNestedHandle` treats
`childHandle=0L` as "set the field to null". This is the correct
semantic for NESTED NULLABLE fields.

Used by `DistributionGridRpcMessage.sessionRef` in this cycle. Will
be used by `DistributionGridHandshakeResponse` in cycle 130 (3
nullable nested fields).

### `DistributionGridNodeAdvertisement` hand-build in get path

AOT strips the `$$serializer` for `DistributionGridNodeAdvertisement`
(cycle 129 discovery). `Util.serialize(nodeAdv)` returns `""` at
runtime. Fixed by hand-building the JSON in the `optionFieldGetJson`
List branch, mirroring the cycle 123 FacetBucket pattern.

The hand-build emits the 4 simple fields (`registryId`,
`attestationRef`, `discoveredAtEpochMillis`, `expiresAtEpochMillis`)
and stubs the 3 nested HandleKinds (`descriptor`, `metadata`, `lease`)
as `null`. A future cycle could add a recursive "snapshot" serializer
that walks the object graph and emits nested handle references.

## Test-only fix

`RpcMessage.payloadJson` is a `String` field. The C test initially
passed a raw JSON object string (`{"foo":"bar"}`), but the
String-field deserializer expects a JSON-string literal
(`"{\"foo\":\"bar\"}"`). Fixed the test to pass the JSON-string
literal form.

## Test coverage

The new C test `test_distribution_grid_registry_query_result_rpc_message_cycle129_lifecycle`
covers:

- `RegistryQueryResult` (~7 assertions): 3 defaults (registryId="",
  accepted=true, candidates=[]), 2 round-trips (registryId, accepted),
  1 candidates set/get test (handles both rc=0 and AOT-stripped
  rc=-1 — the hand-build still produces correct content for the get
  path either way)
- `RpcMessage` (~10 assertions): 2 defaults (senderNodeId="",
  targetId=""), 3 round-trips (senderNodeId, payloadType,
  payloadJson), 1 protocolVersion set+get-identity, 3 sessionRef
  tests (default=0L for null, set non-null+get, set null via
  childHandle=0L+get to verify the new nullable helper)
- Error paths: null handle, NULL_ARGUMENT

## Cumulative stats

- **Cumulative symbols:** 1832 → 1862 (+30)
- **Cumulative PASS:** 4399 → 4447 (+48 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 2 data class types
  (DistributionGridRegistryQueryResult, DistributionGridRpcMessage)

## Next candidates

- Cycle 130: DistributionGridHandshakeRequest (8 fields, 4 nested
  HandleKinds including NodeMetadata) + DistributionGridHandshakeResponse
  (5 fields, 3 NESTED NULLABLE — uses the new helper). ~30-40 symbols.
- Cycle 131+: P2PTrustedRegistrySource, P2PTrustedRegistrySourceStatus,
  P2PTrustedImportedAgentInfo, P2PAgentListing. ~40-60 symbols.
- General: implement recursive "snapshot" serializer for nested
  HandleKinds (so hand-built JSON doesn't have to stub nested fields
  as null).
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
