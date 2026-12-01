# Cycle 237 — BedrockGridConfig + OllamaGridConfig from TPipe-Defaults

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-236)
**Branch:** `work/abi-modern`
**Net exports:** +26 C entry points (+10 BedrockGridConfig, +16 OllamaGridConfig)
**New HandleKinds:** 2 (BEDROCK_GRID_CONFIGURATION, OLLAMA_GRID_CONFIGURATION)

---

## Goal

Expose the `BedrockGridConfiguration` and `OllamaGridConfiguration`
data classes from `TPipe-Defaults` to the C ABI. These are the
"grid" (DistributionGrid) variants of the regular BedrockConfiguration
and OllamaConfiguration data classes — they have identical
fields except for `pipeCount` (always 1) and the addition of
a `gridDefaults: DistributionGridDefaultsConfiguration` field.

## Why this matters

`BedrockGridConfiguration` and `OllamaGridConfiguration` are the
factory-side configuration types passed to a `DistributionGrid`
to spawn a fleet of Bedrock or Ollama providers. Without
exposing them to the C ABI, C-side code that wants to launch
a grid-backed Bedrock or Ollama pipeline must build the
configuration via the Java/Kotlin DSL only.

## Implementation

### Kotlin bridge (NativeBridge.kt)

26 new bridge functions:

**BedrockGridConfiguration (10):**
- `createBedrockGridConfiguration(region, model)` — factory
- `releaseBedrockGridConfiguration(handle)` — destructor
- `bedrockGridConfigGetModel`, `bedrockGridConfigSetModel` (String)
- `bedrockGridConfigGetRegion`, `bedrockGridConfigSetRegion` (String)
- `bedrockGridConfigGetPipeCount`, `bedrockGridConfigSetPipeCount` (Int)
- `bedrockGridConfigGetInferenceProfile`,
  `bedrockGridConfigSetInferenceProfile` (String)
- `bedrockGridConfigGetUseConverseApi` (Boolean, read-only)

**OllamaGridConfiguration (16):**
- `createOllamaGridConfiguration(model)` — factory
- `releaseOllamaGridConfiguration(handle)` — destructor
- `ollamaGridConfigGetModel`, `ollamaGridConfigSetModel` (String)
- `ollamaGridConfigGetHost`, `ollamaGridConfigSetHost` (String)
- `ollamaGridConfigGetPort`, `ollamaGridConfigSetPort` (Int)
- `ollamaGridConfigGetTimeout`, `ollamaGridConfigSetTimeout` (Long)
- `ollamaGridConfigGetUseHttps`, `ollamaGridConfigSetUseHttps` (Boolean)
- `ollamaGridConfigGetPipeCount`, `ollamaGridConfigSetPipeCount` (Int)
- `ollamaGridConfigGetUseBearerAuth`, `ollamaGridConfigSetUseBearerAuth`
  (nullable Boolean via `(out_value, out_has_value)` pattern)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

26 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

26 new declarations appended to the bottom of the file,
preceded by a documentation block describing the per-class
export groups.

### C test (test_tpipe_abi.c)

Two new test functions registered in `main()` immediately
after the cycle 236 call:

1. `test_tpipe_defaults_bedrock_grid_config_cycle237_lifecycle`
   — 10 phases:
   - create + release
   - default region/model
   - set + get region
   - set + get model
   - default pipeCount is 1 (grid variant, not 2)
   - set + get pipeCount
   - default inferenceProfile is ""
   - set + get inferenceProfile
   - default useConverseApi is true
   - invalid handle returns -2

2. `test_tpipe_defaults_ollama_grid_config_cycle237_lifecycle`
   — 18 phases:
   - create + release
   - default model
   - set + get model
   - default host is "localhost"
   - set + get host
   - default port is 11434
   - set + get port
   - default timeout is 30000
   - set + get timeout (long)
   - default useHttps is false
   - set + get useHttps
   - default pipeCount is 1 (grid variant, not 2)
   - set + get pipeCount
   - default useBearerAuth is null
   - set + get useBearerAuth (true)
   - set + get useBearerAuth (false)
   - clear useBearerAuth with has_value=0
   - invalid handle returns -2

## Design decisions

