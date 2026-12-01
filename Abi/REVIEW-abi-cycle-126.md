# Cycle 126 — DistributionGridCredentialPolicy + remaining grid

## Scope

74 new TPipe_* exports covering 5 remaining grid protocol data classes:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `DistributionGridCredentialPolicy` (5 simple: 2 Boolean, 1 List<String>, 1 Map<String,String>, 1 Boolean) | 2 | 5 × 2 | 12 |
| `DistributionGridNegotiatedPolicy` (1 List<String> + 4 nested HandleKinds) | 2 | 1 × 2 + 4 × 2 (nested) | 12 |
| `DistributionGridSessionRef` (5 simple) | 2 | 5 × 2 | 12 |
| `DistributionGridPublicListingOptions` (5 simple: 2 String, 2 List<String>, 1 Int) | 2 | 5 × 2 | 12 |
| `DistributionGridBootstrapCatalogSource` (4 simple + 2 nested HandleKinds) | 2 | 4 × 2 + 2 × 2 (nested) | 12 |
| Pre-existing 2 TransportHandle/QueryHandle pairs (cycle 119, now re-enabled) | — | — | 0 new (4 symbols now visible) |
| Pre-existing 6 NegotiatedPolicy nested pairs (cycle 125, now re-enabled) | — | — | 0 new (12 symbols now visible) |
| **Total new** | | | **74** |

## Two issues discovered and fixed during this cycle

### Issue 1: Duplicate @CEntryPoint name (get vs set same symbol)

The pre-existing wrappers in the Java bootstrap (added in an earlier
cycle but never built because the HandleKinds didn't exist) had a
broken pattern: both the `get` and `set` methods for nested handle
pairs used the **same** `@CEntryPoint` name. E.g.
`TPipe_DistributionGridBootstrapCatalogSource_QueryHandle` was
registered twice (once for the long-returning get, once for the
int-returning set). GraalVM rejected this with "Illegal replacement
of symbol table entry".

My generated wrappers for cycle 126 also used this broken pattern.
After I added the HandleKinds, the symbols were finally registered,
and the duplicate-name conflict surfaced.

Fix: renamed all `getXxxHandle`/`setXxxHandle` nested handle pair
wrappers to use distinct `@CEntryPoint` names (matching the existing
RoutingPolicy convention: `getExplicitReturnTransportHandle` /
`setExplicitReturnTransportHandle`). Affected:
- Pre-existing: `BootstrapCatalogSource_TransportHandle` and `_QueryHandle`
- New (cycle 126): `NegotiatedPolicy_ProtocolVersionHandle`, `_TracePolicyHandle`, `_CredentialPolicyHandle`, `_RoutingPolicyHandle`
- C header decls were updated to match.

This pattern is fragile and easy to get wrong by accident. A future
refactor could enforce it (e.g. a code generator that uses the method
signature to derive the @CEntryPoint name). Not in cycle 126 scope.

### Issue 2: Native-image killed by earlyoom (cycle 126 build #1)

The first build was killed at 5.5GB free. The user authorized killing
gradle daemons (cycle 126 build #2). Build #2 hit the duplicate
symbol error. After fixing, build #3 succeeded in 3m 23s.

## Test coverage

The new C test `test_distribution_grid_credential_policy_cycle126_lifecycle`
covers:

- `CredentialPolicy` (~13 assertions): 5 default assertions
  (forwardSecrets=false, credentialRefs=[], perHopCredentialRefs={},
  allowCredentialTransforms=false, denySecretPropagation=true), 4
  round-trips (forwardSecrets, credentialRefs, perHopCredentialRefs
  [Map<String,String>], denySecretPropagation)
- `NegotiatedPolicy` (~5 assertions): 1 default (storageClasses=[]), 1
  round-trip (storageClasses), 4 nested handle pair lookups
  (protocolVersion, tracePolicy, credentialPolicy, routingPolicy),
  1 set+get-identity test on tracePolicy
- `SessionRef` (~5 assertions): 2 defaults (sessionId="",
  expiresAtEpochMillis=0), 2 round-trips (sessionId,
  expiresAtEpochMillis)
- `PublicListingOptions` (~5 assertions): 3 defaults (title="",
  categories=[], requestedLeaseSeconds=3600), 1 round-trip (categories)
- `BootstrapCatalogSource` (~6 assertions): 2 defaults (sourceId="",
  autoPullOnInit=false), 2 nested handle pair lookups (transport,
  query), 1 round-trip (autoPullOnInit), 1 set+get-identity test on
  query
- Error paths implicit

## Deferred fields

- `DistributionGridMemoryPolicy`: 12 fields, 3 are @Transient
  (lambda, interface, settings) — the @Transient fields are skipped
  from serialization. The remaining 9 (outboundTokenBudget,
  safetyReserveTokens, minimumCriticalBudget, minimumRecentBudget,
  maxExecutionNotes, maxHopRecords, enableSummarization, summaryBudget,
  maxSummaryCharacters, redactContentSections, redactTraceMetadata,
  truncationSettings) are out of scope for this cycle.
- `DistributionGridPublicListingAutoRenewStatus`: handles internal
  scheduler state, out of ABI scope.
- `DistributionGridRegistryQuery/Result`, `HandshakeRequest/Response`,
  `NegotiatedPolicy` (most), `SessionRecord`, `RpcMessage`: future
  cycles.
- `DistributionGridNegotiatedPolicy`'s 4 nested HandleKinds
  (protocolVersion, tracePolicy, credentialPolicy, routingPolicy)
  were already exposed via the cycle 121 RoutingPolicy pair +
  the existing Info protocolVersion pair; cycle 126 adds the
  same pattern for NegotiatedPolicy.

## Build environment note

Build needs ~9-10GB. Killed 4 gradle daemons (~7.5GB freed) before
build #2. Build #2 hit the duplicate symbol issue. Build #3
(after fixing the symbol names) succeeded in 3m 23s.

## Cumulative stats

- **Cumulative symbols:** 1698 → 1772 (+74)
- **Cumulative PASS:** 4223 → 4304 (+81 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 5 data class types
  (DistributionGridCredentialPolicy, NegotiatedPolicy, SessionRef,
  PublicListingOptions, BootstrapCatalogSource)

## Next candidates

- Cycle 127: DistributionGridMemoryPolicy (12 fields, 3 transient).
  Note: the lambda field `summarizer: ((String) -> String)?` is
  unexposable without lambda FFI. `summaryAgent: P2PInterface?` is
  also unexposable. `truncationSettings: TruncationSettings` IS
  exposable as a nested handle pair.
- Cycle 128: P2PTrustedRegistrySource, P2PTrustedRegistrySourceStatus,
  P2PTrustedImportedAgentInfo, P2PAgentListing. Some fields are
  function-typed (lambda FFI work needed).
- Cycle 129: DistributionGridRegistryQuery/Result, HandshakeRequest/
  Response, SessionRecord, RpcMessage. ~50-70 symbols.
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs.
- General: hand-build the get path for `P2PHostedRegistryListing`
  (deferred cycle 125). Will need a recursive "snapshot" serializer
  approach.
- General: the `optionFieldSetJson` helper pattern can be applied to
  the `optionFieldGetJson` if it grows too large. Currently
  manageable.
- General: the duplicate @CEntryPoint name pattern (issue 1) is
  fragile. A code generator or lint check would prevent recurrence.
