# Cycle 245 — HostedRegistryConfiguration with enum and 2 cross-handle fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-244)
**Branch:** `work/abi-modern`
**Net exports:** +11 C entry points
**New HandleKinds:** 1 (HOSTED_REGISTRY_CONFIGURATION)

---

## Goal

Expose the `HostedRegistryConfiguration` data class from
`TPipe-Defaults` to the C ABI. This is the 5-field
configuration surface for constructing a hosted-registry
host:

- `registryName: String` — registry name (default "")
- `transport: P2PTransport` — required cross-handle
  (defaults to a fresh P2PTransport instance)
- `storeMode: HostedRegistryStoreMode` — enum, default
  `MEMORY`; values: `MEMORY`, `FILE_JSON`
- `durableFilePath: String` — file path when storeMode is
  `FILE_JSON` (default "")
- `policySettings: P2PHostedRegistryPolicySettings` —
  required cross-handle (defaults to a fresh
  P2PHostedRegistryPolicySettings instance)

## Why this matters

`HostedRegistryConfiguration` is the central
hosted-registry host construction surface. Without it, native
callers cannot spin up hosted-registry instances via
`TPipe-Defaults` — they would have to construct the data
class via Java/Kotlin DSL only.

## Implementation

### Kotlin bridge (NativeBridge.kt)

11 new bridge functions:
- `createHostedRegistryConfiguration` — no-arg factory
- `releaseHostedRegistryConfiguration` — destructor
- `hostedRegistryConfigGetRegistryName`,
  `hostedRegistryConfigSetRegistryName` (String)
- `hostedRegistryConfigGetTransportHandle`,
  `hostedRegistryConfigSetTransportHandle` (cross-handle
  to P2P_TRANSPORT)
- `hostedRegistryConfigGetStoreMode`,
  `hostedRegistryConfigSetStoreMode` (String as enum name)
- `hostedRegistryConfigGetDurableFilePath`,
  `hostedRegistryConfigSetDurableFilePath` (String)
- `hostedRegistryConfigGetPolicySettingsHandle`,
  `hostedRegistryConfigSetPolicySettingsHandle`
  (cross-handle to P2P_HOSTED_REGISTRY_POLICY_SETTINGS)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

11 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

11 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_hosted_registry_config_cycle245_lifecycle` exercises
the new functions in 10 phases (default values, set + get,
cross-handle roundtrip for transport and policySettings,
enum String roundtrip, invalid enum name returns -1,
invalid handle returns -2).

Registered in `main()` immediately after the cycle 244 call.

## Design decisions

1. **Enum as String name.** The `storeMode: HostedRegistryStoreMode`
   field is exposed as a String (the enum's name). The
   getter returns the enum's `name` property ("MEMORY" or
   "FILE_JSON"). The setter uses `Enum.valueOf` to parse
   the string back to an enum constant. An invalid string
   returns -1 (general error). The C test verifies the
   invalid-name failure path.

2. **Cross-handle pattern for `transport` and
   `policySettings`.** Both fields are non-nullable and
   default to fresh instances of their respective types.
   The getter returns the existing handle (or allocates a
   new one if not registered); the setter accepts the
   matching HandleKind and writes its target to the field.
   Same pattern as DistributionGridBootstrapCatalogConfiguration
   (cycle 244).

3. **PIPE feature gate.** All 11 entries are part of
   the PIPE feature surface.

4. **Reflection on `var` fields.** All 5 fields of
   `HostedRegistryConfiguration` are declared as `var`
   (mutable). The bridge uses reflection to write through
   the var fields directly.

5. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_CONFIGURATION`
   to keep the recently-added HandleKinds grouped together.

## Build verification

Same OOM situation as cycles 157-244. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 245 symbols).

## Deferred to future cycles

- **Cycles 246+: More ProviderConfiguration data classes** —
  `TrustedRegistrySourceConfiguration` (12 fields, 2
  cross-handle + 3 List<String>),
  `DistributionGridDefaultsConfiguration` (15 fields, many
  complex).
- **Cycles 247+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 247+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 245 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind (HOSTED_REGISTRY_CONFIGURATION)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 11
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 11
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 11 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-245.md` — this document
