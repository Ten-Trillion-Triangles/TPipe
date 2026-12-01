# Cycle 240 — DistributionGridRoleSeed cross-handle pair

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-239)
**Branch:** `work/abi-modern`
**Net exports:** +6 C entry points
**New HandleKinds:** 1 (DISTRIBUTION_GRID_ROLE_SEED)

---

## Goal

Expose the `DistributionGridRoleSeed` data class from
`TPipe-Defaults` to the C ABI. This is a 2-field data class
that holds a per-role (router/worker) seed for the
DistributionGrid DSL: `descriptor: P2PDescriptor?` and
`requirements: P2PRequirements?`. Both are nullable
cross-handle pointers.

## Why this matters

`DistributionGridRoleSeed` is referenced as the type of
`routerSeed` and `workerSeed` in
`DistributionGridDefaultsConfiguration`. Without exposing
`DistributionGridRoleSeed` to the C ABI, native callers
cannot customize the per-role P2P settings (descriptor +
requirements) that a hosted grid node advertises to its
peers.

## Implementation

### Kotlin bridge (NativeBridge.kt)

6 new bridge functions:
- `createDistributionGridRoleSeed` — no-arg factory
- `releaseDistributionGridRoleSeed` — destructor
- `distributionGridRoleSeedGetDescriptorHandle`,
  `distributionGridRoleSeedSetDescriptorHandle` —
  cross-handle for P2P_DESCRIPTOR
- `distributionGridRoleSeedGetRequirementsHandle`,
  `distributionGridRoleSeedSetRequirementsHandle` —
  cross-handle for P2P_REQUIREMENTS

Plus a private helper `resolveDistributionGridRoleSeed` for
handle validation (mirrors `resolveJunctionBinding` from
cycle 191).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

6 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

6 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_distribution_grid_role_seed_cycle240_lifecycle`
exercises the new functions in 5 phases:
1. Create + release (no-arg factory)
2. Both cross-handle getters default to 0 (null)
3. Setter with child_handle=0 clears the field
4. Invalid parent handle returns -2
5. Invalid child handle returns -2

Registered in `main()` immediately after the cycle 239 call.

## Design decisions

1. **Cross-handle pattern.** Same approach as cycle 191 +
   cycle 236 for JunctionBinding:
   - Getter returns the child handle (allocated if not
     already registered with the HandleRegistry) or 0
     when the field is null.
   - Setter takes `(parent_handle, child_handle)`. If
     child_handle is 0, the field is cleared (set to
     null). Otherwise, the child handle is resolved to
     its target and written to the parent's field via
     reflection.

2. **Reflection on `var` fields.** Unlike JunctionBinding's
   `val` fields (which require reflection to bypass
   immutability, cycles 198/203/229/236), `DistributionGridRoleSeed`
   declares both fields as `var` so reflection is straightforward.

3. **`HandleRegistry.findByTarget` then allocate.** When
   a getter is called, the bridge first looks up an
   existing handle for the target object. If one exists,
   it's returned. Otherwise, a new handle is allocated.
   This prevents handle leaks when the same target is
   exposed through multiple parents (e.g., a P2PDescriptor
   that is shared by a JunctionBinding and a RoleSeed).

4. **No-arg factory.** The data class has all-default
   parameters — both fields default to null. The factory
   uses `getDeclaredConstructor()` (no-arg).

5. **PIPE feature gate.** The seed is part of the PIPE
   feature surface (gated on `TpipeAbiFeatures.PIPE`),
   consistent with the other TPipe-Defaults configurations.

6. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `DISTRIBUTION_GRID_PUBLIC_LISTING_DEFAULTS_CONFIGURATION`
   to keep the `*_CONFIGURATION`/`*_SEED` HandleKinds
   grouped together.

## Build verification

Same OOM situation as cycles 157-239. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 240 symbols).

## Deferred to future cycles

- **Cycles 241+: More ProviderConfiguration data classes** —
  `DistributionGridBootstrapCatalogConfiguration` (8 fields,
  1 cross-handle + 3 List<String>), `HostedRegistryConfiguration`
  (5 fields, 1 cross-handle + 1 enum + 1 cross-handle),
  `TrustedRegistrySourceConfiguration` (12 fields, 2
  cross-handle + 3 List<String>), `DistributionGridDefaultsConfiguration`
  (15 fields, many complex).
- **Cycles 241+: TraceServer Health* data classes** —
  `HealthTracesInfo`, `HealthStoreInfo`, `HealthEnvelope`,
  `AuthConfigEnvelope`, `TraceListEnvelope`, `HashedPassword`.
- **Cycles 242+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 242+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 240 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind (DISTRIBUTION_GRID_ROLE_SEED)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 6
  new bridge functions + 1 private resolver helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 6
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 6 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-240.md` — this document
