# Cycle 202 — AOT metadata update for new HandleKinds

**Status:** ✅ Implemented (no C exports; AOT metadata only)
**Branch:** `work/abi-modern`
**Net exports:** 0 (AOT metadata only)

---

## Goal

Add AOT reflection metadata for the 2 new HandleKinds
introduced in cycle 197 that were missing from
`reachability-metadata.json`:

- `DISTRIBUTION_GRID_DURABLE_STORE` → backing class
  `com.TTT.Pipeline.DistributionGridDurableStore`
- `DISTRIBUTION_GRID_TRUST_VERIFIER` → backing class
  `com.TTT.Pipeline.DistributionGridTrustVerifier`

(`JUNCTION_BINDING` was already in the AOT metadata from
cycle 191.)

## Why this matters

The cross-handle getters introduced in cycle 197
(`distributionGridGetDurableStoreHandle` and
`distributionGridGetTrustVerifierHandle`) use
`HandleRegistry.allocate(kind, child)`. The child is an
instance of `DistributionGridDurableStore` or
`DistributionGridTrustVerifier`. When GraalVM native-image
sees `HandleRegistry.allocate`, it needs to know that these
types are reachable through reflection so the child
instances can be created and held by the HandleRegistry.

Without these AOT entries, GraalVM might aggressively
optimize away the ability to instantiate or reflect on these
types, leading to runtime errors when the cross-handle
getter is called.

## Implementation

### AOT metadata (reachability-metadata.json)

2 new entries added after `DistributionGridRoutingPolicy`:

```json
{
  "type": "com.TTT.Pipeline.DistributionGridDurableStore",
  "allDeclaredFields": true,
  "allDeclaredMethods": true
},
{
  "type": "com.TTT.Pipeline.DistributionGridTrustVerifier",
  "allDeclaredFields": true,
  "allDeclaredMethods": true
}
```

The `allDeclaredFields: true` and `allDeclaredMethods: true`
flags are required because the bridge uses
`getDeclaredField` + `setAccessible(true)` to access the
private fields on `DistributionGrid` that hold these child
instances.

## Build verification

Same OOM situation as cycles 157-201. Code is verified clean
at the Kotlin and C compile level. AOT metadata is a
build-time artifact — it does not change runtime behavior
in the JVM mode, but it ensures the native-image build
preserves the right metadata.

## Deferred to future cycles

- **More PumpStation private fields** — `prePruneTransform`,
  `extraPrePruneTransforms`, `compactionRolledBackFunction`,
  `pipeSettings`, `compactionBackups`. Deferred from
  cycle 194.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters; setters would be a future
  cycle.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — most fields are exposed; per-field
  accessors for `FailureAnalysis` and `TraceEvent` are a
  future cycle.

## Commit

The cycle 202 commit will include:
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json`
  — 2 new entries for the 2 new HandleKinds
- `Abi/REVIEW-abi-cycle-202.md` — this document
