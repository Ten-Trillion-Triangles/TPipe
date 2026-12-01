# Cycle 116 — P2P hosted registry request envelopes

## Scope

40 new TPipe_* exports covering 6 P2P hosted registry request
envelopes:

| Class | Fields exposed | Fields skipped | Symbols |
|---|---|---|---|
| `P2PHostedRegistryPublishRequest` | 2 (Int, Bool) | `listing` (nested `P2PHostedRegistryListing`) | 6 |
| `P2PHostedRegistryUpdateRequest` | 3 (2 String, 1 Int) | `listing` (nested) | 8 |
| `P2PHostedRegistryRenewRequest` | 3 (2 String, 1 Int) | — | 8 |
| `P2PHostedRegistryRemoveRequest` | 2 (2 String) | — | 6 |
| `P2PHostedRegistryGetRequest` | 1 (1 String) | — | 4 |
| `P2PHostedRegistryModerateRequest` | 3 (1 String, 1 enum, 1 String) | — | 8 |
| **Total** | | | **40** |

## Deferred: `listing` nested field

Both `P2PHostedRegistryPublishRequest` and `P2PHostedRegistryUpdateRequest`
have a `listing: P2PHostedRegistryListing` field that is the
top-level entity the request operates on. This nested type has not
yet been exposed as a `HandleKind` (deferred to cycle 118). The
`getListingHandle` / `setListingHandle` pattern from cycles 114/115
will apply once the type is exposed.

This is the same deferral pattern as cycles 113/114: a follow-up
cycle exposes the parent type's HandleKind, then the nested handle
pair slots in.

## Test discipline

The cycle 116 C test initially used `"SUSPENDED"` as a value for
`P2PHostedRegistryModerateRequest.moderationState`. The actual
`P2PHostedModerationState` enum has `ACTIVE`, `PENDING`, `HIDDEN`
(no `SUSPENDED`). The set returned `-5 INVALID_ARGUMENT` as
designed. Fixed to use `HIDDEN`.

This is a good demonstration of the existing invalid-enum error
path. The set call correctly returns -5 with a descriptive message
in the thread-local error store. Caught at the first test run.

## Cumulative stats

- **Cumulative symbols:** 1382 → 1422 (+40)
- **Cumulative PASS:** 3513 → 3602 (+89 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 6 request envelope types plus
  `P2PHostedModerationState` enum (so its `.name` is reachable through
  the existing enum dispatch in `optionFieldGetJson`)

## What this unlocks

These are the request-side envelopes for the hosted registry. Combined
with the request envelopes, the C side can now:
- Construct a `P2PHostedRegistryPublishRequest` with custom
  requestedLeaseSeconds and replaceExisting, then call the existing
  `TPipe_P2PHostedRegistry_publish` (cycle 46+).
- Construct update/renew/remove/get/moderate requests similarly.

The pending `listing` field will be unblocked by cycle 118, which
exposes `P2PHostedRegistryListing`. Once exposed, the same request
envelopes gain the listing handle pair.

## Next candidates

- Cycle 117: Audit data classes (`P2PHostedRegistryAuditRecord`,
  `P2PHostedRegistryAuditQuery`, `P2PHostedRegistryAuditQueryResult`).
  ~20-30 symbols. Smaller batch, no nested types.
- Cycle 118: Expose `P2PHostedRegistryListing` (9 fields + 4 nested
  types) so the deferred `listing` field on Publish/Update requests
  can be handled. Then add the `getListingHandle` / `setListingHandle`
  pair on `P2PHostedRegistryMutationResult` (from cycle 113/114).
  ~50+ symbols, the largest cycle in a while.
- Cycle 119: P2P hosted registry facet types
  (`P2PHostedRegistryFacetRequest`, `P2PHostedRegistryFacetBucket`,
  `P2PHostedRegistryFacetResult`). ~15-20 symbols.