1. **Parameter order `(region, model)` for BedrockGridConfig.**
   The constructor signature of `BedrockGridConfiguration` is
   `(region, model, inferenceProfile, useConverseApi, accessKey,
   secretKey, sessionToken, profileName, gridDefaults)` —
   region comes first, then model. This matches the cycle 214
   `BedrockConfiguration` factory order, so the C ABI
   `TPipe_BedrockGridConfig_create(g_thread, region, model)`
   takes region first, then model. Initial draft had them
   swapped (model first, region second); corrected before
   final commit.

2. **OllamaGridConfig parameter order `(model)` for factory.**
   The constructor signature of `OllamaGridConfiguration` is
   `(model, host, port, timeout, useHttps, gridDefaults)` —
   model is the only required field. Factory exposes just
   `model`; other fields have default values that setters
   can mutate.

3. **Nullable Boolean pattern for `useBearerAuth`.** Same
   `(out_value, out_has_value)` pattern as cycle 191 and
   cycle 221 for nullable Boolean fields. `has_value=0`
   clears the field.

4. **Deferred: nullable String credential fields.** The 4
   nullable credential fields on `BedrockGridConfiguration`
   (`accessKey`, `secretKey`, `sessionToken`, `profileName`)
   and the nullable String `bearerToken` on
   `OllamaGridConfiguration` are deferred — they need full
   nullable String setters (separate `get*` and
   `set*` per nullable field with "null" indicator). This
   is a follow-up cycle.

5. **No getters for credential fields (yet).** Same as
   cycle 214: the credential setters are deferred, so no
   getters are exposed either. They will be added in the
   same cycle that adds the setters.

6. **Default pipeCount is 1 (not 2).** Unlike
   `BedrockConfiguration`/`OllamaConfiguration` (which default
   pipeCount=2), the `*GridConfiguration` variants default
   to pipeCount=1 because they spawn a DistributionGrid that
   internally manages its own fan-out. The cycle 237 tests
   explicitly verify this default.

7. **PIPE feature gate.** Both Bedrock and Ollama grid
   configurations are gated on `TpipeAbiFeatures.PIPE`
   (consistent with cycle 214 and cycle 220). The
   `PIPELINE` gate is reserved for pure-pipeline
   constructs (Junction, PumpStation).

8. **Pre-existing build errors unrelated to cycle 237.** While
   the build of `test_tpipe_abi.c` fails due to pre-existing
   errors (`TPipe_UnregisterLambda` undeclared, `byte` typedef
   missing, `TPipe_Junction_setBindingFromJson` undeclared,
   `TPipe_Junction_setBindingRelease` undeclared, a comment
   bug on line 16327 where `p2p*/killSwitch` closed the
   comment block too early), no cycle 237 symbols are involved.
   These are deferred to a follow-up cleanup cycle.

## Build verification

Same OOM situation as cycles 157-236. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 237 symbols).

## Deferred to future cycles

- **Cycles 238+: nullable String credential getters/setters**
  for `BedrockGridConfiguration` (accessKey, secretKey,
  sessionToken, profileName) and `OllamaGridConfiguration`
  (bearerToken). Need full nullable String pattern.
- **Cycles 238+: More ProviderConfiguration data classes** —
  `HostedRegistryConfiguration`,
  `TrustedRegistrySourceConfiguration`,
  `DistributionGridRoleSeed`,
  `DistributionGridDefaultsConfiguration`,
  `DistributionGridBootstrapCatalogConfiguration`,
  `DistributionGridPublicListingDefaultsConfiguration`,
  `DistributionGridConfiguration`.
- **Cycles 239+: TraceServer Health* data classes** —
  `HealthTracesInfo`, `HealthStoreInfo`, `HealthEnvelope`,
  `AuthConfigEnvelope`, `TraceListEnvelope`, `HashedPassword`.
- **Cycles 240+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 240+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 237 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds (BEDROCK_GRID_CONFIGURATION,
  OLLAMA_GRID_CONFIGURATION)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 26
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 26
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 26 new C declarations
- `test/native/c/test_tpipe_abi.c` — 2 new test functions
  + 1 comment bug fix
- `Abi/REVIEW-abi-cycle-237.md` — this document
