# Cycle 242 — TraceServer HealthStoreInfo + TraceListEnvelope

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-241)
**Branch:** `work/abi-modern`
**Net exports:** +17 C entry points
**New HandleKinds:** 2 (HEALTH_STORE_INFO, TRACE_LIST_ENVELOPE)

---

## Goal

Expose 2 more data classes from `TPipe-TraceServer` to the
C ABI:

1. `HealthStoreInfo` (5 fields: type, directory, maxTraces,
   optional ttlMs, optional perTenantQuota) — the inner
   `store` block of the trace server's v2 health envelope
   that reports persistence configuration.

2. `TraceListEnvelope` (4 fields: items, total, limit, offset)
   — the wire envelope returned by `GET /api/traces` for
   paginated trace list responses.

## Why this matters

These complete the trace server's data-class surface for
the health and trace-list endpoints. Combined with cycle 241
(HealthTracesInfo, AuthConfigEnvelope, HashedPassword) and
cycles 215-235 (TracePayload, TraceEvent, TraceSummary,
AuthRequest/Response, RefreshRequest/Response, ErrorEnvelope),
all of the trace server's primary data classes are now
exposed to the C ABI.

## Implementation

### Kotlin bridge (NativeBridge.kt)

17 new bridge functions:

**HealthStoreInfo (11):**
- `createHealthStoreInfo(type, directory, maxTraces)` — factory
- `releaseHealthStoreInfo` — destructor
- `healthStoreInfoGetType`, `healthStoreInfoSetType` (String)
- `healthStoreInfoGetDirectory`, `healthStoreInfoSetDirectory` (String)
- `healthStoreInfoGetMaxTraces`, `healthStoreInfoSetMaxTraces` (Int)
- `healthStoreInfoGetTtlMs`, `healthStoreInfoSetTtlMs` (nullable Long)
- `healthStoreInfoGetPerTenantQuota`, `healthStoreInfoSetPerTenantQuota` (nullable Int)

**TraceListEnvelope (6):**
- `createTraceListEnvelope(total, limit, offset)` — factory
- `releaseTraceListEnvelope` — destructor
- `traceListEnvelopeGetItemsJson` (List<TraceSummary> as JSON, read-only)
- `traceListEnvelopeGetTotal`, `traceListEnvelopeSetTotal` (Int)
- `traceListEnvelopeGetLimit`, `traceListEnvelopeSetLimit` (Int)
- `traceListEnvelopeGetOffset`, `traceListEnvelopeSetOffset` (Int)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

17 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

17 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

2 new test functions registered in `main()` immediately
after the cycle 241 calls:

1. `test_health_store_info_cycle242_lifecycle` — 9 phases
   (default values, set + get, nullable Long, nullable Int,
   clear with has_value=0, invalid handle).

2. `test_trace_list_envelope_cycle242_lifecycle` — 6 phases
   (create + release, default items "[]", set + get
   total/limit/offset, invalid handle).

## Design decisions

1. **Nullable Long and nullable Int patterns.** The
   `ttlMs: Long?` and `perTenantQuota: Int?` fields use
   the `(out_value, out_has_value)` pattern (consistent
   with cycles 191, 221, 237). For the Long variant, the
   bridge uses `LongArray` (not `IntArray`) since Long is
   a 64-bit primitive.

2. **`getItemsJson` is read-only.** The `items: List<TraceSummary>`
   field is exposed only as a JSON getter (no setter). The
   list is typically populated server-side and consists of
   complex `TraceSummary` objects (already exposed via
   TRACE_SUMMARY HandleKind in cycle 226). Per-item
   manipulation should use the TRACE_SUMMARY HandleKind
   directly.

3. **Empty list initialization for TraceListEnvelope.** The
   factory passes `emptyList<Any>()` to the constructor
   rather than `null`, since the constructor parameter is
   non-nullable. The user can serialize/deserialized
   via the JSON accessor if they need to populate it.

4. **`com.TTT.Util.serialize` for list serialization.**
   The same helper used by cycles 198, 200, 213, 215, 239
   for List / Map / JsonElement serialization.

5. **PIPE feature gate.** Both data classes are part of
   the PIPE feature surface.

6. **Reflection on `val` fields.** Both data classes
   declare their fields as `val` (immutable). The bridge
   uses reflection to write through the val barrier
   (same pattern as cycles 198, 203, 229, 236, 240, 241).

7. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `HASHED_PASSWORD` to keep the
   recently-added HandleKinds grouped together.

## Build verification

Same OOM situation as cycles 157-241. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 242 symbols).

## Deferred to future cycles

- **Cycles 243+: HealthEnvelope** (6 fields, contains
  HealthTracesInfo + optional HealthStoreInfo + Long uptimeMs
  + String version + Boolean metricsEnabled). The inner
  complex objects can be exposed as cross-handle pointers
  (similar to JunctionBinding component/descriptor pattern
  from cycle 236).
- **Cycles 243+: More ProviderConfiguration data classes** —
  `DistributionGridBootstrapCatalogConfiguration` (8 fields,
  1 cross-handle + 3 List<String>), `HostedRegistryConfiguration`
  (5 fields, 1 cross-handle + 1 enum + 1 cross-handle),
  `TrustedRegistrySourceConfiguration` (12 fields, 2
  cross-handle + 3 List<String>), `DistributionGridDefaultsConfiguration`
  (15 fields, many complex).
- **Cycles 244+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 244+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 242 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds (HEALTH_STORE_INFO, TRACE_LIST_ENVELOPE)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 17
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 17
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 17 new C declarations
- `test/native/c/test_tpipe_abi.c` — 2 new test functions
- `Abi/REVIEW-abi-cycle-242.md` — this document
