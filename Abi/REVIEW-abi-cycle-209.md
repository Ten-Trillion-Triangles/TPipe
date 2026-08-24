# Cycle 209 — TPipe-Bedrock provider module (audit + initial ABI)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-208)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points
**New HandleKinds:** 2 (`BEDROCK_PIPE`, `BEDROCK_CALL_METADATA`)

---

## Goal

Expose the TPipe-Bedrock provider module to the C ABI. Before
this cycle the C ABI could only create `DummyPipe` instances;
the actual provider implementations (BedrockPipe, OllamaPipe,
OpenRouterPipe, GenericOpenAIPipe) had no path into native
code. Cycle 209 introduces the first provider — Bedrock — as
a template for the other 3 provider modules (cycles 210-212).

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions:

- `createBedrockPipe` — factory that uses `Class.forName` +
  `getDeclaredConstructor().newInstance()` to instantiate a
  real `bedrockPipe.BedrockPipe` and allocate a
  `BEDROCK_PIPE` handle.
- `releaseBedrockPipe` — releases the handle and removes
  any per-pipe state from `PipeResultStash`.
- `bedrockPipeGetRegion` / `bedrockPipeSetRegion` —
  accessors for the private `region: String` field.
- `bedrockPipeGetReadTimeoutSeconds` /
  `bedrockPipeSetReadTimeoutSeconds` — accessors for the
  private `readTimeoutSeconds: Long` field (default 3600).
- `bedrockPipeGetLastCallMetadataHandle` — reads the private
  `lastCallMetadata: BedrockCallMetadata?` field via
  reflection and returns a `BEDROCK_CALL_METADATA` handle
  (or 0L if null).
- `bedrockPipeClearLastCallMetadata` — nulls the field.
- `releaseBedrockCallMetadata` — releases the child handle.
- 5 per-field accessors for `BedrockCallMetadata`:
  - `bedrockCallMetadataGetLatencyMs` — returns
    `latencyMs ?: -2L`.
  - `bedrockCallMetadataGetCacheReadInputTokens` —
    `cacheReadInputTokens ?: -2L`.
  - `bedrockCallMetadataGetCacheWriteInputTokens` —
    `cacheWriteInputTokens ?: -2L`.
  - `bedrockCallMetadataGetStopReasonJson` —
    `stopReason ?: "null"`.
  - `bedrockCallMetadataGetServiceTierOrdinal` — maps the
    AWS SDK `ServiceTierType` enum value to ordinal
    (0=standard, 1=priority, 2=default).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`
— BedrockPipe is a Pipe subclass, so it inherits the PIPE
gate (not a separate BEDROCK gate).

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file:

```c
tpipe_handle_t TPipe_BedrockPipe_create(graal_isolatethread_t* thread);
int TPipe_BedrockPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_getRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_BedrockPipe_getReadTimeoutSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_setReadTimeoutSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, long value);
tpipe_handle_t TPipe_BedrockPipe_getLastCallMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_clearLastCallMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockCallMetadata_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_BedrockCallMetadata_getLatencyMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_BedrockCallMetadata_getCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_BedrockCallMetadata_getCacheWriteInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockCallMetadata_getStopReasonJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_getServiceTierOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
```

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-Bedrock"))` so the
`bedrockPipe.BedrockPipe` class is on the runtime classpath
of the .so / .dll / .dylib. Previously Bedrock was only a
`testImplementation`, so the C ABI could not actually
instantiate it. `runtimeOnly` avoids a compile-time
dependency (the abi module's Kotlin source doesn't reference
BedrockPipe classes directly — only via `Class.forName`).

### AOT reflection

The `allDeclaredFields: true` + `allowUnsafeAccess: true`
settings already configured for the abi handle reflective
access to the private `region` and `readTimeoutSeconds`
fields. The `Class.forName("bedrockPipe.BedrockPipe")`
call uses the existing `runtimeClasspath` resolution at
native-image build time.

