# Cycle 127 — DistributionGridMemoryPolicy

## Scope

26 new TPipe_* exports covering 1 grid protocol data class:

| Group | Lifecycle | Fields | Symbols |
|---|---|---|---|
| `DistributionGridMemoryPolicy` (11 simple + 1 nested HandleKind) | 2 | 11 × 2 + 2 nested | 26 |
| **Total** | | | **26** |

## Field exposure: 3 @Transient fields handled

`DistributionGridMemoryPolicy` has 3 fields annotated `@kotlinx.serialization.Transient`:

1. `summarizer: ((String) -> String)?` — lambda. **UNEXPOSABLE** —
   exposing function-typed values through the C ABI requires lambda
   FFI (a future cycle).
2. `summaryAgent: P2PInterface?` — Kotlin interface. **UNEXPOSABLE**
   for the same reason: `P2PInterface` isn't a HandleKind (it's an
   interface that all P2P participants implement), and there's no
   obvious C representation. Future lambda-FFI work could expose
   this if a wrapper is created.
3. `truncationSettings: TruncationSettings` — concrete data class
   and a HandleKind. **EXPOSED** as a nested handle pair.

The remaining 11 fields are simple scalars (Int, Boolean) and are
exposed via the standard per-field JSON accessors.

## Test coverage

The new C test `test_distribution_grid_memory_policy_cycle127_lifecycle`
covers:

- 11 default assertions: outboundTokenBudget=8192,
  safetyReserveTokens=256, minimumCriticalBudget=384,
  minimumRecentBudget=256, maxExecutionNotes=8, maxHopRecords=16,
  enableSummarization=false, summaryBudget=1024,
  maxSummaryCharacters=4096, redactContentSections=false,
  redactTraceMetadata=true
- 3 round-trip assertions: outboundTokenBudget, enableSummarization,
  redactContentSections
- 1 nested handle pair test: truncationSettings (default handle is
  non-zero, set then get returns same handle)
- 2 error paths: null handle, NULL_ARGUMENT

## Deferred fields

- `summarizer` (lambda): unexposable without lambda FFI.
- `summaryAgent` (P2PInterface): unexposable without lambda FFI.
- The lambda FFI work is significant — it requires designing a
  C-callable function-pointer type that can wrap Kotlin lambdas,
  plus a handle scheme for managing lambda lifetimes. Deferred to a
  later cycle.

## Build environment note

Build needs ~9-10GB. The first build attempt was killed by
`earlyoom` at 5.5GB free. After killing gradle daemons (~7.5GB
freed), the second build succeeded in 3m 31s.

## Cumulative stats

- **Cumulative symbols:** 1772 → 1798 (+26)
- **Cumulative PASS:** 4304 → 4346 (+42 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 1 data class type
  (DistributionGridMemoryPolicy)

## Next candidates

- Cycle 128: P2PTrustedRegistrySource, P2PTrustedRegistrySourceStatus,
  P2PTrustedImportedAgentInfo, P2PAgentListing. Some fields are
  function-typed (lambda FFI work needed). ~40-60 symbols.
- Cycle 129: DistributionGridRegistryQuery/Result, HandshakeRequest/
  Response, SessionRecord, RpcMessage. ~50-70 symbols.
- Cycle 130: Remaining hosted-registry types (P2PHostedRegistryListingStats
  is already a HandleKind but not wired; P2PHostedRegistryStatus
  similarly; P2PHostedRegistryRpcMessage).
- Lambda FFI: ~30+ function-typed setters across P2P and Manifold
  APIs. This is a significant infrastructure project.
- General: hand-build the get path for `P2PHostedRegistryListing`
  (deferred cycle 125). Will need a recursive "snapshot" serializer
  approach.
- General: the duplicate @CEntryPoint name pattern (cycle 126 latent
  bug) is fragile. A code generator or lint check would prevent
  recurrence.
