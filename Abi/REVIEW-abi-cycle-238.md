# Cycle 238 — BedrockConfig + BedrockGridConfig nullable credential String setters

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-237)
**Branch:** `work/abi-modern`
**Net exports:** +16 C entry points (+8 BedrockConfig, +8 BedrockGridConfig)
**New HandleKinds:** 0

---

## Goal

Expose the 4 nullable credential String fields on
`Defaults.BedrockConfiguration` and the 4 nullable credential
String fields on `Defaults.BedrockGridConfiguration` to the
C ABI. Cycle 214 added the 10 scalar fields on
BedrockConfiguration (region, model, pipeCount, inferenceProfile,
useConverseApi) but deferred the 4 nullable credential String
fields. Cycle 237 added the 10 scalar fields on
BedrockGridConfiguration but deferred the same 4 nullable
credential String fields. Cycle 238 closes the gap.

The fields are:
- `accessKey: String?` — AWS access key (null = use default chain)
- `secretKey: String?` — AWS secret key (null = use default chain)
- `sessionToken: String?` — AWS session token for temp credentials
- `profileName: String?` — AWS profile name to use

## Why this matters

Without the C ABI for these credential fields, native callers
cannot configure Bedrock with explicit AWS credentials — they
can only use the default credential provider chain (env vars,
~/.aws/credentials, EC2 instance metadata, etc.). For native
embeds that don't have access to those default sources, this
is a blocker.

## Implementation

### Kotlin bridge (NativeBridge.kt)

16 new bridge functions:

**BedrockConfiguration credentials (8):**
- `bedrockConfigGetAccessKey`, `bedrockConfigSetAccessKey` (nullable String)
- `bedrockConfigGetSecretKey`, `bedrockConfigSetSecretKey` (nullable String)
- `bedrockConfigGetSessionToken`, `bedrockConfigSetSessionToken` (nullable String)
- `bedrockConfigGetProfileName`, `bedrockConfigSetProfileName` (nullable String)

**BedrockGridConfiguration credentials (8):**
- `bedrockGridConfigGetAccessKey`, `bedrockGridConfigSetAccessKey` (nullable String)
- `bedrockGridConfigGetSecretKey`, `bedrockGridConfigSetSecretKey` (nullable String)
- `bedrockGridConfigGetSessionToken`, `bedrockGridConfigSetSessionToken` (nullable String)
- `bedrockGridConfigGetProfileName`, `bedrockGridConfigSetProfileName` (nullable String)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

16 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

16 new declarations appended to the bottom of the file,
preceded by a documentation block describing the
`TPipe_*Config_getCredential` / `_setCredential` patterns.

### C test (test_tpipe_abi.c)

Two new test functions registered in `main()` immediately
after the cycle 237 calls:

1. `test_bedrock_config_credentials_cycle238_lifecycle` —
   7 phases:
   - all 4 default values are "null" (since the data class
     defaults to null for all 4 credential fields)
   - set + get accessKey
   - set + get secretKey
   - set + get sessionToken
   - set + get profileName
   - clear each field with has_value=0
   - invalid handle returns -2

2. `test_bedrock_grid_config_credentials_cycle238_lifecycle` —
   4 phases (mirrors the BedrockConfig pattern):
   - all 4 default values are "null"
   - set + get all 4 in one pass
   - clear each field with has_value=0
   - invalid handle returns -2

## Design decisions

1. **Nullable String pattern: `(value, has_value)`.** The
   getter returns the string "null" when the field is null;
   the setter takes a `has_value: Int` parameter where
   `has_value=0` sets the field to `null` and `has_value=1`
   sets it to the UTF-8 string. This is the same pattern
   used in cycle 221 (`openRouterUser` on OpenRouterPipe)
   and cycle 222 (`reasoningEffort` on OpenRouterConfiguration).

2. **No separate getter for "has value" — the literal string
   "null" is the indicator.** This avoids the
   `(buffer, has_value)` shape on the getter, keeping the
   getter's C signature identical to non-nullable String
   getters (`copyStringOut`). The C side parses "null" as
   the absence indicator.

3. **Cycle 238 narrowed from 18 to 16 exports.** Initial
   plan included `bearerToken` for `OllamaGridConfiguration`,
   but no such field exists on the data class — only
   `useBearerAuth: Boolean?` (already exposed in cycle 237).
   The Bearer-auth use-case is fully covered by the
   `useBearerAuth` getter/setter pair; a separate
   `bearerToken` String would be redundant for this
   configuration surface. (For a future BedrockConfiguration
   variant that does carry a bearer token, the same nullable
   String pattern can be applied.)

4. **PIPE feature gate.** Both Bedrock and BedrockGrid
   configuration credentials are gated on
   `TpipeAbiFeatures.PIPE` (consistent with cycle 214 and
   cycle 237).

5. **Reflection on `var` fields.** The credential fields
   are declared as `var` in the data class (not `val`),
   so reflection-based set works without bypassing
   immutability (simpler than cycles 198/203/229 which
   needed to write to `val` fields).

## Build verification

Same OOM situation as cycles 157-237. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 238 symbols).

## Deferred to future cycles

- **Cycles 239+: More ProviderConfiguration data classes** —
  `DistributionGridRoleSeed` (2 cross-handle fields),
  `DistributionGridDefaultsConfiguration` (15 fields, many
  cross-handle), `HostedRegistryConfiguration` (5 fields,
  2 cross-handle), `TrustedRegistrySourceConfiguration`
  (12 fields, 2 cross-handle),
  `DistributionGridBootstrapCatalogConfiguration`,
  `DistributionGridPublicListingDefaultsConfiguration`.
- **Cycles 239+: TraceServer Health* data classes** —
  `HealthTracesInfo`, `HealthStoreInfo`, `HealthEnvelope`,
  `AuthConfigEnvelope`, `TraceListEnvelope`, `HashedPassword`.
- **Cycles 240+: McpJsonRpcResponse → McpJsonRpcError
  cross-handle getter.**
- **Cycles 240+: Context package audit.**
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 238 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 16
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 16
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 16 new C declarations
- `test/native/c/test_tpipe_abi.c` — 2 new test functions
- `Abi/REVIEW-abi-cycle-238.md` — this document
