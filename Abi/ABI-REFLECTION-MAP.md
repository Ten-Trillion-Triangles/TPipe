# ABI Reflection Map

**Why this file exists.** The requirement for the native ABI is that reflection behaves *identically*
in native mode and JVM mode. A native image is closed-world: any type reached through
`Class.forName`, `getDeclaredField`, `getDeclaredConstructor`, or a dynamic `Proxy` exists in the
image only if it was registered at build time. When one is missing, the failure is not a build error
— it is a runtime exception on that one code path, in native mode only. That is a silent parity break,
so the registration surface has to be enumerated and kept honest rather than assumed.

This file is the starting point for the `reflection` sweep lens (see [ABI-SWEEP-LENSES.md](ABI-SWEEP-LENSES.md)).

## 1. Where the ABI uses reflection

Census of `TPipe-Native/src/main/kotlin/com/TTT/Native/NativeBridge.kt` (2026-09-25):

| mechanism | call sites (2026-09-25) | current (2026-10-24) | what it needs registered |
|---|---|---|---|
| `getDeclaredField` | 1,112 | 1,108 | each field, on each declaring class |
| `getMethod(` | 348 | 578 | each named method + its exact `parameterTypes` |
| `Class.forName` | 338 | 429 (389 single-line string args incl. templates, 91 composed) | each class, plus the members later read off it |
| `getDeclaredConstructor` | 71 | 75 | each constructor, with its parameter types |
| `getDeclaredMethod` | 19 | 19 | each named method + its exact `parameterTypes` |
| `primaryConstructor` / `callBy` | 4 / 4 | 6 / 6 | Kotlin reflection metadata **and** the constructor |
| `newProxyInstance` | 4 | 4 | the interface(s), via proxy configuration |

Two facts make this surface larger than it looks:

- **`Class.forName` targets are not all literal.** 154 are literal strings; 21 are composed by
  interpolation (`$prefix`, `$modelClass`, `$family`). The composed ones are the Bedrock content-block
  and Smithy `Document` variant families, which enumerate nested types by name at runtime. They are
  genuinely dynamic and cannot be found by grepping for a class name.
- **A `getDeclaredField` call needs the *field* registered, not just the class.** Registering a class
  does not grant access to its private members. This is why the registration below registers declared
  members rather than types alone.

## 2. The three registration sources

Reflection reachability for the ABI comes from three places, and a class is safe if **any one** of
them covers it. This is the key non-obvious point: **absence from a source's list does not mean a
class is unregistered.**

| # | source | scope | gated by feature group? |
|---|---|---|---|
| A | `TpipeAbiReflectionRegistrationFeature.java` — prefix scan | every class on the image class path whose name starts with one of 13 `APPLICATION_PREFIXES`; registers declared fields, constructors, and methods of each | yes, via `abi-reflection-feature-groups.properties` |
| B | checked-in `reachability-metadata.json` | 782 reflection entries (796 total across `reflection`/`resources`/`bundles`/`serialization`/`jni`) — third-party types named explicitly | yes — 693 of 782 entries are group-gated, 89 are always-on |
| C | checked-in `proxy-config.json` | 3 dynamic-proxy interfaces | yes — filtered on partial builds |

`APPLICATION_PREFIXES` (source A): `com.TTT.`, `Defaults.`, `bedrockPipe.`,
`aws.sdk.kotlin.services.bedrockruntime.model.`, `aws.smithy.kotlin.runtime.content.`, `ollamaPipe.`,
`openrouterPipe.`, `genericOpenAIPipe.`, `codexPipe.`, `aws.sdk.kotlin.services.bedrockagentcore.`,
`aws.sdk.kotlin.services.bedrockagentcorecontrol.`, `aws.sdk.kotlin.services.agentregistry.`,
`aws.sdk.kotlin.services.agentregistrycontrol.`, `env.`

Source A exists because the provider models and utility functions are reached through reflection and
an exercised-test tracing pass cannot prove it found them all — so the feature registers the whole
package rather than an enumerated list. Sources B and C exist for the third-party types that A's
prefixes deliberately do not cover.

`abi-reflection-feature-groups.properties` holds 32 prefix→group mappings and is the gate for all
three sources. Its longest-prefix match decides a class's group; a requirement of `*` means the class
is dropped from partial builds entirely.

## 2b. 2026-10-24 refresh of the registration sources

The three sources grew after the 2026-09-25 census; current figures (verified
against the working tree):

| # | source | current figure | 2026-09-25 figure |
|---|--------|----------------|-------------------|
| A | `TpipeAbiReflectionRegistrationFeature.java` `APPLICATION_PREFIXES` | **14** prefixes | 13 |
| B | `reachability-metadata.json` | **953 reflection entries / 943 distinct type names** (plus 12 resources, 1 serialization, 1 jni entry) | 782 |
| C | `proxy-config.json` | **4 dynamic-proxy interfaces** | 3 |

