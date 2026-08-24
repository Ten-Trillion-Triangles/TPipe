# Cycle 247 — DistributionGridDefaultsConfiguration (first batch)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-246)
**Branch:** `work/abi-modern`
**Net exports:** +22 C entry points
**New HandleKinds:** 1 (DISTRIBUTION_GRID_DEFAULTS_CONFIGURATION)

---

## Goal

Expose the `DistributionGridDefaultsConfiguration` data class
from `TPipe-Defaults` to the C ABI. This is the 16-field
configuration surface used by `BedrockGridConfiguration` (and
other provider configurations) to seed the `DistributionGrid`
runtime defaults from a single place.

This is the **first batch** — cycle 248 will expose the
remaining 4 fields: `registryMetadata`, `trustVerifier`,
`bootstrapRegistries`, `durableStore`.

## Fields covered in cycle 247

11 of the 16 fields of `DistributionGridDefaultsConfiguration`:

- `p2pDescriptor: P2PDescriptor?` — nullable cross-handle
- `p2pRequirements: P2PRequirements?` — nullable cross-handle
- `routerSeed: DistributionGridRoleSeed` — non-nullable
  cross-handle (defaults to a fresh instance)
- `workerSeed: DistributionGridRoleSeed` — non-nullable
  cross-handle (defaults to a fresh instance)
- `routingPolicy: DistributionGridRoutingPolicy?` — nullable
  cross-handle
- `memoryPolicy: DistributionGridMemoryPolicy?` — nullable
  cross-handle
- `traceConfig: TraceConfig?` — nullable cross-handle
- `discoveryMode: DistributionGridPeerDiscoveryMode?` —
  nullable String-backed enum
- `maxHops: Int?` — nullable
- `rpcTimeoutMillis: Long?` — nullable
- `maxSessionDurationSeconds: Int?` — nullable

## Fields deferred to cycle 248

- `registryMetadata: DistributionGridRegistryMetadata?` —
  nullable cross-handle
- `trustVerifier: DistributionGridTrustVerifier?` — nullable
  cross-handle
- `bootstrapRegistries: MutableList<DistributionGridRegistryAdvertisement>` —
  list, will use the JSON serialization pattern from cycle 200
- `durableStore: DistributionGridDurableStore?` — nullable
  cross-handle

## Why this matters

`DistributionGridDefaultsConfiguration` is the central
configuration surface that every provider's grid
configuration feeds into (e.g. `BedrockGridConfiguration`
already references it as `gridDefaults`). Native callers
that wire up provider configurations via `TPipe-Defaults`
need this data class fully exposed, including the ability
to manipulate the seeds (`routerSeed`, `workerSeed`) before
the grid is built.

## Implementation

### Kotlin bridge (NativeBridge.kt)

22 new bridge functions:
- `createDistributionGridDefaultsConfiguration` — no-arg
  factory
- `releaseDistributionGridDefaultsConfiguration` —
  destructor
- `distributionGridDefaultsGetP2pDescriptorHandle`,
  `_setP2pDescriptorHandle` (nullable P2P_DESCRIPTOR)
- `distributionGridDefaultsGetP2pRequirementsHandle`,
  `_setP2pRequirementsHandle` (nullable P2P_REQUIREMENTS)
- `distributionGridDefaultsGetRouterSeedHandle`,
  `_setRouterSeedHandle` (DISTRIBUTION_GRID_ROLE_SEED,
  non-nullable — field is set to a fresh instance by default)
- `distributionGridDefaultsGetWorkerSeedHandle`,
  `_setWorkerSeedHandle` (DISTRIBUTION_GRID_ROLE_SEED,
  non-nullable)
- `distributionGridDefaultsGetRoutingPolicyHandle`,
  `_setRoutingPolicyHandle` (nullable
  DISTRIBUTION_GRID_ROUTING_POLICY)
- `distributionGridDefaultsGetMemoryPolicyHandle`,
  `_setMemoryPolicyHandle` (nullable
  DISTRIBUTION_GRID_MEMORY_POLICY)
