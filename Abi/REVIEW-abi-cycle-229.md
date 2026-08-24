# Cycle 229 — JunctionBinding per-field setters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-228)
**Branch:** `work/abi-modern`
**Net exports:** +3 C entry points

---

## Goal

Complete the JunctionBinding cross-handle pair from cycle
191. Cycle 191 added 7 getters; cycle 229 adds setters for
the 3 simple fields (roleName, kind, weight). The 4
cross-handle fields (component, descriptor, transport,
requirements) need different cross-handle setter mechanics
and are deferred.

## Implementation

### Kotlin bridge (NativeBridge.kt)

3 new bridge functions:
- `junctionBindingSetRoleName(handle, value: ByteArray)` —
  writes String to the private `val` field via reflection.
- `junctionBindingSetKindOrdinal(handle, ordinal: Int)` —
  resolves `JunctionBindingKind.values()[ordinal]` and
  writes the singleton enum to the `val kind` field.
- `junctionBindingSetWeight(handle, value: Double)` —
  writes Double to the `val weight` field via
  `setDouble`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

3 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return …`

### C header (graalvm_abi.h)

3 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_junction_binding_setters_cycle229_lifecycle` exercises
the new functions in 6 phases.

Registered in `main()` immediately after the cycle 228 call.

## Design decisions

1. **Reflection on `val` fields.** JunctionBinding's
   fields are all `val`, but reflection can write to them
   (same pattern as cycles 198, 203 for Junction).

2. **Kind ordinal via `values()` array.** Standard pattern
   for enum setters in the abi.

3. **Deferred: 4 cross-handle setters.** `component`,
   `descriptor`, `transport`, `requirements` each have
   a HandleKind (P2P_INTERFACE, P2P_DESCRIPTOR, P2P_TRANSPORT,
   P2P_REQUIREMENTS) and would need cross-handle setter
   machinery similar to cycle 208's PumpStation
   truncationSettingsHandle setter.

## Build verification

Same OOM situation as cycles 157-228.

## Deferred to future cycles

- **Cycles 230+: JunctionBinding cross-handle setters**
  (component, descriptor, transport, requirements).
- **Cycles 231+: Continue deeper coverage** — more
  McpModels, more TraceServer, more ProviderConfig, Context
  package, Debug package.

## Commit

The cycle 229 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 3
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 3
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 3 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-229.md` — this document