`abi-reflection-feature-groups.properties` still holds 32 prefix→group
mappings and gates all three sources; `io.ktor.server.engine.EmbeddedServer`
carries `allDeclaredMethods`+`allDeclaredConstructors` and is not group-gated
(always-on, as the 09-25 section already noted for the ktor family).

## 3. Verification performed

Static cross-check, 2026-09-25: every one of the 154 literal `Class.forName` targets in the bridge was
tested against the union of source A (prefix scan) and source B (metadata types). **Result: zero
targets are covered by neither.** The 21 composed targets were resolved by reading their bindings:

- `$prefix` → `aws.smithy.kotlin.runtime.content.Document` (line 56023) and
  `aws.sdk.kotlin.services.bedrockruntime.model` (line 56050) — both covered by source A.
- `$modelClass` → `aws.sdk.kotlin.services.bedrockruntime.model.${family}Block` — covered by source A.
- The remaining composed targets are Kotlin nested classes (`ContentBlock$Text`,
  `TraceServerRegistry$ClientSession`, `HashedPassword$Companion`), which prefix matching covers,
  since a nested class name begins with its enclosing class's package.

The ktor case is the instructive one. `io.ktor.websocket.WebSocketSession` is reached via
`Class.forName` and is **not** under any `APPLICATION_PREFIXES` entry — so source A does not cover it.
It is safe because a *different* source does: it has a `reachability-metadata.json` entry with
`allDeclaredMethods`, an entry in `proxy-config.json` (required, because the bridge builds a
`java.lang.reflect.Proxy` implementing it), and a `tracing` mapping in the feature-group properties so
a build that excludes `tracing` drops it. Grepping only the prefix list would have wrongly reported
this as a gap.

Partial-build filtering was verified by reading `build.gradle.kts:918-1004`: for a pruned build it
stages a filtered copy of the metadata, removing entries whose type is not selected by feature group
from `reflection`/`jni`/`serialization` **and** from `proxy-config.json`, using longest-prefix match,
and keeping unlisted third-party types (conservative default).

### 2026-10-24 re-verification

Re-ran the §3 cross-check against the current bridge (NativeBridge.kt ~79 k lines; 5,932
`@CEntryPoint` surface): **389** single-line literal `Class.forName` string arguments (including
Kotlin string templates such as `${family}`/`$wrapperName`) and **91** composed-argument call
sites were classified against the union of source A (14 Java-array prefixes + the 32 properties
mappings), source B (943 metadata type names), source C (4 proxy interfaces), and the Kotlin/JDK
stdlib. **Zero targets are covered by neither.** The two flags a naive grep raises are both
refuted: `io.ktor.server.engine.EmbeddedServer` is registered in `reachability-metadata.json` with
`allDeclaredMethods` + `allDeclaredConstructors` (TraceServer engine stop path, exercised by the
TraceServer C lifecycle fixture against a fresh image); `kotlin.jvm.internal.DefaultConstructorMarker`
is a Kotlin-stdlib synthetic used only for null-detection in synthetic-constructor invocation and
needs no registration. Interpolated targets (`$prefix`, `$modelClass`, `$sdkPrefix`,
`$family`, `$wrapperName`) resolve into the `bedrockruntime.model`/`smithy.kotlin`/
`agentcore*`/`agentregistry*` prefixes, all under source A.

## 4. What is NOT verified here

Static coverage is not runtime proof, and the distinction matters:

- **Execution proof now exists (2026-10-24, refreshed 2026-12-01).** The 2026-09-25 note that lldb could not attach is
  stale: in the 2026-12-01 cycle the broad C harness and the LLDB sweep ran against
  `native-image-20261201-main-8108b982-slice-e` (**6,170** exports) with **12,354/0** C assertions and
  all 6,170 breakpoint locations resolving under LLDB (4,850 hit by the broad suite; the rest by
  focused fixtures), clean inferior exit in both modes. Reflective paths, including the provider
  dispatch, AgentCore `Class.forName` bridges, and `StateHasher.kt` (`RuntimeState`,
  `kotlinx.serialization.Transient`, `kotlin.jvm.Transient`, `KClass.memberProperties` /
  `property.annotations`, explicitly registered in `TpipeAbiReflectionRegistrationFeature.java` and
  verified by `test_core_main_catchup_slice_a.c`), executed natively in those runs. The residual
  gap is *completeness of the registered set against future growth* (see below), not execution.
- **Drift is not automatically caught.** Sources B and C are hand-maintained against 1,112
  `getDeclaredField` call sites in generated code. A new reflective target in a package covered by
  neither A nor B would fail only at native runtime. The cross-check in §3 is the detector, and it
  should be re-run whenever the bridge grows a new reflective target.

## 5. Provenance caution

`TpipeAbiReflectionRegistrationFeature.java` — the source-A mechanism, and therefore the linchpin of
this whole document — **is untracked in git** as of 2026-09-25, as are the MCP client sources that
several header symbols depend on. A fresh checkout of `HEAD` does not contain them. Any completeness
claim about reflection coverage is therefore a claim about the working tree, not about the committed
tree.
