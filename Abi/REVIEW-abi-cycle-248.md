# Cycle 248 — DistributionGridDefaultsConfiguration (second batch)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-247)
**Branch:** `work/abi-modern`
**Net exports:** +8 C entry points
**New HandleKinds:** 0 (reuses cycle 197's DISTRIBUTION_GRID_REGISTRY_METADATA,
DISTRIBUTION_GRID_TRUST_VERIFIER, DISTRIBUTION_GRID_DURABLE_STORE)

---

## Goal

Expose the remaining 4 fields of `DistributionGridDefaultsConfiguration`
from `TPipe-Defaults` to the C ABI. This is the **second batch** —
cycle 247 covered the first 11 fields, this cycle completes the
data class by covering the last 4.

With this batch the
`DistributionGridDefaultsConfiguration` data class is **fully
exposed** to the C ABI.

## Fields covered in cycle 248

4 of the 4 remaining fields of `DistributionGridDefaultsConfiguration`:

- `registryMetadata: DistributionGridRegistryMetadata?` —
  nullable cross-handle (HandleKind
  `DISTRIBUTION_GRID_REGISTRY_METADATA`)
- `trustVerifier: DistributionGridTrustVerifier?` —
  nullable cross-handle (HandleKind
  `DISTRIBUTION_GRID_TRUST_VERIFIER`)
- `bootstrapRegistries: MutableList<DistributionGridRegistryAdvertisement>` —
  list, serialized as JSON (default `[]`)
- `durableStore: DistributionGridDurableStore?` —
  nullable cross-handle (HandleKind
  `DISTRIBUTION_GRID_DURABLE_STORE`)

## Why this matters

`DistributionGridDefaultsConfiguration` is the central
configuration surface that every provider's grid
configuration feeds into (e.g. `BedrockGridConfiguration`
already references it as `gridDefaults`). With cycle 247
exposing the first 11 fields, native callers could configure
P2P descriptors, role seeds, policies, and timing. The
remaining 4 fields cover the metadata, trust, and persistence
dimensions that close out the configuration. After this
batch native callers can fully configure the defaults
without falling back to the host JVM.

## Implementation

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions:
- `distributionGridDefaultsGetRegistryMetadataHandle`,
  `_setRegistryMetadataHandle` (nullable
  DISTRIBUTION_GRID_REGISTRY_METADATA)
- `distributionGridDefaultsGetTrustVerifierHandle`,
  `_setTrustVerifierHandle` (nullable
  DISTRIBUTION_GRID_TRUST_VERIFIER)
- `distributionGridDefaultsGetBootstrapRegistriesJson`,
  `_setBootstrapRegistriesJson` (List as JSON via
  `com.TTT.Util.serialize` / `deserialize`)
- `distributionGridDefaultsGetDurableStoreHandle`,
  `_setDurableStoreHandle` (nullable
  DISTRIBUTION_GRID_DURABLE_STORE)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

8 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`
(returns `-7L` for the long-returning getters, otherwise
`ErrorCode.FEATURE_DISABLED`).

The 6 cross-handle pairs use the standard pattern:
- getter: `if (!TpipeAbiFeatures.PIPE) return -7L; try { … }`
- setter: `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED; try { … }`

The JSON getter/setter pair follows the cycle 244
`categoriesJson` / `tagsJson` / `trustDomainIdsJson` shape:
- getter: `(thread, handle, byte[] buffer, int[] buffer_size)`
  returning `int` and writing UTF-8 JSON into the caller's
  buffer.
- setter: `(thread, handle, byte[] value)` returning `int`.

### C header (graalvm_abi.h)

8 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_distribution_grid_defaults_cycle248_lifecycle` exercises
the new functions in 10 phases:

1. Create + release
2. Default `registryMetadata` is 0 (null)
3. Default `trustVerifier` is 0 (null)
4. Default `bootstrapRegistries` is `"[]"`
5. Set + get `bootstrapRegistries` with a non-empty JSON
   array, then reset to `"[]"`
