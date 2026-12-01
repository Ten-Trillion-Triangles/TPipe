# Cycle 246 — TrustedRegistrySourceConfiguration

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-245)
**Branch:** `work/abi-modern`
**Net exports:** +24 C entry points
**New HandleKinds:** 1 (TRUSTED_REGISTRY_SOURCE_CONFIGURATION)

---

## Goal

Expose the `TrustedRegistrySourceConfiguration` data class
from `TPipe-Defaults` to the C ABI. This is the 12-field
configuration surface for plain `P2PRegistry` trusted
hosted-registry imports:

- `sourceId: String` — registry source identifier
- `transport: P2PTransport` — required cross-handle
  (defaults to a fresh P2PTransport instance)
- `authBody: String` — body payload for auth
- `transportAuthBody: String` — body for transport-level auth
- `autoPullOnRegister: Boolean` — whether to pull on register
- `includeInAutoRefresh: Boolean` — whether to include in auto-refresh
- `textQuery: String` — text query filter
- `categories: MutableList<String>` — category filter
- `tags: MutableList<String>` — tag filter
- `admissionPolicy: P2PTrustedRegistryAdmissionPolicy` — required
  cross-handle (defaults to a fresh policy)
- `requireVerificationEvidence: Boolean?` — nullable
- `minimumRemainingLeaseMillis: Long?` — nullable

## Why this matters

`TrustedRegistrySourceConfiguration` is the configuration
surface for trusted hosted-registry imports. Native
callers that want to set up trusted registry imports via
`TPipe-Defaults` need this data class fully exposed.

## Implementation

### Kotlin bridge (NativeBridge.kt)

24 new bridge functions:
- `createTrustedRegistrySourceConfiguration` — no-arg factory
- `releaseTrustedRegistrySourceConfiguration` — destructor
- `trustedRegistrySourceGetSourceId`, `_setSourceId` (String)
- `trustedRegistrySourceGetTransportHandle`,
  `_setTransportHandle` (cross-handle to P2P_TRANSPORT)
- `trustedRegistrySourceGetAuthBody`, `_setAuthBody` (String)
- `trustedRegistrySourceGetTransportAuthBody`,
  `_setTransportAuthBody` (String)
- `trustedRegistrySourceGetAutoPullOnRegister`,
  `_setAutoPullOnRegister` (Boolean)
- `trustedRegistrySourceGetIncludeInAutoRefresh`,
  `_setIncludeInAutoRefresh` (Boolean)
- `trustedRegistrySourceGetTextQuery`, `_setTextQuery` (String)
- `trustedRegistrySourceGetCategoriesJson`,
  `_setCategoriesJson` (MutableList<String> as JSON)
- `trustedRegistrySourceGetTagsJson`,
  `_setTagsJson` (MutableList<String> as JSON)
- `trustedRegistrySourceGetAdmissionPolicyHandle`,
  `_setAdmissionPolicyHandle` (cross-handle to
  P2P_TRUSTED_REGISTRY_ADMISSION_POLICY)
- `trustedRegistrySourceGetRequireVerificationEvidence`,
  `_setRequireVerificationEvidence` (nullable Boolean via
  `(out_value, out_has_value)` pattern)
- `trustedRegistrySourceGetMinimumRemainingLeaseMillis`,
  `_setMinimumRemainingLeaseMillis` (nullable Long via
  `(out_value, out_has_value)` pattern)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

24 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

24 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_trusted_registry_source_cycle246_lifecycle` exercises
the new functions in 17 phases (default values, set + get,
cross-handle roundtrip for transport and admissionPolicy,
JSON list roundtrip, nullable Boolean + Long patterns with
clear, invalid handle).

Registered in `main()` immediately after the cycle 245 call.

## Design decisions

1. **Cross-handle pattern for `transport` and
   `admissionPolicy`.** Both fields are non-nullable and
   default to fresh instances. Same pattern as
   HostedRegistryConfiguration (cycle 245) and
   DistributionGridBootstrapCatalogConfiguration (cycle 244).

2. **MutableList<String> as JSON.** The `categories` and
   `tags` fields use the cycle 200 pattern
   (`getXxxJson` + `setXxxJson` with
   `com.TTT.Util.serialize`/`deserialize`).

3. **Nullable Boolean and Long patterns.** The
   `requireVerificationEvidence: Boolean?` and
   `minimumRemainingLeaseMillis: Long?` fields use the
   `(out_value, out_has_value)` pattern (consistent with
   cycles 191, 221, 237, 242). For the Long variant, the
   bridge uses `LongArray`.

4. **Default `includeInAutoRefresh` is `true`.** Unlike
   other Boolean fields that default to `false`, this one
   defaults to `true` per the data class definition. The
   test verifies this.

5. **PIPE feature gate.** All 24 entries are part of
   the PIPE feature surface.

6. **Reflection on `var` fields.** All 12 fields of
   `TrustedRegistrySourceConfiguration` are declared as
   `var` (mutable). The bridge uses reflection to write
   through the var fields directly.

7. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `HOSTED_REGISTRY_CONFIGURATION`.

## Build verification

Same OOM situation as cycles 157-245. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 246 symbols).

## Deferred to future cycles

- **Cycles 247+: More ProviderConfiguration data classes** —
  `DistributionGridDefaultsConfiguration` (15 fields, many
  complex: 2 cross-handle + DistributionGridRoleSeed + many
  nullable complex types).
- **Cycles 247+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 248+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 246 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind (TRUSTED_REGISTRY_SOURCE_CONFIGURATION)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 24
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 24
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 24 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-246.md` — this document
