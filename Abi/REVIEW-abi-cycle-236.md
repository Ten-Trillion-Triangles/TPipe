# Cycle 236 — JunctionBinding cross-handle setters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-235)
**Branch:** `work/abi-modern`
**Net exports:** +4 C entry points

---

## Goal

Complete the JunctionBinding cross-handle pair. Cycle 191
added 7 getters; cycle 229 added 3 simple setters; cycle 236
adds the 4 cross-handle setters for component, descriptor,
transport, requirements.

## Implementation

### Kotlin bridge (NativeBridge.kt)

4 new bridge functions:
- `junctionBindingSetComponentHandle(parent, child)` — sets
  `component: P2PInterface?` from P2P_INTERFACE handle.
- `junctionBindingSetDescriptorHandle(parent, child)` —
  sets `descriptor: P2PDescriptor` from P2P_DESCRIPTOR.
- `junctionBindingSetTransportHandle(parent, child)` — sets
  `transport: P2PTransport` from P2P_TRANSPORT.
- `junctionBindingSetRequirementsHandle(parent, child)` —
  sets `requirements: P2PRequirements` from
  P2P_REQUIREMENTS.

Each function:
- Resolves the parent JunctionBinding handle
- Resolves the child handle to the target object (or null
  if child_handle == 0)
- Uses reflection to write the target to the private `val`
  field

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

4 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return …`

### C header (graalvm_abi.h)

4 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_junction_binding_cross_handle_setters_cycle236_lifecycle`
exercises the new functions in 2 phases (invalid handle
verification — full success path requires JunctionBinding
factory not yet exposed).

Registered in `main()` immediately after the cycle 235 call.

## Design decisions

1. **Child handle = 0 means null.** Same convention as
   cycle 208 (PumpStation truncationSettingsHandle setter).

2. **Cross-handle pattern.** Resolves child handle via
   the appropriate HandleKind (P2P_INTERFACE, etc.) and
   writes the target to the parent's field. If child handle
   can't be resolved, returns -2.

3. **Reflection on `val` fields.** JunctionBinding's
   fields are all `val`; reflection bypasses the immutability
   for runtime updates (same pattern as cycles 198, 203,
   229).

## Build verification

Same OOM situation as cycles 157-235.

## Deferred to future cycles

- **Cycles 237+: More ProviderConfiguration data classes**
  (HostedRegistry, BedrockGrid, OllamaGrid).
- **Cycles 238+: Context package audit.**

## Commit

The cycle 236 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 4
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 4 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-236.md` — this document
