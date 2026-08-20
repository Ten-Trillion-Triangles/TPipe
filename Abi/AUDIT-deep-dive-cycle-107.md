# Deep-dive audit — TPipe public surface vs C ABI coverage

**Date:** 2026-08-19
**Branch:** `work/abi-modern` @ `dec51b23` (after cycle 107)
**Goal:** Identify which `com.TTT.*` (and equivalent root-package) public
types don't yet have C ABI coverage, and prioritize the next cycle targets.

## Headline numbers

- **507** public top-level types in TPipe's source tree
- **33** type-prefix families currently exposed as `TPipe_*` C symbols
- **1109** exported `TPipe_*` symbols (cumulative through cycle 107)
- **~170** types in non-Model/non-Dsl files that don't have a C ABI handle yet

The 397 "unexposed" types break down:
- 67 in `Pipeline/PumpStationModels.kt` — mostly internal trace events / state snapshots
- 35 in `Structs/ModelReasoning.kt` — feature toggle off (REASONING=false)
- 28 in `P2P/P2PHostedRegistryModels.kt` — P2P registry models
- 22 in `Pipeline/DistributionGridProtocolModels.kt` — wire-protocol DTOs
- 33 across ManifoldDsl, PumpStationDsl, DistributionGridDsl — DSL markers
- ~170 in feature-relevant files (Pcp.kt, P2P/*, Context/*, etc.) — **the actionable gap**

## Triage: actionable next cycles (Tier 1)

The 170 feature-relevant gap is a multi-cycle effort. Below is a
prioritized list of the most logical next cycle targets. Each can be one
or more cycles depending on how granular the cycle-scoping is.

### Cycle 108: PcpContext option data classes
- **Types:** StdioContextOptions, TPipeContextOptions, HttpContextOptions
- **Each has 5-10 fields** (StdioContextOptions: command, args, permissions, description, executionMode, sessionId, bufferId, workingDirectory, timeoutMs)
- **Pattern:** Same as cycle 107 (per-field handle, count + getJson(idx) + getAllJson + addJson + setJson + clear)
- **Estimated symbols:** ~30-50 (10 fields × 6 ops for the 3 lists would be 180, but only the option lists of PcpContext, not the option types themselves; per-field handle for the option types is a different shape)
- **Note:** These option types don't have their own list — they're stored as elements of the PcpContext lists. So cycle 108 should be per-field accessor handles for the option *types themselves*, not lists. Each option type would have ~10-15 symbols (create, release, per-field accessors).

### Cycle 109: Pcp data class companions
- **Types:** PcPRequest, PcPRequestList, ContextOptionParameter
- **Pattern:** Per-field handle for PcPRequest (std/tpipe/python/kotlin/javascript context options, argumentsOrFunctionParams, callParams); wrapper handle for PcPRequestList.
- **Estimated symbols:** ~25

### Cycle 110: Pipe data classes
- **Types:** TruncationPreview, TokenUsage, BudgetAllocations, TimeoutBundle, MultiPageBudgetStrategy
- **Pattern:** Per-handle getters on Pipe (e.g. `pipeGetTruncationPreview(handle, buf, sz)`) — these are *return values* of Pipe methods, not standalone objects. They could be deserialized from JSON rather than wrapped as handles.
- **Estimated symbols:** ~10-15 (just the JSON getters, not full handle-based mutation)

### Cycle 111: P2P data classes
- **Types:** AgentDescriptor (P2PDescriptor), AgentRequest, CustomJsonSchema
- **Pattern:** Per-field handle for AgentDescriptor (~10 fields) + per-field handle for AgentRequest (~10 fields).
- **Estimated symbols:** ~30-40

### Cycle 112: P2P hosted registry models
- **Types:** P2PHostedRegistryStore, P2PHostedRegistryPolicy, P2PHostedRegistryClient, P2PHostedRegistryAccessContext, P2PHostedRegistryPolicySettings, InMemoryP2PHostedRegistryStore, FileBackedP2PHostedRegistryStore, DefaultP2PHostedRegistryPolicy
- **Pattern:** Per-field handles for the 3-4 most-used types; the store/policy implementations are abstract or factory patterns, less critical for C ABI.
- **Estimated symbols:** ~20-30

### Cycle 113: P2P trusted registry models
- **Types:** P2PTrustedRegistrySource, P2PTrustedRegistrySourceStatus, P2PTrustedRegistryImportCollision, P2PTrustedRegistryAdmissionPolicy, P2PTrustedImportedAgentInfo, P2PAgentListing
- **Pattern:** JSON getters on P2PRegistry (e.g. `getP2PTrustedRegistrySourceJson`) — these are mostly return values of P2PRegistry methods, not standalone mutable objects.
- **Estimated symbols:** ~10-15

### Cycle 114: Context types
- **Types:** Dictionary, KeyBundle, LockRequest, LoreBookQueryResult, ContextElementSearchResult
- **Pattern:** Per-handle for KeyBundle and LockRequest; JSON getters for query results.
- **Estimated symbols:** ~15-20

### Cycle 115: Pipe.TruncationSettings deeper coverage
- **Types:** The `var` fields of TruncationSettings beyond what cycle 9/41/42 exposed.
- **Pattern:** Per-field setters/getters for the remaining 6+ TruncationSettings fields.
- **Estimated symbols:** ~12-15

### Cycle 116: Pipe.PipeTimeoutManager deeper coverage
- **Types:** The remaining TimeoutManager fields beyond cycle 72.
- **Estimated symbols:** ~10

### Cycle 117+: Manifold / Junction / PumpStation trace events
- **Types:** The 67 trace event classes in PumpStationModels.kt
- **Decision needed:** Are these user-facing data classes or just trace payloads? The current `PipeTracer` already exposes the trace JSON, so the C side gets them as JSON. Per-class C ABI probably not warranted.
- **Estimated symbols:** 0 (skip — already covered via PipeTracer JSON)

## Tier 2 (architectural, blocks many Tier 1+)

### Kotlin lambda FFI
- **Blocks:** ~30+ function-typed setters (Pipe.validator/transformation/failurePolicy, Pipeline.manager/init/finalize/failure/transformation/validator/completionCallback, Manifold.manager/workerInit/workerFinalize/failure, Junction.speakerSelector, PumpStation's many suspend/lambda fields, P2PRequirements.authMechanism, KillSwitch.onTripped)
- **Approach:** General-purpose FFI for Kotlin function types. The C side passes a struct describing a callback (token + function pointer + arg); the Kotlin shim wraps it as a function-typed value.
- **Estimated symbols:** 4-6 framework symbols (register_lambda, release_lambda, etc.) — opens up 30+ per-call setters.

### AOT reflection audit
- **Goal:** Identify all private fields accessed via Java reflection (cycles 102, 104, 105, 107 use this for PumpStation, JunctionBinding, KillSwitch) and ensure reachability-metadata.json registers them.
- **Approach:** Build a list of `getDeclaredField` call sites in NativeBridge.kt; cross-check against reachability-metadata.json. Add missing entries.
- **Estimated effort:** 1 cycle of audit + 1-2 cycles of metadata updates.

### Suspend singletons
- **Types:** P2PStdioHost (2 symbols), P2PHost (0 symbols) — mostly suspend-based
- **Approach:** Design how a `suspend` method on a Kotlin object is exposed to C. The cleanest path: wrap with `runBlocking` like the existing pipeExecute pattern.
- **Estimated symbols:** 5-10

## Tier 3 (low priority)

- DSL extension points (`*Dsl.kt` markers) — skip
- Reasoning model classes (`REASONING=false`) — skip until feature toggled
- MCP server types (`com/TTT/MCP/`) — separate scope
- Native/ types (CallbackRegistry, HandleRegistry) — internal, skip
- Internal security managers (HttpSecurityManager, etc.) — internal, skip unless explicit ask

## Recommended next cycle

**Cycle 108: PcpContext option data classes** is the natural next step
because:
1. It continues the cycle 107 pattern (per-field handle)
2. The option types are the natural unit of PcpContext configuration
3. They're small (10-15 symbols per type) and self-contained
4. They use the same JSON serialization (kotlinx.serialization)
5. Tests are easy to write (round-trip JSON)
