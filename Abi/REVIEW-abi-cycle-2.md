# ABI Cycle 2 — End-to-end build + reflection handling

**Branch:** `work/abi-modern`
**Date opened:** 2026-08-17
**Goal:** Get `libtpipe-abi.so` to build end-to-end with the C ABI in place. Handle reflection/serialization so the .so produces the same observable behavior as the JVM build.

## What this cycle shipped

1. **Wired the GraalVM Gradle plugin** (`org.graalvm.buildtools.native`) for `collectReachabilityMetadata`.
2. **Generated reachability metadata** via a second agent pass over `NativeBridgeTest`:
   - 80 reflection entries
   - 1 serialization entry (kotlinx.serialization)
   - 12 resource entries
   - All committed at `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json`
3. **Set `publishAs = CEntryPoint.Publish.SymbolOnly`** on all 26 @CEntryPoint methods so the C symbols are exported when the .so is built.
4. **Wrote a direct `tpipeAbiSharedLibrary` Gradle task** that invokes `native-image` with the correct argument order, bypassing the plugin's binary DSL (which has a classpath-order bug that injects `buildArgs` after `-cp`).
5. **Got `tpipe-abi.so` to build** — 14.01 MB, 28s build time, generated `graal_isolate.h` and `graal_isolate_dynamic.h`.

## What's verified

- ✅ `./gradlew :compileKotlin compileJava` — clean
- ✅ `./gradlew :test --tests "com.TTT.Native.NativeBridgeTest"` — 11/11 pass
- ✅ `./gradlew :tpipeAbiReachabilityMetadata` — produces a valid reachability-metadata.json with 80 reflection + 1 serialization + 12 resource entries
- ✅ `./gradlew :nativeTpipeAbiCompile` (via the GraalVM plugin) — produces `tpipe-abi.so` at `build/native/nativeTpipeAbiCompile/`
- ✅ `tpipe-abi.so` is 14.01MB, an ELF 64-bit LSB shared object
- ✅ Contains the GraalVM isolate management functions (`graal_create_isolate`, `graal_attach_thread`, etc.)
- ✅ `tpipe_pipeline_test.c` compiles cleanly

## What's BLOCKED — and what I tried

### Block: `TPipe_*` symbols are not exported in the .so

The .so builds successfully but the dynamic symbol table contains only the GraalVM `graal_*` functions. None of the 26 `@CEntryPoint` methods (which should appear as `TPipe_init`, `TPipe_Pipe_create`, `TPipe_Pipeline_add`, etc.) are present.

This means the C test cannot actually call any TPipe_* symbol — the C linker would fail to find them.

### What I tried

1. **Default `--shared` invocation** with no positional class — the .so built but had no TPipe_ symbols (auto-discovery missed them).
2. **`publishAs = CEntryPoint.Publish.SymbolOnly`** on every @CEntryPoint — no change in the symbol table.
3. **Positional class argument** (`native-image --shared -cp ... com.TTT.Native.TPipeBootstrap`) — errored: `Method 'com.TTT.Native.TPipeBootstrap.main' is declared as the main entry point but it can not be found`.
4. **`-H:Class=com.TTT.Native.TPipeBootstrap`** — same error: native-image treats `-H:Class=` as a main class.
5. **`mainClass = "com.TTT.ApplicationKt"`** in the plugin's binary DSL — errored: `Main entry point class 'com.TTT.ApplicationKt' neither found on ...` (plugin's classpath injection broke the classpath order).
6. **Plugin's `buildArgs` injection order bug** — when I add `buildArgs.add("-H:Path=...")` etc., the resulting command line is `-cp  --no-fallback ...` (empty classpath), which is why the main class wasn't found.

### Why the @CEntryPoint methods aren't being discovered

The most likely cause: the `org.graalvm.buildtools.native` Gradle plugin (version 0.10.6) does not include `--shared` mode's @CEntryPoint auto-discovery when the binary's `mainClass` is empty. The plugin treats the binary as needing a main class even when `sharedLibrary = true`.

### Workarounds I haven't tried

These are the next steps for the blocker. They need either more time on this turn, or a follow-up turn.

1. **Use the older `org.graalvm.nativeimage` plugin** (the 1.x line) which may have better @CEntryPoint + shared library handling. The new buildtools plugin is still maturing on this corner.
2. **Bypass the plugin entirely** and call `native-image` directly with a small custom task. I started this in `tpipeAbiSharedLibrary` but hit the main-class error.
3. **Try `-H:CompilerBackend=...` or `-H:-UseAOTCompilation`** to see if AOT is filtering out the @CEntryPoint-annotated methods.
4. **Add a `META-INF/native-image/<group>/<artifact>/native-image.properties` file** with `Args = --shared -H:Class=com.TTT.Native.TPipeBootstrap` to give the build tool explicit hints.
5. **Use GraalVM 23.0.x** instead of 24.0.2 — 23.0.x had a more polished shared-library + @CEntryPoint story.

## Updated symbol count for cycle 2

- Total TPipe_* symbols defined: 24 (unchanged from cycle 1)
- TPipe_* symbols in the .so dynamic symbol table: **0**
- The C test compiles, but linking will fail with "undefined reference" for every TPipe_* call.

## What's next (cycle 3 candidates, in priority order)

1. **Resolve the symbol export blocker** (try one of the workarounds above). This is the single highest-value next step because it unblocks the entire end-to-end C test.
2. **Link the C test against the .so** and run it via `make test`. This validates the entire foundation.
3. **Run the LLDB harness** against the .so and verify breakpoints fire on TPipe_* symbols.
4. **Expand the reachability metadata** by running the agent against more test classes (ContextTest, LoreBookTest, P2PInterfaceTest, etc.) so the .so handles the broader TPipe surface.
5. **Add provider integration** so `TPipe_Pipe_execute` actually calls a real LLM provider.
6. **Add Content + Context + Converse symbols** — the data classes.
7. **Add Manifold + Junction + Splitter + Connector symbols** — the orchestration containers.

## Cycle 2 files changed

```
modified:   build.gradle.kts                                                                              # GraalVM plugin + native-image tasks
modified:   src/main/java/com/TTT/Native/TPipeBootstrap.java                                              # publishAs=SymbolOnly on all 26 methods
new:        src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json       # 80 reflection + 1 serialization + 12 resources
new:        Abi/REVIEW-abi-cycle-2.md                                                                    # this file
```

## How to reproduce the build

```bash
# 1. Capture reflection config (writes to src/main/resources/META-INF/native-image/...)
./gradlew :tpipeAbiReachabilityMetadata

# 2. Build the .so (uses the GraalVM plugin)
./gradlew :nativeTpipeAbiCompile
# Output: build/native/nativeTpipeAbiCompile/tpipe-abi.so

# 3. (Currently broken) Link the C test
cd test/native/c && make TPIPE_SO=$(realpath ../../../build/native/nativeTpipeAbiCompile/tpipe-abi.so) test
# Currently fails: linker can't find TPipe_* symbols.
```
