# Cycle 112 — P2P hosted registry models

## Scope

40 new TPipe_* exports covering three P2P hosted-registry data
classes that were the next simplest to expose after cycle 111:

| Class | Fields | Symbols |
|---|---|---|
| `com.TTT.P2P.P2PHostedRegistryListingStats` | 7 var (Int) | 16 |
| `com.TTT.P2P.P2PHostedListingLease` | 5 var (3 String + 1 Long + 1 Bool) | 12 |
| `com.TTT.P2P.P2PHostedListingMetadata` | 7 var (2 String + 2 List<String> + 1 enum + 2 Long) | 12 |
| **Total** | | **40** |

The cumulative symbol delta in the .so was +46 (1268 → 1314); the
extra 6 come from the C test re-registering shared assertion
infrastructure symbols that were previously only counted at the
@CEntryPoint layer.

## Implementation

Same per-field pattern as cycles 110/111: `*_create`/`*_release` for
lifecycle plus one `TPipe_<Class>_<Field>` symbol per field.
Setters exposed for all `var` fields. Reuses `optionFieldGetJson` /
`optionFieldSetJson` (cycle 108) and `releaseByKind` (cycle 111).

No AOT issues this cycle — all three classes are simple enough
that the existing serializer paths (String → JSON-quoted,
Number → toString, Boolean → toString, List<String> → hand-built
JSON array, enum → name) handle every field. The enum
`P2PHostedListingVisibility` was added to `reachability-metadata.json`
to keep its `name` reachable through the existing enum dispatch.

## Cumulative stats

- **Cumulative symbols:** 1268 → 1314 (+46)
- **Cumulative PASS:** 3211 → 3328 (+117 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added `com.TTT.P2P.{P2PHostedRegistryListingStats,
  P2PHostedListingLease, P2PHostedListingMetadata, P2PHostedListingVisibility}`

## Next candidates

- Cycle 113: `P2PHostedRegistryStatus` (6 fields, has a nested
  `P2PHostedRegistryListingStats` which is now exposed), `P2PHostedRegistryInfo`
  (10+ fields), `P2PHostedRegistryMutationResult` (4 fields, has nullable
  nested types). ~30-40 symbols.
- Cycle 114: P2P hosted registry request/response envelopes
  (`P2PHostedRegistryPublishRequest`, `P2PHostedRegistryUpdateRequest`,
  `P2PHostedRegistryRenewRequest`, `P2PHostedRegistryRemoveRequest`,
  `P2PHostedRegistryGetRequest`, `P2PHostedRegistryModerateRequest`).
  ~30-50 symbols.
- Cycle 115: Audit data classes
  (`P2PHostedRegistryAuditRecord`, `P2PHostedRegistryAuditQuery`,
  `P2PHostedRegistryAuditQueryResult`). ~20-30 symbols.
- Long term: Kotlin lambda FFI unblocks ~30+ function-typed setters
  across P2P trusted registry source, AgentRequest factory, and
  Manifold hooks.
