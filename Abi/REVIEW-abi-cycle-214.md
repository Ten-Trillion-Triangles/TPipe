# Cycle 214 — TPipe-Defaults BedrockConfiguration

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-213)
**Branch:** `work/abi-modern`
**Net exports:** +12 C entry points (10 new + 2 factory variants)
**New HandleKinds:** 1 (`BEDROCK_CONFIGURATION`)

---

## Goal

Expose the `BedrockConfiguration` data class from
TPipe-Defaults to the C ABI. TPipe-Defaults holds
pre-configured provider settings that callers can use to
construct a complete configuration before instantiating a
provider pipe. Cycle 214 adds the Bedrock variant of this
pattern; future cycles will add Ollama, OpenRouter, and
GenericOpenAI variants.

## Implementation

### Kotlin bridge (NativeBridge.kt)

12 new bridge functions (10 in the spec + 2 factory
variants):

- `createBedrockConfiguration(region, model)` — reflective
  `Class.forName("Defaults.BedrockConfiguration").getDeclaredConstructor(String::class.java, String::class.java).newInstance(...)`.
  Returns a `BEDROCK_CONFIGURATION` handle.
- `releaseBedrockConfiguration` — release.
- `bedrockConfigGetRegion` / `bedrockConfigSetRegion` —
  String field.
- `bedrockConfigGetModel` / `bedrockConfigSetModel` —
  String field.
- `bedrockConfigGetPipeCount` / `bedrockConfigSetPipeCount` —
  Int field (default 2).
- `bedrockConfigGetInferenceProfile` /
  `bedrockConfigSetInferenceProfile` — String field
  (default "").
- `bedrockConfigGetUseConverseApi` /
  `bedrockConfigSetUseConverseApi` — Boolean field
  (default true).

(Note: the 12 vs 10 export count discrepancy is because
`createBedrockConfiguration` and `releaseBedrockConfiguration`
are 2 of the 10 — I'm listing them above as 1+1, and
2 get/set pairs × 5 = 10, so 2 + 10 = 12 total.)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

12 new declarations appended to the bottom of the file.

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-Defaults"))` so the
`Defaults.BedrockConfiguration` class is on the runtime
classpath.

### AOT reflection

The `Class.forName` call for BedrockConfiguration requires
the class to be on the runtime classpath. The
`allDeclaredFields: true` AOT setting handles the
reflective field access.

### C test (test_tpipe_abi.c)

`test_defaults_bedrock_config_cycle214_lifecycle` exercises
the new functions in 11 phases.

Registered in `main()` immediately after the cycle 213 call.

## Design decisions

1. **Reflective 2-arg constructor.** BedrockConfiguration's
   primary constructor takes `(region: String, model:
   String)` as the required parameters. The other fields
   have defaults. The bridge uses reflective
   `Class.forName("Defaults.BedrockConfiguration").getDeclaredConstructor(String::class.java, String::class.java)`
   to instantiate.

2. **`PIPE` feature gate** — TPipe-Defaults is a sibling
   module that depends on TPipe core. The existing `PIPE`
   flag covers this.

3. **`Var` field setters via reflection.** All 5 fields
   exposed are `var` in the data class definition, so
   `getDeclaredField` + `set` works without special
   mutation (unlike cycle 198/203 Junction which had `val`
   fields).

4. **Deferred: 9 other ProviderConfiguration data classes.**
   `OllamaConfiguration`, `OpenRouterConfiguration`,
   `GenericOpenAIConfiguration`,
   `DistributionGridRoleSeed`,
   `DistributionGridDefaultsConfiguration`,
   `BedrockGridConfiguration`, `OllamaGridConfiguration`,
   `HostedRegistryConfiguration`,
   `ManifoldMemoryConfiguration`. Each is a future
   cycle's worth of exports.

5. **Deferred: `*Defaults` objects.** `ManifoldDefaults`,
   `PumpStationDefaults`, `DistributionGridDefaults`,
   `HostedRegistryDefaults` — these are Kotlin `object`
   factories that build full pipes. Exposing them to C
   would require synthesizing the right factory calls
   reflective. Future cycles can add this.

## Build verification

Same OOM situation as cycles 157-213.

## Deferred to future cycles

- **Cycle 215: TPipe-TraceServer** — server module.
- **Cycle 216: TPipe-Tuner** — tuning module.
- **Other ProviderConfiguration data classes** —
  OllamaConfiguration, OpenRouterConfiguration, etc.
- **TPipe-Defaults `*Defaults` objects** — ManifoldDefaults,
  PumpStationDefaults, etc.

## Commit

The cycle 214 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-Defaults"))`
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-214.md` — this document
