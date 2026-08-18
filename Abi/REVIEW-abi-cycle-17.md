# Cycle 17 — PCP core (PcpRegistry, PcpThreadPool)

## Scope

The PCP (Pipe Context Protocol) subsystem is huge — 24 files, ~8,300
lines. Cycle 17 ships the two top-level entry points:

1. **`com.TTT.PipeContextProtocol.PcpRegistry`** — Kotlin singleton that
   owns the global `PcpContext` and dispatches incoming standalone PCP
   requests. Cycle 17 exposes the JSON-based get/set/clear/execute
   surface.
2. **`com.TTT.PipeContextProtocol.PcpThreadPool`** — bounded thread
   pool for PCP code-execution sandboxes. Cycle 17 exposes
   create/release + max-concurrency read.

The deeper surface (PcpFunctionHandler, KotlinExecutor, PythonExecutor,
JavaScriptExecutor, StdioExecutor, the four security managers,
PcpExecutionDispatcher, etc.) lands in later cycles.

## Symbols added (8)

### PcpRegistry (5 symbols, no handle)

| #  | C symbol                                       | What it does                                  |
|----|------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_PcpRegistry_getGlobalContextJson`       | Read the global PcpContext as JSON            |
| 2  | `TPipe_PcpRegistry_setGlobalContextJson`       | Set the global PcpContext from JSON           |
| 3  | `TPipe_PcpRegistry_clearGlobalContext`         | Reset the global context to default           |
| 4  | `TPipe_PcpRegistry_executeRequestJson`         | Run a single PcPRequest; return result JSON   |
| 5  | `TPipe_PcpRegistry_executeRequestsJson`        | Run a list of PcPRequest; return result JSON  |

### PcpThreadPool (3 symbols, per-instance handle)

| #  | C symbol                                       | What it does                                  |
|----|------------------------------------------------|-----------------------------------------------|
| 6  | `TPipe_PcpThreadPool_create`                   | Construct a new pool (max = 2 * cores)         |
| 7  | `TPipe_PcpThreadPool_release`                  | Shutdown the pool + release the handle        |
| 8  | `TPipe_PcpThreadPool_getMaxConcurrency`        | Read the max-concurrency cap                  |

## Design decisions

### JSON-based exchange for PcpContext and PcPRequest

`PcpContext` and `PcPRequest` are large `@Serializable` data classes
with nested option objects. Like the P2P surface in cycle 16, the C ABI
exchanges them as JSON via `com.TTT.Util.serialize` / `deserialize`.
This avoids wiring ~30 fields per type through typed accessor pairs.

The C tests confirm:
- A round-tripped PcpContext preserves the `transport` field.
- An empty list execute returns a valid JSON response (graceful
  failure for the empty function set).
- Malformed JSON returns INVALID_ARGUMENT (-5), not UNKNOWN (-1).

### TpipeAbiFeature.PCP added

`TpipeAbiFeatures.PCP` did not exist before cycle 17. Added the const
to both `TpipeAbiFeature.kt` and `TpipeAbiFeatures.java` and set
both to `true`. The bridge gates each call on this flag.

### PcpThreadPool.create() uses the existing static factory

`PcpThreadPool` does not have a public no-arg constructor; it has a
`companion object.create()` that returns a pool sized to
`2 * Runtime.availableProcessors()`. The C bridge calls this static
factory and wraps the result in a `PCP_THREAD_POOL` handle.

### PcpThreadPool release shuts down the pool

`PcpThreadPool.shutdown()` is called before `HandleRegistry.release`
so the executor is fully terminated when the handle is dropped. The
pool does not have a separate `reset` / `restart` path; the C side
must create a new pool to resume execution.

## Source modifications

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — added
  `PCP_THREAD_POOL` enum entry.
- `src/main/java/com/TTT/Native/TpipeAbiFeatures.java` — added
  `PCP = true`.
- `src/main/kotlin/com/TTT/Native/TpipeAbiFeature.kt` — added
  `const val PCP: Boolean = true`.
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 8 new bridge
  methods.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 8 matching
  `@CEntryPoint` declarations.
- `test/native/c/graalvm_abi.h` — 8 new function declarations.
- `test/native/c/test_tpipe_abi.c` — new `test_pcp_registry_lifecycle`
  and `test_pcp_thread_pool_lifecycle` functions.

## Test results

559/559 PASS. The cycle 17 tests add 20 new assertions:

- **PcpRegistry (17):** get-default-context, set+get round-trip
  (transport=Stdio preserved), clear+get (no Stdio in result),
  executeRequestJson graceful return, executeRequestsJson
  non-empty response, malformed-JSON INVALID_ARGUMENT.
- **PcpThreadPool (3):** create non-zero handle, getMaxConcurrency
  >= 2, release + invalid-handle release.

## Deferred to future cycles

- **PcpFunctionHandler / PcpFunctionExtensions** — function-call
  registration and dispatch. Needs the suspend-callback bridge for
  C-supplied function implementations; land in cycle 22+.
- **KotlinExecutor / PythonExecutor / JavaScriptExecutor** —
  code-execution surfaces. The Kotlin executor is small (244 lines)
  and could be exposed in cycle 22; Python/JS executors are 400+
  lines each and depend on external runtime tools.
- **StdioExecutor / StdioSessionManager** — stdio-driven PCP. The
  session manager is 297 lines and is the most important surface
  for AI agents that drive TPipe via shell.
- **Four security managers** (CommandSecurityManager,
  HttpSecurityManager, JavaScriptSecurityManager,
  KotlinSecurityManager, PythonSecurityManager) — the auth/safety
  hooks. Defer to cycle 22 alongside the rest of the auth/callback
  surface.
- **PcpStdioHost** — the stdio host for PCP (mirror of P2PStdioHost
  for the P2P surface). 80 lines; land with the stdio executor.
- **PcpExecutionDispatcher** — the internal dispatcher. 193 lines;
  not directly exposed (PcpRegistry delegates to it).
- **PcpInstructionGenerator / PcpResponseParser** — the AI-prompt
  generation and response-parsing helpers. Used by pipelines that
  teach an LLM to use PCP; the C ABI surface is JSON-based
  prompt/response exchange, which we can add in a later cycle if
  the host needs it.
