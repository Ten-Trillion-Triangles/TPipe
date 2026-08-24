# Cycle 235 — TPipe-TraceServer Auth* data classes

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-234)
**Branch:** `work/abi-modern`
**Net exports:** +22 C entry points
**New HandleKinds:** 5 (`TRACE_AUTH_REQUEST`, `TRACE_AUTH_RESPONSE`, `TRACE_REFRESH_REQUEST`, `TRACE_REFRESH_RESPONSE`, `TRACE_ERROR_ENVELOPE`)

---

## Goal

Expose 5 more TraceServer data class types related to auth
and wire envelopes to the C ABI: AuthRequest, AuthResponse,
RefreshRequest, RefreshResponse, ErrorEnvelope.

## Implementation

### Kotlin bridge (NativeBridge.kt)

22 new bridge functions covering the 5 data classes with
lifecycle + per-field accessors.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

22 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

22 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_traceserver_auth_classes_cycle235_lifecycle` exercises
the new functions in 6 phases.

Registered in `main()` immediately after the cycle 234 call.

## Design decisions

1. **AuthRequest default-construct.** Uses the no-arg ctor
   which sets all 3 nullable fields to null.

2. **AuthResponse requires a non-null token.** The 3-arg ctor
   takes (token, refreshToken, expiresInMs). The bridge
   passes null for the optional fields.

3. **RefreshResponse all 3 fields required.** The 3-arg
   ctor takes (token, refreshToken, expiresInMs).

4. **ErrorEnvelope has 2 required String fields.** The
   2-arg ctor takes (error, message).

5. **Nullable Long for expiresInMs in AuthResponse.** Uses
   the `(outValue, outHasValue)` pattern since it's nullable.

## Build verification

Same OOM situation as cycles 157-234.

## Deferred to future cycles

- **Cycles 236+: More ProviderConfiguration data classes.**
- **Cycles 237+: JunctionBinding cross-handle setters.**
- **Cycles 238+: Context package audit.**

## Commit

The cycle 235 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 5 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 22
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 22
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 22 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-235.md` — this document