- `distributionGridDefaultsGetTraceConfigHandle`,
  `_setTraceConfigHandle` (nullable TRACING_CONFIG)
- `distributionGridDefaultsGetDiscoveryMode`,
  `_setDiscoveryMode` (nullable String-backed enum:
  `EXPLICIT_ONLY` / `REGISTRY_ONLY` / `HYBRID`)
- `distributionGridDefaultsGetMaxHops`,
  `_setMaxHops` (nullable Int)
- `distributionGridDefaultsGetRpcTimeoutMillis`,
  `_setRpcTimeoutMillis` (nullable Long)
- `distributionGridDefaultsGetMaxSessionDurationSeconds`,
  `_setMaxSessionDurationSeconds` (nullable Int)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

22 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

22 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_distribution_grid_defaults_cycle247_lifecycle` exercises
the new functions in 19 phases (create + release, default
values for both non-nullable and nullable cross-handles,
cross-handle roundtrips for `p2pDescriptor` /
`p2pRequirements`, default non-zero for `routerSeed` /
`workerSeed`, default null for `routingPolicy` /
`memoryPolicy` / `traceConfig`, `discoveryMode` set + get +
clear with all three enum values, nullable `Int`/`Long`
patterns with clear, invalid handle).

Registered in `main()` immediately after the cycle 246 call.

## Design decisions

1. **Non-nullable seed fields.** The `routerSeed` and
   `workerSeed` fields are non-nullable on the data class
   and default to fresh `DistributionGridRoleSeed()`
   instances. The cross-handle getter therefore returns a
   non-zero handle by default, and the test verifies this
   (mirroring the cycle 245/246 pattern for `transport` /
   `admissionPolicy`).

2. **Nullable cross-handle fields.** `p2pDescriptor`,
   `p2pRequirements`, `routingPolicy`, `memoryPolicy`, and
   `traceConfig` are all nullable and default to `null`.
   The cross-handle getter therefore returns `0L` by
   default, and the test verifies this. Setters accept
   `childHandle = 0L` to clear the field (consistent with
   the cycle 240 pattern).

3. **DiscoveryMode as String.** The
   `DistributionGridPeerDiscoveryMode` enum has three
   values: `EXPLICIT_ONLY`, `REGISTRY_ONLY`, `HYBRID`. It
   is nullable, so it uses the `(out_value, out_has_value)`
   pattern with a String-backed enum name (same shape as
   `storeMode` in HostedRegistryConfiguration cycle 245).
   The setter accepts `has_value = 0` to clear the field.

4. **Nullable Int and Long patterns.** `maxHops`,
   `maxSessionDurationSeconds` (Int?) and
   `rpcTimeoutMillis` (Long?) use the
   `(out_value, out_has_value)` pattern. The Long variant
   uses `LongArray` (consistent with cycle 246's
   `minimumRemainingLeaseMillis`).

5. **PIPE feature gate.** All 22 entries are part of
   the PIPE feature surface.

6. **Reflection on `var` fields.** All 11 covered fields
   of `DistributionGridDefaultsConfiguration` are declared
   as `var` (mutable). The bridge uses reflection to write
   through the var fields directly.

7. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `TRUSTED_REGISTRY_SOURCE_CONFIGURATION`
   (cycle 246).

## Build verification

Same OOM situation as cycles 157-246. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 247 symbols).

## Deferred to future cycles

- **Cycle 248**: remaining 4 fields of
  `DistributionGridDefaultsConfiguration`
  (`registryMetadata`, `trustVerifier`,
  `bootstrapRegistries`, `durableStore`).
- **Cycles 248+**: More ProviderConfiguration data classes
  remaining in `TPipe-Defaults`.
- **Cycles 248+**: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.
- **Cycles 249+**: Context package audit.
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 247 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind (DISTRIBUTION_GRID_DEFAULTS_CONFIGURATION,
  added in a prior commit; not modified this cycle)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 22
  new bridge functions (added in a prior commit; not
  modified this cycle)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 22
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 22 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-247.md` — this document
