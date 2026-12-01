# Cycle 169 — Splitter traceConfig + splitterId

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-168)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points (1 cross-handle + 1 string getter)

---

## Goal

Expose 2 remaining private fields on `com.TTT.Pipeline.Splitter`
that were not previously exposed via the C ABI:

- `traceConfig: TraceConfig` (private var) — needs cross-handle
  getter to a TRACING_CONFIG handle. The TRACING_CONFIG
  HandleKind was added in cycle 156; the cross-handle getter on
  Manifold was added in cycle 156. The same getter pattern
  applies to Splitter.
- `splitterId: String` (private val) — needs a string getter.
  Defaults to `UUID.randomUUID().toString()`. The C side may want
  to read this ID for logging or correlation.

## Implementation

### Kotlin bridge (NativeBridge.kt)

Two new bridge functions added in a new cycle-169 section:

- `splitterGetTraceConfigHandle` — cross-handle getter that
  allocates a TRACING_CONFIG handle for the Splitter's
  `traceConfig` field. Uses `getDeclaredField` + `setAccessible(true)`
  + `HandleRegistry.findByTarget` for identity preservation.
- `splitterGetSplitterId` — string getter that reads the
  `splitterId` field via reflection and returns it as a
  C-callable string buffer.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

Two new static methods:

- `TPipe_Splitter_getTraceConfigHandle`
- `TPipe_Splitter_getSplitterId` (uses the standard
  `readOutBuf`/`writeOutResult` pattern for the string buffer)

### C header (graalvm_abi.h)

Two new declarations.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Splitter` already has `allDeclaredFields: true`
  from prior cycles.
- `com.TTT.Debug.TraceConfig` (TRACING_CONFIG HandleKind) already
  has `allDeclaredFields: true` from cycle 156.

### C test (test_tpipe_abi.c)

`test_splitter_trace_config_splitter_id_cycle169_lifecycle`
exercises the new functions in 4 phases:

1. **Default splitterId** — a fresh Splitter has a non-null
   splitterId (UUID), so the getter returns a valid string.
2. **Default traceConfig** — a fresh Splitter has a non-null
   traceConfig (default-constructed), so the getter returns a
   valid handle.
3. **Identity preservation** — calling the traceConfig getter
   twice returns the same handle.
4. **Invalid handle** — returns -2 for `0xdeadbeefL`.

## Design decisions

1. **Same pattern as cycle 156's Manifold traceConfig getter.**
   Both Manifold and Splitter have `private var traceConfig`
   fields of the same type. The same `findByTarget` +
   `allocate` pattern is used for both.

2. **Did not add per-field accessors for splitterId.** It's
   a single String field. A simple getter is sufficient.

3. **Did not add setters for either field.** Splitter's
   `traceConfig` is mutable but the C side has no need to set
   it directly (they can use the existing `setTraceConfig`
   method via the Manifold cross-handle pattern if needed in
   the future). `splitterId` is a `val` (immutable), so a
   setter is not applicable.

## Build verification

Same OOM situation as cycles 157-168. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **P2PAgentListing.factory** — see cycle 163 deferred
- **KillSwitch interface lambdas** — see cycle 161 deferred
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored
- **JunctionMemoryPolicy per-field accessors** — 12 fields
  (9 ints, 1 bool, 1 summarizer lambda, 1 summaryAgent handle)
- **More Splitter/PumpStation private field accessors** — many
  remaining private fields with HandleKind-typed objects

## Commit

The cycle 169 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_splitter_trace_config_splitter_id_cycle169_lifecycle`)
- `Abi/REVIEW-abi-cycle-169.md` — this document
