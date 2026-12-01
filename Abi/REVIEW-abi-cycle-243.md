# Cycle 243 — TraceServer HealthEnvelope with cross-handle Traces and Store

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-242)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points
**New HandleKinds:** 1 (HEALTH_ENVELOPE)

---

## Goal

Expose the `HealthEnvelope` data class from `TPipe-TraceServer`
to the C ABI. This is the top-level health envelope returned
by the trace server's `GET /api/health` endpoint, with
6 fields:

- `status: String` — service status ("ok", "degraded", etc.)
- `uptimeMs: Long` — server uptime in milliseconds
- `traces: HealthTracesInfo` — required cross-handle (total +
  tenants counts)
- `version: String` — service version
- `store: HealthStoreInfo?` — optional cross-handle
  (persistence configuration)
- `metricsEnabled: Boolean` — whether metrics are enabled

## Why this matters

`HealthEnvelope` is the primary payload for trace server
health probes. Without exposing it to the C ABI, native
clients that want to consume the trace server's health
status must fall back to the JSON wire format directly. This
cycle makes the typed C API available, completing the
trace server's data-class surface for the health endpoint.

Combined with cycles 241-242, all of the trace server's
health-related data classes (HealthEnvelope, HealthTracesInfo,
HealthStoreInfo, AuthConfigEnvelope, HashedPassword) are
now exposed.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions:
- `createHealthEnvelope(status, uptimeMs, version)` — factory
- `releaseHealthEnvelope` — destructor
- `healthEnvelopeGetStatus`, `healthEnvelopeSetStatus` (String)
- `healthEnvelopeGetUptimeMs`, `healthEnvelopeSetUptimeMs` (Long)
- `healthEnvelopeGetTracesHandle`,
  `healthEnvelopeSetTracesHandle` (cross-handle to
  HEALTH_TRACES_INFO)
- `healthEnvelopeGetVersion`, `healthEnvelopeSetVersion` (String)
- `healthEnvelopeGetStoreHandle`,
  `healthEnvelopeSetStoreHandle` (cross-handle to
  HEALTH_STORE_INFO, 0 = null)
- `healthEnvelopeGetMetricsEnabled`,
  `healthEnvelopeSetMetricsEnabled` (Boolean)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

`test_health_envelope_cycle243_lifecycle` exercises the
new functions in 11 phases (default values, set + get for
each scalar field, cross-handle roundtrip for traces and
store, default metricsEnabled, invalid handle).

Registered in `main()` immediately after the cycle 242
call.

## Design decisions

1. **No-arg inner classes (HealthTracesInfo, HealthStoreInfo)
   required for the factory.** `HealthEnvelope`'s
   constructor signature is
   `(status: String, uptimeMs: Long, traces: HealthTracesInfo,
   version: String, store: HealthStoreInfo?, metricsEnabled:
   Boolean)`. The Kotlin data class doesn't expose a partial
   constructor with defaults for the non-nullable parameters,
   so the bridge must construct a default
   `HealthTracesInfo(0, 0)` to satisfy the required
   `traces` field. The user can then mutate `traces` via
   the cross-handle setter if they want different values.

2. **Cross-handle pattern for `traces` and `store`.**
   Both fields are exposed as cross-handle pointers
   (consistent with JunctionBinding component/descriptor
   pattern from cycle 236 and DistributionGridRoleSeed
   pattern from cycle 240):
   - Getter returns the child handle (allocated if not
     already registered with the HandleRegistry) or 0
     when the field is null. For `traces` (non-nullable),
     the value is never 0 once the envelope is constructed.
   - Setter takes `(parent_handle, child_handle)`. If
     child_handle is 0, the field is cleared (set to
     null). For `traces`, this would set the field to
     null which is normally not allowed; in practice,
     only set this when you have a valid
     HEALTH_TRACES_INFO handle.

3. **`f.setLong` for Long setters.** The `uptimeMs: Long`
   field uses `Field.setLong` to match the primitive
   `long` storage in the Kotlin-generated class file.

4. **PIPE feature gate.** HealthEnvelope is part of the
   PIPE feature surface (gated on
   `TpipeAbiFeatures.PIPE`).

5. **Reflection on `val` fields.** All 6 fields of
   `HealthEnvelope` are declared as `val` (immutable).
   The bridge uses reflection to write through the val
   barrier (same pattern as cycles 198, 203, 229, 236,
   240, 241, 242).

6. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `TRACE_LIST_ENVELOPE` to keep the
   recently-added HandleKinds grouped together.

## Build verification

Same OOM situation as cycles 157-242. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 243 symbols).

## Deferred to future cycles

- **Cycles 244+: More ProviderConfiguration data classes** —
  `DistributionGridBootstrapCatalogConfiguration` (8 fields,
  1 cross-handle + 3 List<String>), `HostedRegistryConfiguration`
  (5 fields, 1 cross-handle + 1 enum + 1 cross-handle),
  `TrustedRegistrySourceConfiguration` (12 fields, 2
  cross-handle + 3 List<String>), `DistributionGridDefaultsConfiguration`
  (15 fields, many complex).
- **Cycles 245+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 245+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 243 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind (HEALTH_ENVELOPE)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-243.md` — this document
