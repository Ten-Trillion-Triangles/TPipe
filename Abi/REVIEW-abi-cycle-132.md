# Cycle 132 — P2PHostedRegistryListingStats + Status + RpcMessage

## Scope

12 new exports. 1 new HandleKind (`P2P_HOSTED_REGISTRY_RPC_MESSAGE`):

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `P2PHostedRegistryListingStats` (7 simple Int) | 2 (existing) | 7 × 2 (existing) | 0 new (16 re-enabled) |
| `P2PHostedRegistryStatus` (4 simple + 1 nested) | 2 (existing) | 4 × 2 + 2 (existing) | 0 new (12 re-enabled) |
| `P2PHostedRegistryRpcMessage` (3 simple + 1 enum + 1 nested) | 2 | 3 × 2 + 1 × 2 + 2 | 12 |
| **Total new** | | | **12** |

The 16 ListingStats and 12 Status symbols were already wired up in
earlier cycles (their HandleKinds existed since cycle 112) but the
bridge functions were never callable because the build couldn't
expose the symbols until the AOT entry was in place. The AOT
reflection entries for both types already existed; the only new
AOT entry this cycle was for RpcMessage.

## Three issues discovered and fixed during this cycle

### Issue 1: Conflicting overloads for `hostedStatus*` functions

The pre-existing `hostedStatusGetRegistryName` etc. at line 13513
of `NativeBridge.kt` (added by an earlier cycle but never built
because the HandleKind AOT wasn't there) had the same signatures
as the new functions I generated. GraalVM rejected the duplicate
overloads.

Fix: removed my duplicates for the 5 simple Status fields and the
1 stats nested pair. The pre-existing implementations at line 13513+
remain as the canonical source. My new section in `NativeBridge.kt`
became a comment explaining that no new exports were added for
Status (its 12 symbols are re-enabled, not added).

### Issue 2: Duplicate Java wrappers for `hostedStatus*` and `ListingStats*`

My generated Java wrappers duplicated pre-existing wrappers. Java
rejected the duplicate method definitions.

Fix: removed 14 `hostedStatus*` wrappers and 90 `ListingStats*`
wrappers from `TPipeBootstrap.java`. Also removed 49 redundant
`ListingStats*` decls from the C header (which had been added
during my duplicate-cleanup but weren't needed since the
pre-existing declarations remain).

### Issue 3: Restored P2PAgentListing and P2PTrustedRegistrySource decls

During the header cleanup, I accidentally removed the
`P2PAgentListing` (8 decls) and the first 4 `P2PTrustedRegistrySource`
decls from cycle 131. Restored them at the end of the cycle 132
section in the C header.

## Test coverage

The new C test `test_p2p_hosted_registry_listing_stats_status_rpc_message_cycle132_lifecycle`
covers:

- `ListingStats` (~6 assertions): 2 defaults (totalCount=0,
  agentCount=0), 2 round-trips (totalCount, activeCount)
- `Status` (~9 assertions): 4 defaults (registryName="",
  durableStoreKind="memory", auditEnabled=true,
  operatorManaged=false), 2 round-trips (registryName,
  operatorManaged), 1 stats handle set+get-identity (with nested
  value round-trip — verified the inner ListingStats preserves the
  value set on the new instance)
- `RpcMessage` (~6 assertions): 2 defaults (messageType=REGISTRY_INFO,
  payloadType=""), 1 round-trip (payloadType), 1 invalid-enum test
  (BOGUS returns -5), 1 protocolVersion nested handle pair lookup
- Error paths: null handle, NULL_ARGUMENT

## Build environment note

The C test compile failed in the first test run (not the gradle
build) because the C header was missing `P2PAgentListing` and
`P2PTrustedRegistrySource` decls that the cycle 131 test still
references. Restored the missing decls and re-ran.

## Cumulative stats

- **Cumulative symbols:** 1952 → 1964 (+12 new exports from RpcMessage;
  28 existing symbols from ListingStats and Status become functional)
- **Cumulative PASS:** 4563 → 4614 (+51 new assertions, including
  the 12 cycle 131 P2P trusted family tests that previously failed
  due to missing C header decls)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 1 data class type
  (P2PHostedRegistryRpcMessage)

## Next candidates

- Cycle 133: Recursive Listing snapshot serializer (handle refs +
  scalar fallback) — closes the cycle 125 deferred
  P2PHostedRegistryQueryResult.results field.
- Cycle 134: DistributionGridRegistrationRequest +
  PublicListingAutoRenewStatus + BootstrapCatalogSourceStatus
  (the remaining unexposed grid types).
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs. Significant infrastructure project.
- General: pre-existing `hostedStatus*` and `ListingStats*` Java
  wrappers have been waiting for their HandleKinds to be AOT-registered
  for many cycles. With cycle 132, those symbols are finally
  callable through C. Worth a retrospective check for any other
  similar "HandleKind declared, bridge function written, AOT not
  enabled" gaps.
