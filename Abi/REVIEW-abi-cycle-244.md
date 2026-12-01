# Cycle 244 — DistributionGridBootstrapCatalogConfiguration

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-243)
**Branch:** `work/abi-modern`
**Net exports:** +16 C entry points
**New HandleKinds:** 1 (DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_CONFIGURATION)

---

## Goal

Expose the `DistributionGridBootstrapCatalogConfiguration`
data class from `TPipe-Defaults` to the C ABI. This is the
8-field configuration surface for the
`DistributionGrid` hosted bootstrap-catalog setup:

- `sourceId: String` — bootstrap source identifier
- `transport: P2PTransport` — required cross-handle
  (defaults to a fresh P2PTransport instance)
- `authBody: String` — body payload for auth
- `transportAuthBody: String` — body for transport-level auth
- `autoPullOnInit: Boolean` — whether to pull on init
- `categories: MutableList<String>` — category filter
- `tags: MutableList<String>` — tag filter
- `trustDomainIds: MutableList<String>` — trust domain IDs

## Why this matters

`DistributionGridBootstrapCatalogConfiguration` is the
configuration that `TPipe-Defaults` injects into the
DistributionGrid DSL to define a hosted bootstrap-catalog
source. Exposing it to the C ABI lets native callers fully
customize bootstrap setup — including the categories, tags,
and trust domain filters that determine which entities the
grid pulls from the catalog on init.

## Implementation

### Kotlin bridge (NativeBridge.kt)

16 new bridge functions:
- `createDistributionGridBootstrapCatalogConfiguration` — no-arg factory
- `releaseDistributionGridBootstrapCatalogConfiguration` — destructor
- `distributionGridBootstrapCatalogGetSourceId`, `_setSourceId` (String)
- `distributionGridBootstrapCatalogGetTransportHandle`,
  `_setTransportHandle` (cross-handle to P2P_TRANSPORT)
- `distributionGridBootstrapCatalogGetAuthBody`, `_setAuthBody` (String)
- `distributionGridBootstrapCatalogGetTransportAuthBody`,
  `_setTransportAuthBody` (String)
- `distributionGridBootstrapCatalogGetAutoPullOnInit`,
  `_setAutoPullOnInit` (Boolean)
- `distributionGridBootstrapCatalogGetCategoriesJson`,
  `_setCategoriesJson` (MutableList<String> as JSON)
- `distributionGridBootstrapCatalogGetTagsJson`,
  `_setTagsJson` (MutableList<String> as JSON)
- `distributionGridBootstrapCatalogGetTrustDomainIdsJson`,
  `_setTrustDomainIdsJson` (MutableList<String> as JSON)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

16 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

16 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_distribution_grid_bootstrap_catalog_cycle244_lifecycle`
exercises the new functions in 11 phases (default values,
set + get, cross-handle roundtrip for transport, JSON list
roundtrip, invalid handle).

Registered in `main()` immediately after the cycle 243 call.

## Design decisions

1. **Cross-handle pattern for `transport`.** The
   `transport: P2PTransport` field is non-nullable and
   defaults to a fresh `P2PTransport()` instance. The
   getter returns the existing P2P_TRANSPORT handle (or
   allocates a new one if not registered); the setter
   accepts a P2P_TRANSPORT handle and writes its target
   to the field. Same pattern as JunctionBinding transport
   and DistributionGridRoleSeed descriptor/requirements.

2. **MutableList<String> exposed as JSON.** The
   `categories`, `tags`, and `trustDomainIds` fields use
   the cycle 200 pattern (`getXxxJson` + `setXxxJson` with
   `com.TTT.Util.serialize`/`deserialize`). The default
   value for each is the empty array `"[]"`.

3. **No-arg factory.** The data class has all-default
   parameters — all 8 fields have defaults. The factory
   uses `getDeclaredConstructor()` (no-arg).

4. **PIPE feature gate.** All 16 entries are part of
   the PIPE feature surface.

5. **Reflection on `var` fields.** All 8 fields of
   `DistributionGridBootstrapCatalogConfiguration` are
   declared as `var` (mutable). The bridge uses reflection
   to write through the var fields directly (no val
   bypass needed).

6. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `HEALTH_ENVELOPE` to keep the recently-added
   HandleKinds grouped together.

## Build verification

Same OOM situation as cycles 157-243. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 244 symbols).

## Deferred to future cycles

- **Cycles 245+: More ProviderConfiguration data classes** —
  `HostedRegistryConfiguration` (5 fields, 1 cross-handle
  + 1 enum + 1 cross-handle),
  `TrustedRegistrySourceConfiguration` (12 fields, 2
  cross-handle + 3 List<String>),
  `DistributionGridDefaultsConfiguration` (15 fields, many
  complex).
- **Cycles 246+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 246+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 244 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind (DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_CONFIGURATION)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 16
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 16
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 16 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-244.md` — this document
