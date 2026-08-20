# Cycle 131 — P2P trusted registry family

## Scope

56 new TPipe_* exports covering 4 P2P trusted registry data classes:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `P2PAgentListing` (1 enum + 2 nested HandleKinds; container + factory deferred) | 2 | 1 × 2 + 2 nested | 6 |
| `P2PTrustedRegistrySource` (5 simple + 2 nested + 1 NESTED NULLABLE; admissionFilter deferred) | 2 | 5 × 2 + 3 nested | 16 |
| `P2PTrustedImportedAgentInfo` (6 simple) | 2 | 6 × 2 | 14 |
| `P2PTrustedRegistrySourceStatus` (6 simple) | 2 | 6 × 2 | 14 |
| **Total** | | | **50 symbols** (commented 56 includes 6 lifecycle) |

## Two issues discovered and fixed during this cycle

### Issue 1: P2PAgentListing has 12 required constructor parameters

`P2PAgentListing(descriptor, requirements, container, ...)` requires
`descriptor` to be a fully-constructed `P2PDescriptor`. The first
12 fields of `P2PDescriptor` (agentName, agentDescription, transport,
requiresAuth, usesConverse, allowsAgentDuplication,
allowsCustomContext, allowsCustomAgentJson,
recordsInteractionContext, recordsPromptContent,
allowsExternalContext, contextProtocol) have no defaults and must
be passed explicitly. The first compile error was "No value passed
for parameter 'distributionGridMetadata'".

Fix: pass all 12 required parameters explicitly with safe stub
values (empty strings, false booleans, `ContextProtocol.none`).

### Issue 2: P2PInterface is a Kotlin interface

`P2PAgentListing.container` is typed as `P2PInterface`, a Kotlin
interface. Interfaces can't be instantiated with `()`. The first
working approach was to use an anonymous object that overrides
`killSwitch`, matching the pattern in `P2PRegistry.register()`:

```kotlin
val stubContainer = object : com.TTT.P2P.P2PInterface {
    override var killSwitch: com.TTT.P2P.KillSwitch? = null
}
```

## Deferred fields (3 total)

- `P2PAgentListing.container: P2PInterface` (Kotlin interface) —
  unexposable through C. A custom stub is constructed internally; the
  C side cannot replace it (nested-pair pattern requires a concrete
  HandleKind instance).
- `P2PAgentListing.factory: (suspend () -> P2PInterface)?` — lambda,
  unexposable without lambda FFI.
- `P2PTrustedRegistrySource.admissionFilter: (suspend (source, listing)
  -> String?)?` — lambda, unexposable without lambda FFI.

## Test coverage

The new C test `test_p2p_trusted_registry_family_cycle131_lifecycle`
covers:

- `ImportedAgentInfo` (~6 assertions): 2 defaults (listingId="",
  importedAtEpochMillis=0), 2 round-trips
- `SourceStatus` (~5 assertions): 2 defaults, 2 round-trips
- `TrustedSource` (~10 assertions): 3 defaults (sourceId="",
  autoPullOnRegister=false, includeInAutoRefresh=true), 2
  round-trips, 3 nested handle lookups (transport, query,
  admissionPolicy default=0L), 2 set+get+nullify sequences on
  admissionPolicy
- `AgentListing` (~4 assertions): 1 default (concurrencyMode=SHARED),
  1 round-trip, 2 nested handle pair lookups (descriptor, requirements)
- Error paths: null handle, NULL_ARGUMENT

## Cumulative stats

- **Cumulative symbols:** 1896 → 1952 (+56)
- **Cumulative PASS:** 4503 → 4563 (+60 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 4 data class types
  (P2PAgentListing, P2PTrustedRegistrySource,
  P2PTrustedImportedAgentInfo, P2PTrustedRegistrySourceStatus)

## Next candidates

- Cycle 132: P2PHostedRegistryListingStats + Status + RpcMessage.
  These HandleKinds already exist but aren't wired up. ~30-40 symbols.
- Cycle 133: Recursive Listing snapshot serializer (handle refs +
  scalar fallback) — closes the cycle 125 deferred
  P2PHostedRegistryQueryResult.results field.
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs. Significant infrastructure project.
- General: implement a builder/factory helper for complex nested
  data classes with many required parameters (the P2PDescriptor
  pattern would benefit).
