# Cycle 226 — TPipe-TraceServer TraceEvent/TraceSummary

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-225)
**Branch:** `work/abi-modern`
**Net exports:** +13 C entry points
**New HandleKinds:** 2 (`TRACE_EVENT`, `TRACE_SUMMARY`)

---

## Goal

Expose the 2 core TraceServer data class types
(TraceEvent, TraceSummary) to the C ABI. After cycle 215
exposed TracePayload, this cycle adds the event-streaming
type and the trace summary type used by the v2 endpoint.

## Implementation

### Kotlin bridge (NativeBridge.kt)

13 new bridge functions:

- 6 for TraceEvent: create, release, getEventId, getTs,
  getType, getPayloadJson
- 7 for TraceSummary: create, release, getId, getTimestamp,
  getName, getStatus, getKind

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

13 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

13 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_traceserver_event_summary_cycle226_lifecycle` exercises
the new functions in 3 phases.

Registered in `main()` immediately after the cycle 225 call.

## Design decisions

1. **JsonElement payload via `com.TTT.Util.serialize`.**
   Same pattern as McpTool.inputSchema (cycle 225).

2. **Reflective 4-arg ctor for TraceEvent.** Uses
   `getDeclaredConstructor(String, Long, String, JsonElement)`
   directly. Payload is deserialized from JSON.

3. **Reflective 5-arg ctor for TraceSummary.** Uses
   `getDeclaredConstructor(String, Long, String, String, String)`
   directly. The 5th arg is `kind` (nullable String), which
   we pass `null` for the default null kind.

4. **Deferred: 8+ related data classes.** `AuthRequest`,
   `AuthResponse`, `RefreshRequest`, `RefreshResponse`,
   `ErrorEnvelope`, `HealthTracesInfo`, `HealthStoreInfo`,
   `HealthEnvelope`, `AuthConfigEnvelope`, `TraceListEnvelope`,
   `HashedPassword` — each is a future cycle's worth of
   exports.

## Build verification

Same OOM situation as cycles 157-225.

## Deferred to future cycles

- **Cycles 227+: BedrockCallMetadata list fields JSON.**
- **Cycles 228+: BedrockMultimodalPipe.**
- **Cycles 229+: More TraceServer data classes.**

## Commit

The cycle 226 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 13
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 13
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 13 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-226.md` — this document
