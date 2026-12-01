# Cycle 114 — Nested handle-aliasing infrastructure

## Scope

14 new TPipe_* exports introducing a new pattern: nested data class
fields exposed as **stable handles** rather than JSON blobs.

| Group | Symbols | Purpose |
|---|---|---|
| `DistributionGridProtocolVersion` (3 Int + 2 lifecycle) | 8 | Expose the type so `P2PHostedRegistryInfo.protocolVersion` can return a handle |
| `getStatsHandle` / `setStatsHandle` (P2PHostedRegistryStatus.stats) | 2 | First nested-field handle pair |
| `getProtocolVersionHandle` / `setProtocolVersionHandle` (P2PHostedRegistryInfo.protocolVersion) | 2 | Nested-field handle pair |
| `getLeaseHandle` / `setLeaseHandle` (P2PHostedRegistryMutationResult.lease) | 2 | Nested-field handle pair |
| **Total** | **14** | |

## The new pattern: handle aliasing

For a parent's nested data class field, the C side now has two ways
to read and write it:

1. **As JSON** (existing): `getStats(buf, &sz)` / `setStats(json)` —
   cycles 110/111/112/113, hits AOT kotlinx-serialization limits for
   some types and never round-trips objects.

2. **As a handle** (new): `getStatsHandle()` returns a `tpipe_handle_t`
   that aliases the parent's nested object. The C side then uses the
   existing per-field setters on that handle (e.g.
   `TPipe_P2PHostedRegistryListingStats_setTotalCount`) to mutate
   the same object. Identity is **stable** — a second `getStatsHandle`
   returns the same handle so the C side can detect it's the same
   object across calls.

The setter `setStatsHandle(parent, child)` replaces the parent's
nested field with the child handle's target object. Subsequent
getters return that child's handle (stable identity preserved).

## Implementation: `findOrAllocate` in `HandleRegistry`

```kotlin
fun findOrAllocate(kind: HandleKind, target: Any): TpipeHandle {
    val existing = findByTarget(target)
    if (existing != null) return existing.handle
    return allocate(kind, target)
}
```

This is the single primitive that makes the whole pattern work. The
first call for a given Kotlin object allocates a handle; subsequent
calls (including from other accessors that reference the same
nested object) return the same handle.

## Two generic helpers in `NativeBridge`

- `getNestedHandle(parent, parentKind, fieldName, fieldKind)`: uses
  reflection to read the parent's field, returns a handle aliasing
  the nested object (or 0 if the field is null).
- `setNestedHandle(parent, parentKind, fieldName, childHandle)`:
  uses reflection to write the child handle's target object into
  the parent's field. Returns -1 on type mismatch, -2 on invalid
  handle, -3 on null handle, -7 if PIPE feature is disabled.

The setter does a **reference aliasing** rather than a deep copy:
the parent's field now points to the same Kotlin object as the child
handle. Subsequent mutations via the child handle are visible on
the parent because they share the reference.

## Test coverage

The cycle 114 test verifies:
- `DistributionGridProtocolVersion` 3 Int fields + lifecycle
- `P2PHostedRegistryStatus.stats`:
  - First get returns a non-zero handle
  - Second get returns the same handle (stable identity)
  - Mutating the child via `setTotalCount("999")` is visible via
    `getTotalCount` on the same handle (reference aliasing works)
  - `setStatsHandle(newStats)` then `getStatsHandle` returns newStats
    (identity preserved across replacement)
- `P2PHostedRegistryInfo.protocolVersion`:
  - Get returns non-zero handle
  - Mutating via child handle works
- `P2PHostedRegistryMutationResult.lease`:
  - Default `lease = null` returns 0
  - `setLeaseHandle(newLease)` then `getLeaseHandle` returns newLease
- Error paths: null handle returns -3, invalid handle returns 0

## Cumulative stats

- **Cumulative symbols:** 1354 → 1368 (+14)
- **Cumulative PASS:** 3413 → 3467 (+54 new assertions)
- **Cumulative FAIL:** 0
- **New infrastructure:** `HandleRegistry.findOrAllocate` + two
  generic nested-handle helpers in `NativeBridge`

## What this unlocks

The pattern works for **any** parent's nested data class field where
the nested type has its own HandleKind. Cycle 113 deferred 4 such
fields; this cycle closes 3 of them. Cycle 115+ can apply the same
pattern to:
- `P2PDescriptor.getSettings` / `.getTokenBudget` (nested data classes
  already exposed in cycles 9/105)
- `Manifold.getWorkers` (list of Worker handles — already a HandleKind)
- Any other `parent.field: NestedDataClass` where the nested type is
  reachable through the HandleKind registry

The deferred field from cycle 113 — `P2PHostedRegistryMutationResult.listing`
(type `P2PHostedRegistryListing?`, 9 fields with 4 nullable nested
types) — needs the type itself to be exposed first, then can use
this same pattern.

## Next candidates

- Cycle 115: Apply the handle-aliasing pattern to 5+ more nested
  fields (P2PDescriptor settings, Manifold worker handles, Junction
  binding slots — all of these already have a HandleKind for the
  nested type). ~20-30 symbols, mostly the 2-symbol nested pairs.
- Cycle 116: Expose `P2PHostedRegistryListing` (9 fields + 4 nested)
  so cycle 115 can also handle the deferred `listing` field.
- Cycle 117: P2P hosted registry request/response envelopes
  (`P2PHostedRegistryPublishRequest` etc.), ~30-50 symbols.
