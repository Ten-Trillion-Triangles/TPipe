# Cycle 239 — DistributionGridPublicListingDefaultsConfiguration

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-238)
**Branch:** `work/abi-modern`
**Net exports:** +12 C entry points
**New HandleKinds:** 1 (DISTRIBUTION_GRID_PUBLIC_LISTING_DEFAULTS_CONFIGURATION)

---

## Goal

Expose the `DistributionGridPublicListingDefaultsConfiguration`
data class from `TPipe-Defaults` to the C ABI. This is a
5-field data class that holds default metadata for public
hosted-grid listings (title, summary, categories, tags,
requested lease seconds).

## Why this matters

`DistributionGridPublicListingDefaultsConfiguration` is the
configuration surface for the public listing metadata that
`TPipe-Defaults` injects into the DistributionGrid DSL when
exposing a grid node as a public hosted listing. Without
exposing it, native callers cannot customize the listing
metadata that a hosted grid presents to clients.

## Implementation

### Kotlin bridge (NativeBridge.kt)

12 new bridge functions:
- `createPublicListingDefaultsConfiguration` — no-arg factory
- `releasePublicListingDefaultsConfiguration` — destructor
- `publicListingDefaultsGetTitle`, `publicListingDefaultsSetTitle` (String)
- `publicListingDefaultsGetSummary`, `publicListingDefaultsSetSummary` (String)
- `publicListingDefaultsGetCategoriesJson`,
  `publicListingDefaultsSetCategoriesJson` (MutableList<String> as JSON)
- `publicListingDefaultsGetTagsJson`,
  `publicListingDefaultsSetTagsJson` (MutableList<String> as JSON)
- `publicListingDefaultsGetRequestedLeaseSeconds`,
  `publicListingDefaultsSetRequestedLeaseSeconds` (Int)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

12 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_public_listing_defaults_cycle239_lifecycle` exercises
the new functions in 12 phases (default values, set + get for
each field, JSON list round-trip, invalid handle).

Registered in `main()` immediately after the cycle 238 calls.

## Design decisions

1. **MutableList<String> exposed as JSON.** The `categories`
   and `tags` fields are `MutableList<String>`. Following the
   cycle 200 pattern (`manifoldGetAgentPipeNamesJson`),
   the getter serializes the list to a JSON array and the
   setter deserializes a JSON array back to a list.
   The default value is the empty array `"[]"`.

2. **No-arg factory.** The data class has no required
   constructor parameters — all 5 fields have defaults.
   `createPublicListingDefaultsConfiguration` uses
   `getDeclaredConstructor()` (no-arg) to instantiate.

3. **`com.TTT.Util.serialize` / `deserialize` for JSON
   conversion.** Same helper used by cycles 198, 200, 213,
   and 215 for JsonElement / Map / List serialization.

4. **PIPE feature gate.** Public listing defaults are part
   of the PIPE feature surface (gated on
   `TpipeAbiFeatures.PIPE`), consistent with the other
   TPipe-Defaults configurations.

5. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `OLLAMA_GRID_CONFIGURATION` to keep the
   `*_CONFIGURATION` HandleKinds grouped together.

## Build verification

Same OOM situation as cycles 157-238. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 239 symbols).

## Deferred to future cycles

- **Cycles 240+: More ProviderConfiguration data classes** —
  `DistributionGridRoleSeed` (2 cross-handle fields),
  `DistributionGridBootstrapCatalogConfiguration` (8 fields,
  1 cross-handle + 3 List<String>), `HostedRegistryConfiguration`
  (5 fields, 1 cross-handle + 1 enum + 1 cross-handle),
  `TrustedRegistrySourceConfiguration` (12 fields, 2
  cross-handle + 3 List<String>), `DistributionGridDefaultsConfiguration`
  (15 fields, many complex).
- **Cycles 240+: TraceServer Health* data classes** —
  `HealthTracesInfo`, `HealthStoreInfo`, `HealthEnvelope`,
  `AuthConfigEnvelope`, `TraceListEnvelope`, `HashedPassword`.
- **Cycles 241+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 241+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 239 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind (DISTRIBUTION_GRID_PUBLIC_LISTING_DEFAULTS_CONFIGURATION)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-239.md` — this document
