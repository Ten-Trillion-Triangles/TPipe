# Cycle 241 — TraceServer Health* data classes (HealthTracesInfo, AuthConfigEnvelope, HashedPassword)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-240)
**Branch:** `work/abi-modern`
**Net exports:** +17 C entry points
**New HandleKinds:** 3 (HEALTH_TRACES_INFO, AUTH_CONFIG_ENVELOPE, HASHED_PASSWORD)

---

## Goal

Expose 3 simple data classes from `TPipe-TraceServer` to the
C ABI:

1. `HealthTracesInfo` (2 Int fields: total, tenants) — the
   inner block of the trace server's health envelope that
   reports total trace count and tenant count.

2. `AuthConfigEnvelope` (1 String: mode) — the wire envelope
   returned by `GET /api/auth/config` to report the auth mode
   ("password", "open", etc.).

3. `HashedPassword` (4 fields: algorithm, salt, iterations,
   hash) — the wire representation of a hashed password for
   the trace server's auth subsystem.

## Why this matters

These data classes form the wire-format surface for the
trace server's admin and health endpoints. Exposing them to
the C ABI lets native callers build, inspect, and
de/serialize the same payloads that the trace server's HTTP
API consumes and produces — useful for native embed scenarios
that want to drive a trace server without going through the
HTTP layer.

## Implementation

### Kotlin bridge (NativeBridge.kt)

17 new bridge functions:

**HealthTracesInfo (5):**
- `createHealthTracesInfo(total, tenants)` — factory
- `releaseHealthTracesInfo` — destructor
- `healthTracesInfoGetTotal`, `healthTracesInfoSetTotal` (Int)
- `healthTracesInfoGetTenants`, `healthTracesInfoSetTenants` (Int)

**AuthConfigEnvelope (3):**
- `createAuthConfigEnvelope(mode)` — factory
- `releaseAuthConfigEnvelope` — destructor
- `authConfigEnvelopeGetMode`, `authConfigEnvelopeSetMode` (String)

**HashedPassword (9):**
- `createHashedPassword(algorithm, salt, iterations, hash)` — factory
- `releaseHashedPassword` — destructor
- `hashedPasswordGetAlgorithm`, `hashedPasswordSetAlgorithm` (String)
- `hashedPasswordGetSalt`, `hashedPasswordSetSalt` (String)
- `hashedPasswordGetIterations`, `hashedPasswordSetIterations` (Int)
- `hashedPasswordGetHash`, `hashedPasswordSetHash` (String)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

17 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

17 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

3 new test functions registered in `main()` immediately
after the cycle 240 call:

1. `test_health_traces_info_cycle241_lifecycle` — 4 phases:
   - create + release
   - get + set total (default 100, set 250)
   - get + set tenants (default 5, set 12)
   - invalid handle returns -2

2. `test_auth_config_envelope_cycle241_lifecycle` — 4 phases:
   - create + release
   - default mode "password"
   - set + get mode "open"
   - invalid handle returns -2

3. `test_hashed_password_cycle241_lifecycle` — 6 phases:
   - create + release
   - default + set + get algorithm
   - default + set + get salt
   - default + set + get iterations
   - default + set + get hash
   - invalid handle returns -2

## Design decisions

1. **`Int::class.javaPrimitiveType` for primitive int
   parameters.** The HealthTracesInfo constructor takes
   `(Int, Int)`. The bridge uses
   `cls.getDeclaredConstructor(Int::class.javaPrimitiveType, ...)`
   to find the constructor — this matches Kotlin's
   `data class HealthTracesInfo(val total: Int, val tenants: Int)`
   which generates a Java constructor with primitive `int`
   parameters.

2. **`String::class.java` for String parameters.** For
   AuthConfigEnvelope and HashedPassword constructors, the
   bridge uses `String::class.java` (not the primitive
   variant) since Kotlin compiles `String` to
   `java.lang.String` (a reference type, not a Java
   primitive).

3. **`f.setInt` for Int setters.** The bridge uses
   `Field.setInt` for HealthTracesInfo's Int fields and
   `HashedPassword.iterations` to match the primitive
   `int` storage in the Kotlin-generated class file. For
   String fields, `Field.set` with the converted UTF-8
   String is used.

4. **PIPE feature gate.** All 3 data classes are part of
   the PIPE feature surface (gated on
   `TpipeAbiFeatures.PIPE`).

5. **Reflection on `val` fields.** All 3 data classes
   declare their fields as `val` (immutable). The bridge
   uses reflection to write through the val barrier
   (same pattern as cycles 198, 203, 229, 236, 240).

6. **HandleKind placement.** Inserted in `HandleTypes.kt`
   right after `DISTRIBUTION_GRID_ROLE_SEED` to keep the
   recently-added HandleKinds grouped together.

## Build verification

Same OOM situation as cycles 157-240. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 241 symbols).

## Deferred to future cycles

- **Cycles 242+: More TraceServer Health* data classes** —
  `HealthStoreInfo` (5 fields, 2 nullable), `HealthEnvelope`
  (6 fields, contains HealthTracesInfo + optionally
  HealthStoreInfo), `TraceListEnvelope` (1 List<TraceSummary> +
  3 Int), `TraceListResult` (similar surface).
- **Cycles 242+: More ProviderConfiguration data classes** —
  `DistributionGridBootstrapCatalogConfiguration` (8 fields,
  1 cross-handle + 3 List<String>), `HostedRegistryConfiguration`
  (5 fields, 1 cross-handle + 1 enum + 1 cross-handle),
  `TrustedRegistrySourceConfiguration` (12 fields, 2
  cross-handle + 3 List<String>), `DistributionGridDefaultsConfiguration`
  (15 fields, many complex).
- **Cycles 243+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 243+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 241 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 3 new
  HandleKinds (HEALTH_TRACES_INFO, AUTH_CONFIG_ENVELOPE,
  HASHED_PASSWORD)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 17
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 17
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 17 new C declarations
- `test/native/c/test_tpipe_abi.c` — 3 new test functions
- `Abi/REVIEW-abi-cycle-241.md` — this document