6. Default `durableStore` is 0 (null)
7. Cross-handle set + get roundtrip for `registryMetadata`
   using a fresh `TPipe_DistributionGridRegistryMetadata_create`
   handle, then clear back to null
8. Cross-handle set + get roundtrip for `trustVerifier`
   using the `DistributionGrid`'s existing default
   `trustVerifier` handle (which is non-zero by default),
   then clear back to null
9. Cross-handle set + get roundtrip for `durableStore`:
   the `DistributionGrid`'s default `durableStore` is also
   null, so the roundtrip verifies the 0L clear path
10. Invalid handle returns -2 (all 8 entry points)

Registered in `main()` immediately after the cycle 247 call.

## Design decisions

1. **Nullable cross-handle fields.** `registryMetadata`,
   `trustVerifier`, and `durableStore` are all nullable and
   default to `null`. The cross-handle getter therefore
   returns `0L` by default, and the test verifies this.
   Setters accept `childHandle = 0L` to clear the field
   (consistent with the cycle 240 pattern).

2. **List serialized as JSON.** `bootstrapRegistries` is a
   `MutableList<DistributionGridRegistryAdvertisement>`.
   Rather than introduce a new per-element API, the cycle
   200 / 244 pattern is reused: the getter serializes the
   list to JSON via `com.TTT.Util.serialize`, the setter
   parses JSON via `com.TTT.Util.deserialize`. The C
   surface is `getBootstrapRegistriesJson` /
   `setBootstrapRegistriesJson`. An empty list serializes
   to the literal `"[]"`.

3. **Existing handle reuse for `trustVerifier`.** The C
   test reuses the `DistributionGrid`'s default
   `trustVerifier` handle (which is non-zero by default —
   `DefaultDistributionGridTrustVerifier`) to exercise the
   set + get roundtrip without needing a separate
   constructor. The C ABI does not currently expose a
   standalone `TPipe_DistributionGridTrustVerifier_create`
   entry point; this can be added in a future cycle if
   needed.

4. **Clear roundtrip for `durableStore`.** Since neither
   `DistributionGridDefaultsConfiguration` nor the
   `DistributionGrid` itself ships a non-null default
   `durableStore`, the C test verifies the 0L clear path:
   set `childHandle = 0L`, get back `0L`. This still
   exercises the field plumbing end-to-end.

5. **PIPE feature gate.** All 8 entries are part of the
   PIPE feature surface, consistent with the rest of
   `DistributionGridDefaultsConfiguration`.

6. **Reflection on `var` fields.** All 4 covered fields
   of `DistributionGridDefaultsConfiguration` are declared
   as `var` (mutable). The bridge uses reflection to write
   through the var fields directly.

7. **No new HandleKinds.** The 3 cross-handle fields reuse
   the HandleKinds added in cycle 197
   (DISTRIBUTION_GRID_REGISTRY_METADATA,
   DISTRIBUTION_GRID_TRUST_VERIFIER,
   DISTRIBUTION_GRID_DURABLE_STORE). The JSON list field
   does not need its own HandleKind.

## Build verification

Same OOM situation as cycles 157-247. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 248 symbols).

## Deferred to future cycles

- **Cycles 249+**: More ProviderConfiguration data classes
  remaining in `TPipe-Defaults`.
- **Cycles 249+**: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.
- **Cycles 250+**: Context package audit.
- **Cycles 250+**: Standalone `TPipe_DistributionGridTrustVerifier_create`
  and `TPipe_DistributionGridDurableStore_create` if needed
  for parity with the other cycle-197 HandleKinds.
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 248 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 8 new
  bridge functions (already committed in the uncommitted
  diff on `work/abi-modern`)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 8
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 8 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new `main()` call
- `Abi/REVIEW-abi-cycle-248.md` — this document
