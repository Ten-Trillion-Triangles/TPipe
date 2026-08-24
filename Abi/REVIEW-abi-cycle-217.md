# Cycle 217 — BedrockPipe deeper coverage

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-216)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points

---

## Goal

Continue deepening the BedrockPipe ABI coverage from cycle
209. Cycle 209 added the basic factory + region + timeout
+ lastCallMetadata accessors. Cycle 217 adds the next batch:
- useConverseApi (Boolean)
- guardrail identifier + version
- performanceConfig (presence check + clear)
- serviceTier (enum ordinal)

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions:

- `bedrockPipeGetUseConverseApi` /
  `bedrockPipeSetUseConverseApi` — `protected var
  useConverseApi: Boolean` field.
- `bedrockPipeGetGuardrailIdentifier` /
  `bedrockPipeSetGuardrailIdentifier` — `private var
  guardrailIdentifier: String` field.
- `bedrockPipeGetGuardrailVersion` /
  `bedrockPipeSetGuardrailVersion` — `private var
  guardrailVersion: String` field.
- `bedrockPipeHasGuardrail` — returns 1 if
  `guardrailIdentifier.isNotEmpty()`.
- `bedrockPipeClearGuardrail` — sets identifier to "" and
  version to "DRAFT".
- `bedrockPipeHasPerformanceConfig` — returns 1 if the
  `performanceConfig: PerformanceConfiguration?` field is
  non-null.
- `bedrockPipeClearPerformanceConfig` — sets
  `performanceConfig = null`.
- `bedrockPipeGetServiceTierOrdinal` /
  `bedrockPipeSetServiceTierOrdinal` — maps the
  `BedrockPriorityTier` enum to/from ordinal
  (0=Standard, 1=Priority).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_bedrock_pipe_deeper_coverage_cycle217_lifecycle`
exercises the new functions in 13 phases.

Registered in `main()` immediately after the cycle 216 call.

## Design decisions

1. **Reflective access to `protected useConverseApi`.**
   Reflection bypasses the `protected` visibility, so the
   bridge can read/write the field directly.

2. **`BedrockPriorityTier` enum ordinals.** The enum has
   2 values: `Standard=0`, `Priority=1`. The bridge uses
   `Class.forName("bedrockPipe.BedrockPriorityTier").getDeclaredMethod("values").invoke(null)`
   to obtain the values array, then writes
   `values[ordinal]` to the field.

3. **`hasX` patterns for nullable types.** The C side
   gets a quick way to check whether a nullable field is
   populated without dealing with `outValue`/`outHasValue`
   pointer pairs. Useful for boolean check ergonomics.

4. **Deferred: 6+ remaining BedrockPipe fields.** `tools`
   (List<JsonObject>?), `toolChoice` (String?),
   `requestMetadata` (Map<String, String>?), `promptVariables`
   (Map<String, String>?), `streamingCallback`, and the
   `BedrockMultimodalPipe` subclass (725 lines) — each is a
   future cycle's worth of exports.

5. **Deferred: BedrockCallMetadata list fields.** The
   `toolUse`, `citations`, `guardAssessments` lists
   require JSON dumping via kotlinx.serialization. The
   AWS SDK types are not yet registered for AOT, so cycle
   217 only exposes the primitive-valued fields that
   cycle 209 already covered.

## Build verification

Same OOM situation as cycles 157-216.

## Deferred to future cycles

- **Cycles 218+: More Bedrock fields** — tools, toolChoice,
  requestMetadata, promptVariables, streamingCallback,
  BedrockMultimodalPipe.
- **Cycles 219+: More Ollama/OpenRouter/GenericOpenAI
  fields** — the 11+ deferred fields per provider.
- **Cycles 220+: More ProviderConfiguration data classes.**
- **Cycles 221+: More TraceServer data classes.**
- **Cycles 222+: More McpModels** — McpTool, McpResource,
  McpPrompt, etc.

## Commit

The cycle 217 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-217.md` — this document