### C test (test_tpipe_abi.c)

`test_bedrock_provider_module_cycle209_lifecycle` exercises
the new functions in 8 phases:

1. **Create + release** — verify factory and release work.
2. **Default region** — verify "us-east-1".
3. **Set + get region** — round-trip "us-west-2".
4. **Default readTimeoutSeconds** — verify 3600.
5. **Set + get readTimeoutSeconds** — round-trip 7200.
6. **lastCallMetadata null by default** — getter returns 0.
7. **clearLastCallMetadata no-op when null** — succeeds.
8. **Invalid handle returns -2** for all setters/getters.

Registered in `main()` immediately after the cycle 208 call
so the test runs in the pre-34 window.

## Design decisions

1. **`Class.forName` factory.** BedrockPipe is not on the
   abi module's compile classpath (it's a sibling module).
   `runtimeOnly` keeps it off the compile graph, while
   `Class.forName` + `getDeclaredConstructor().newInstance()`
   at runtime works for both the JVM and native-image (the
   class is resolved from the runtime classpath at first
   use). This is the same pattern as the JNI factory
   functions in cycle 1+.

2. **`PIPE` feature gate, not `BEDROCK`.** BedrockPipe is
   `open class BedrockPipe : Pipe()`, so it's gated by the
   same `PIPE` flag as the base Pipe. There's no separate
   `BEDROCK` flag yet — a per-provider flag could be added
   later if a user wants Bedrock-specific exclusion.

3. **Two new HandleKinds.** `BEDROCK_PIPE` for the pipe
   itself, and `BEDROCK_CALL_METADATA` for the per-call
   data class. The data class is a `data class` with all
   `val` fields, so it doesn't need a setter.

4. **`ServiceTierType` ordinal mapping.** The AWS SDK
   `ServiceTierType` is a value class (not a Kotlin enum),
   so we read its `value` field via reflection and map
   common values ("standard"→0, "priority"→1, "default"→2).
   Unknown values return -2. This is a pragmatic mapping —
   a future cycle could expose the raw string instead.

5. **Deferred: toolUse/citations/guardAssessments.** The
   `BedrockCallMetadata` has 3 list fields of AWS SDK types
   (ToolUseBlock, Citation, GuardrailAssessment) that would
   require JSON dumping via kotlinx.serialization. The
   serialization context for these SDK types is not yet
   registered for AOT, so cycle 209 only exposes the
   primitive-valued fields.

## Build verification

Same OOM situation as cycles 157-208. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **Cycles 210-212: Other provider modules** —
  TPipe-Ollama, TPipe-OpenRouter, TPipe-GenericOpenAI. Each
  will follow the same pattern: factory + release + a
  handful of per-field accessors + the BEDROCK_PIPE-style
  cross-handle for any data classes the provider exposes.
- **TPipe-Bedrock deeper coverage** —
  - `BedrockMultimodalPipe` (725 lines) — separate subclass
    with its own per-field accessors.
  - `NovaPipe` and `NovaCanvasPipe` — additional Pipe
    subclasses.
  - `bedrockEnv` (388 lines) — env config, needs
    `BEDROCK_ENV` HandleKind if exposed.
  - `InferenceConfigCli` — CLI tool, out of scope for ABI.
  - `StreamingTerminal` (67 lines) — streaming utility.
  - `BedrockCallMetadata` list fields (toolUse,
    citations, guardAssessments) — need JSON dump support.
  - All the `set*`/`clear*` methods on BedrockPipe
    (performanceConfig, requestMetadata, promptVariables,
    tools, toolChoice, guardrail, serviceTier, etc.) — a
    future cycle will expose these.
- **Cycles 213-216: MCP, Defaults, TraceServer, Tuner** —
  other provider/support modules.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — `TraceEvent` per-field
  accessors are a future cycle.

## Commit

The cycle 209 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-Bedrock"))`
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_bedrock_provider_module_cycle209_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-209.md` — this document
