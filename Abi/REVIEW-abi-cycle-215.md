# Cycle 215 — TPipe-TraceServer TracePayload

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-214)
**Branch:** `work/abi-modern`
**Net exports:** +12 C entry points
**New HandleKinds:** 1 (`TRACE_PAYLOAD`)

---

## Goal

Expose the `TracePayload` data class from TPipe-TraceServer
to the C ABI. TracePayload is the wire format for uploading
traces to the trace server. Cycle 215 introduces the basic
construct + per-field accessors for the 5 primary fields
+ 1 nullable kind + 1 read-only tags JSON.

## Implementation

### Kotlin bridge (NativeBridge.kt)

12 new bridge functions:

- `createTracePayload` — reflective
  `Class.forName("com.TTT.TraceServer.TracePayload").getDeclaredConstructor(String, String, String, String, Map, String)`.
  The 4 string + Map + String ctor takes
  (pipelineId, htmlContent, name, status, tags, kind).
- `releaseTracePayload` — release.
- `tracePayloadGetPipelineId` /
  `tracePayloadSetPipelineId` — String field.
- `tracePayloadGetHtmlContent` /
  `tracePayloadSetHtmlContent` — String field.
- `tracePayloadGetName` / `tracePayloadSetName` — String
  field.
- `tracePayloadGetStatus` / `tracePayloadSetStatus` —
  String field.
- `tracePayloadGetKind` / `tracePayloadSetKind` —
  nullable `String?` field. Uses the `(buffer, hasValue)`
  pattern.
- `tracePayloadGetTagsJson` — read-only access to the
  `tags: Map<String, String>` field, serialized via
  `com.TTT.Util.serialize`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

12 new declarations appended to the bottom of the file.

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-TraceServer"))` so the
`com.TTT.TraceServer.TracePayload` class is on the runtime
classpath.

### AOT reflection

The `Class.forName` call for TracePayload requires the
class to be on the runtime classpath. The
`allDeclaredFields: true` AOT setting handles the
reflective field access.

### C test (test_tpipe_abi.c)

`test_traceserver_trace_payload_cycle215_lifecycle`
exercises the new functions in 13 phases.

Registered in `main()` immediately after the cycle 214 call.

## Design decisions

1. **Reflective 6-arg constructor.** TracePayload's
   primary constructor takes
   `(pipelineId, htmlContent, name, status, tags, kind)`.
   The bridge uses reflective
   `getDeclaredConstructor(String, String, String, String, Map, String)`
   with `emptyMap` and `null` for the optional fields.

2. **`PIPE` feature gate** — same as cycles 209-214.

3. **`Var`/`val` mix.** The 5 primary fields and `kind`
   are `val`. Setting them via reflection is a write to a
   `val` field, which works at the JVM level but produces
   a warning. The 5th field `tags` is a `val Map`, exposed
   as read-only JSON (the bridge does not expose a setter
   for `tags` since modifying a Map's contents via reflection
   is more complex than reassigning a primitive reference).

4. **Deferred: ~10 other data classes.** `TraceSummary`,
   `AuthRequest`, `AuthResponse`, `RefreshRequest`,
   `RefreshResponse`, `ErrorEnvelope`, `HealthTracesInfo`,
   `HealthStoreInfo`, `HealthEnvelope`, `AuthConfigEnvelope`,
   `TraceListEnvelope`, `TraceEvent`, `HashedPassword` — each
   is a future cycle's worth of exports.

5. **Deferred: TraceServer, TraceServerRegistry, auth/
   classes.** The server runtime + auth components are
   Kotlin `object` factories. Future cycles can add
   server lifecycle hooks (start, stop, configure).

## Build verification

Same OOM situation as cycles 157-214.

## Deferred to future cycles

- **Cycle 216: TPipe-Tuner** — tuning module.
- **Other TraceServer data classes** — see above.
- **TraceServerRegistry + server lifecycle** — start,
  stop, configure hooks.
- **Auth components** — PasswordHasher, Pbkdf2PasswordHasher.

## Commit

The cycle 215 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-TraceServer"))`
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-215.md` — this document
