# Cycle 188 — Pipe private fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-187)
**Branch:** `work/abi-modern`
**Net exports:** +8 C entry points

---

## Goal

Expose 8 Pipe private fields that were not previously exposed
via the C ABI:

- `p2pDescriptor: P2PDescriptor?` → cross-handle
- `p2pTransport: P2PTransport?` → cross-handle
- `p2PRequirements: P2PRequirements?` → cross-handle
- `containerObject: Any?` → cross-handle (`PUMP_STATION` stand-in)
- `parentInterface: P2PInterface?` → cross-handle (`PUMP_STATION` stand-in)
- `originalContextWindowSize: Int` → int getter
- `isExecutingAsReasoningPipe: Boolean` → bool getter
- `reasoningContentAlreadyTraced: Boolean` → bool getter

These complete the P2P cross-handle pattern across the four
major container types (Junction, MultiConnector, Connector,
Pipe). The previous cycle 156 exposed the P2P cross-handle
getters on Manifold; cycles 187/188 now cover Connector/Pipe;
cycle 186 covered MultiConnector.

## Implementation

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions added in a new cycle-188 section:

- 5 cross-handle getters using the existing
  `pipeGetChildHandle` helper from cycle 156.
- 3 simple field accessors (`originalContextWindowSize`,
  `isExecutingAsReasoningPipe`, `reasoningContentAlreadyTraced`)
  using `findPipeField` (cycle 145) for class hierarchy walking.

The simple getters are read-only: setting these from C would
break the Pipe's internal state machine (`originalContextWindowSize`
is set when the user calls `setContextWindow`, and the reasoning
flags are managed by `executeWithReasoningPipe`).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

8 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

8 new declarations after the cycle 187 Connector block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipe.Pipe` already has `allDeclaredFields: true`
  from prior cycles.

### C test (test_tpipe_abi.c)

`test_pipe_private_fields_cycle188_lifecycle` exercises the
new functions in 3 phases:

1. **Cross-handle defaults** — verify all 5 p2p*/container
   cross-handle getters return 0 (no value set) on a fresh
   Pipe.
2. **Simple field defaults** — verify
   `originalContextWindowSize` returns 32000, the two
   `is*` bool flags return 0.
3. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 187 call so
the test runs in the pre-34 window (pre-existing teardown
segfault hits after cycle 34).

## Design decisions

1. **`PUMP_STATION` stand-in for `containerObject` and
   `parentInterface`.** Same pattern as cycles 156/179/180/182/186/187.

2. **Read-only simple accessors.** The reasoning flags
   (`isExecutingAsReasoningPipe`, `reasoningContentAlreadyTraced`)
   are private state managed by the Pipe's execution path.
   Exposing setters would let C callers corrupt the
   execution-flow state machine. The same logic applies to
   `originalContextWindowSize` (it's a cache value set when
   the user calls `setContextWindow`).

3. **`originalContextWindowSize` is `@Transient`.** It's marked
   transient due to a known kotlinx.serialization bug. The
   value survives via the Java field, not via serialization.
   The new getter reads the field directly via reflection.

4. **Reusing `pipeGetChildHandle` and `findPipeField`.** Both
   helpers already exist (cycle 145/156). No new helper
   function is needed for cycle 188.

## Build verification

Same OOM situation as cycles 157-187. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **P2P lambda FFI candidates** — P2PRegistry.factory,
  P2PHostedRegistry.authMechanism, P2PRegistry.globalAuthMechanism
- **Debug + MCP package audit** — Trace, FailureAnalysis,
  PipeTracer
- **JunctionBindings** — still deferred (private data class)
- **More KillSwitch interface lambdas** — function-typed fields
- **Manifold remaining private fields** — runningSummary,
  managerContextWindowOverride (cycle 181 covered the
  first round), more pending

## Commit

The cycle 188 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 8 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 8 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 8 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pipe_private_fields_cycle188_lifecycle`) registered
  in `main()`
- `Abi/REVIEW-abi-cycle-188.md` — this document
