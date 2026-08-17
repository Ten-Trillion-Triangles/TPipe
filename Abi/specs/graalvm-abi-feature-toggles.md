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

    // Per-group tunables (most groups have none, but some do):
    pipe {
        maxSymbols = 256       // Hard cap on the number of Pipe symbols to export
    }

    // Build output:
    outputBaseName = "tpipe-abi"
    outputDirectory = layout.buildDirectory.dir("native-image").get().asFile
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
4. Emits a generated `build/generated/tpipeAbi/TpipeAbiSymbols.java` containing a `String[] SYMBOLS` list of all exported symbols, used to build the capability manifest.
5. (cycle 2+) Rewrites the per-group bootstrap files to remove @CEntryPoint annotations on disabled methods. This is the full pruning step. For cycle 1, all @CEntryPoint declarations are present at compile time, and disabled groups are runtime no-ops via the `if (!TpipeAbiFeatures.GROUP)` guard. The trade-off: cycle-1 pruning affects runtime behavior, not .so size.

## Why two-step (cycle 1 vs cycle 2)

The "right" way to prune symbols from a native-image .so is to remove @CEntryPoint declarations at compile time. That requires either source rewriting or annotation processing. Both add Gradle build complexity that distracts from the core goal of cycle 1: getting a working ABI for Pipe + Pipeline + the lifecycle.

The pragmatic cycle-1 approach: every @CEntryPoint is always present. The body checks the feature flag and returns `TPIPE_ERR_FEATURE_DISABLED` if disabled. Native-image's dead-code elimination prunes the implementation body, but the entry point still exists in the symbol table.

Cycle 2 adds the source-rewriting step. By then the bootstrap class will be large enough that the symbol table size matters.

## The host-visible effect (cycle 1)

A host that calls `TPipe_Junction_create` on a build with `junction` excluded gets `TPIPE_ERR_FEATURE_DISABLED` back. The host can check `TPipe_getCapabilities()` to see which groups are included and avoid calling symbols from excluded groups in the first place.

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

## Group list (cycle 1)

Cycle 1 ships:

- `core` — always on, cannot be disabled
- `handle` — always on, cannot be disabled
- `callbacks` — always on, the C-side bridge machinery
- `pipe` — toggleable
- `pipeline` — toggleable

Cycle 2+ adds: `content`, `context`, `converse`, `manifold`, `junction`, `distribution_grid`, `splitter`, `connector`, `p2p`, `memory`, `pipe_config`, `truncation`, `tracing`, `reasoning`, `distribution_grid_envelope`.

## Build flags passed to native-image

The Gradle task generates a `--features` argument (GraalVM-native) and a `--enable-monitoring` argument that reflect the user's selection. For groups that compile to a separate sub-image, the task also wires the classpath to include only the relevant bootstrap class.

For cycle 1, only `--shared --no-fallback --enable-monitoring=heapdump` are passed. The feature toggles compile down to runtime guards.
