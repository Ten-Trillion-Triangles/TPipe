# Feature Toggles

**Status:** v2 spec. Implements the user's "include as much or as little as you like" requirement.

## The DSL

The user controls scope via a Gradle DSL extension in `build.gradle.kts`:

```kotlin
tpipeAbi {
    // Default: every feature group is enabled. Override with include(...)
    // or exclude(...) to narrow.
    include("core", "pipe", "pipeline", "callbacks")

    // Or, by exclusion:
    exclude("distribution_grid", "junction", "manifold")

    // Build output:
    outputBaseName = "tpipe-abi"
    outputDirectory = layout.buildDirectory.dir("native-image").get().asFile
    // Optional prefixes for embedding-owned classes used by ABI reflection:
    reflectionPrefixes = "com.example.embedding."
    // Class directories/JARs containing those classes (use the platform path separator):
    reflectionClasspath = "/workspace/app/build/classes/kotlin/main:/workspace/app/build/libs/model.jar"
}
```

The default if the block is absent is `include(*)` — every group enabled, full library.

## The compile-time mechanism

A Gradle task named `generateTpipeAbiBootstrap` runs before `compileJava`. It:

1. Reads the `tpipeAbi { include(...) }` set.
2. Reads the source-tree `TPipeBootstrap.java` (or a per-group bootstrap class — see below).
3. Emits a generated file `build/generated/tpipeAbi/TpipeAbiFeatures.java` containing:
   ```java
   public final class TpipeAbiFeatures {
       public static final boolean CORE = true;
       public static final boolean PIPE = true;
       public static final boolean PIPELINE = true;
       // ... one constant per group
   }
   ```
4. Emits a generated `build/generated/tpipeAbi/TpipeAbiSymbols.java` containing a `String[] ENABLED_SYMBOLS` list of all selected symbols, used to build the capability manifest.
5. Rewrites the bootstrap source to remove `@CEntryPoint` annotations on disabled methods. Disabled groups are therefore absent from the resulting shared-library symbol table; enabled entrypoints still retain runtime feature guards for defensive error reporting.

## Physical pruning

The generated bootstrap is the authoritative compile-time selection boundary. The checked-in `TPipeBootstrap.java` remains the complete source template, while `generateTpipeAbiBootstrap` emits the selected copy used by `compileJava`. This keeps feature selection out of the ordinary JVM API while allowing native-image to physically omit excluded C symbols.

## The host-visible effect

A build with `junction` excluded does not export `TPipe_Junction_create` at all. The host must inspect `TPipe_getCapabilities()` before making optional calls, or resolve optional symbols dynamically. A conventional static link against a physically omitted symbol fails at link time; `TPIPE_ERR_FEATURE_DISABLED` is reserved for entrypoints that are present but reject an operation because a dependent runtime feature is unavailable.

The host's error-handling code should treat `TPIPE_ERR_FEATURE_DISABLED` as a permanent, expected condition — not as a bug. The recommended pattern:

```c
if (code == TPIPE_ERR_FEATURE_DISABLED) {
    // The build of libtpipe-abi.so that the host is linked against
    // was built without this feature group. Skip the feature.
    return;
}
if (code != TPIPE_OK) {
    // Real error. Log it.
}
```

## Group list

The complete default build enables every group:

- `core` — always on, cannot be disabled
- `handle` — always on, cannot be disabled
- `callbacks` — always on, the C-side bridge machinery
- `pipe` — toggleable
- `pipeline` — toggleable
- `context` — general Context and ContextWindow APIs; excludes ContextBank and ContextLock
- `memory` — ContextAccess, ContextBank, ContextLock, MetadataBank (with its swap and bank page mutexes), MemoryServer/Client, and MemoryIntrospection/Tools APIs
- `content`, `converse`, `manifold`, `junction`, `distribution_grid`, `splitter`, `connector`, `p2p`, `pipe_config`, `truncation`, `tracing`, `reasoning`, `distribution_grid_envelope`, and `pcp` — toggleable
- `codex` — Codex OAuth, credential/model-catalog support, and its GenericOpenAI transport dependency; independently selectable

ContextBank and ContextLock use `memory` because their entrypoints are guarded by
the MEMORY feature flag, even though their exported symbol names begin with
`TPipe_Context`. ContextAccess uses the same group because scopes govern
ContextBank operations. MetadataBank and its `TPipe_MetadataBankMutex_*` routes
belong to `memory` for the same reason: the source bootstrap guards all 30 of
them with `TpipeAbiFeatures.MEMORY`, and the Kotlin bridge in `NativeBridge.kt`
gates the same 30 functions with `TpipeAbiFeature.MEMORY`. A group assignment
based on the symbol prefix alone is not sufficient here — `TPipe_MetadataBank`
does not begin with `TPipe_Context`, so it fell through to the `pipe` fallback
and inverted the toggle: a memory-excluded build kept the routes (with the
primary guard rewritten to `PIPE`) and a memory-only build pruned them. The
generator asserts this classification, and it derives the assertion set from
the primary guards in `TPipeBootstrap.java`, so any new MEMORY-guarded entrypoint
whose name does not match a `memory` prefix fails the build instead of silently
landing in `pipe`. Selecting only `memory` therefore retains these exports and
their runtime gates agree.
`TPipe_ContextAccess_attenuateScopeForResourcesJson` additionally invokes a
host-registered kind-28 two-string Boolean callback from the always-on
`callbacks` bridge. The callback runs synchronously for containment checks,
is not retained by TPipe, and a missing, invalid, or failing callback result
does not grant the requested resource.
The additive `TPipe_Pipeline_*Scoped` execution variants belong to `pipeline`
and require `memory` at runtime; they install the supplied immutable scope
around the original JVM suspend execution so coroutine descendants inherit it.

## Build flags passed to native-image

The Gradle task generates a `--features` argument (GraalVM-native) and passes the selected classpath, output name, and path. For groups that compile to a separate sub-image, the task also wires the classpath to include only the relevant bootstrap class.

The native task passes `--shared --no-fallback`, the selected Graal features, the generated classpath, and the configured output name/path. Feature selection is applied during bootstrap generation before native-image analysis. The hosted builder uses one worker and a configurable heap (`TPIPE_NATIVE_IMAGE_PROCESSORS`, `TPIPE_NATIVE_IMAGE_HEAP`); `-PtpipeAbi.gc=Parallel|Serial` selects the builder collector, with the Serial path explicitly disabling the launcher's default Parallel collector first.

Reflection prefixes are forwarded as `-J-Dtpipe.abi.reflectionPrefixes=...`. Additional class directories/JARs can be supplied through `tpipeAbi.reflectionClasspath` (or `-PtpipeAbi.reflectionClasspath=...`) and are added both to Native Image's classpath and the hosted reflection scanner. Every class in an explicitly supplied reflection classpath entry is registered, so embedding-owned data classes do not require a guessed package prefix. The standalone wrapper accepts the same path-separated list through `TPIPE_ABI_REFLECTION_CLASSPATH`. TPipe-owned and provider classes are registered automatically. Every class named through a runtime string must still be present when the image is built; classes introduced only after image build cannot be loaded in a closed-world image.

For the repository's native integration test only, `-PtpipeAbi.includeReflectionTestFixtures=true` stages two isolated test classes and adds that staging directory to the image classpath. This is deliberately separate from normal builds; it avoids scanning the complete JUnit test classpath while allowing a C entrypoint to exercise a custom-prefix data class through the actual native reflection/deep-copy path.
