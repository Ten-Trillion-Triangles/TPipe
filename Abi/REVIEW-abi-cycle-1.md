# ABI Cycle 1 — Foundation + Pipe + Pipeline

**Branch:** `work/abi-modern` @ `92248e19` (cut from main, 2026-08-17)
**Date opened:** 2026-08-17
**Goal:** Stand up the modernized ABI worktree with a working foundation, the lifecycle + capability + callback bridge, and the first two TPipe features (Pipe and Pipeline) reachable from C.

## What this cycle ships

1. **Spec set** — 7 documents in `Abi/specs/` defining the layering, naming, error model, capability negotiation, lifecycle, host requirements, feature toggles, and callback bridge.
2. **Kotlin shim layer** (`src/main/kotlin/com/TTT/Native/`) — `TpipeNative`, `NativeBridge`, `HandleTypes`, `HandleRegistry`, `CallbackRegistry`, `TpipeAbiFeature`.
3. **Java bootstrap** (`src/main/java/com/TTT/Native/`) — `TPipeBootstrap` with @CEntryPoint declarations, `TpipeAbiFeatures`, `ErrorCode`.
4. **C public header** (`test/native/c/graalvm_abi.h`) — every cycle-1 symbol.
5. **C smoke test** (`test/native/c/test_tpipe_abi.c`) — drives every symbol and asserts expected return values.
6. **LLDB harness** (`test/native/lldb/smoke.lldb`) — interactive debugging.
7. **Kotlin regression test** (`src/test/kotlin/com/TTT/Native/NativeBridgeTest.kt`) — fast feedback loop.
8. **Build script** (`build-abi.sh`) — invokes `native-image --shared` to produce the .so.

## Symbol set shipped (cycle 1)

### Lifecycle (CORE, always on)
- `TPipe_init(const char* options_json) -> int`
- `TPipe_shutdown(void) -> int`
- `TPipe_isInitialized(void) -> int`
- `TPipe_getVersion(void) -> const char*`
- `TPipe_getCapabilities(void) -> const char*`
- `TPipe_getLastError(void) -> const char*`
- `TPipe_errorString(int code) -> const char*`

### Callback bridge (CALLBACKS, always on)
- `TPipe_RegisterLambda(int kind, void(*fn)(void), void* user_data) -> uint64_t`
- `TPipe_ReleaseLambda(uint64_t token) -> int`

### Pipe (PIPE, toggleable)
- `TPipe_Pipe_create(void) -> tpipe_handle_t`
- `TPipe_Pipe_release(tpipe_handle_t) -> int`
- `TPipe_Pipe_setName(handle, const char*) -> int`
- `TPipe_Pipe_getName(handle, char* buffer, int* buffer_size) -> int`
- `TPipe_Pipe_setSystemPrompt(handle, const char*) -> int`
- `TPipe_Pipe_getSystemPrompt(handle, char* buffer, int* buffer_size) -> int`
- `TPipe_Pipe_setUserPrompt(handle, const char*) -> int`
- `TPipe_Pipe_execute(handle) -> int` (cycle 1: returns PIPE_EXECUTION_FAILED if no provider)
- `TPipe_Pipe_getResultText(handle, char* buffer, int* buffer_size) -> int`

### Pipeline (PIPELINE, toggleable)
- `TPipe_Pipeline_create(void) -> tpipe_handle_t`
- `TPipe_Pipeline_release(tpipe_handle_t) -> int`
- `TPipe_Pipeline_setName(handle, const char*) -> int`
- `TPipe_Pipeline_getName(handle, char* buffer, int* buffer_size) -> int`
- `TPipe_Pipeline_add(pipeline_handle, pipe_handle) -> int`
- `TPipe_Pipeline_execute(handle) -> int` (cycle 1: runs the inner pipeline)
- `TPipe_Pipeline_getResultText(handle, char* buffer, int* buffer_size) -> int`

**Total cycle-1 exports:** 24 symbols.

## What this cycle does NOT ship (deferred to later cycles)

- Pipe provider integration (BedrockPipe, OllamaPipe, OpenRouterPipe, GenericOpenAI). Cycle 1 `TPipe_Pipe_execute` returns `TPIPE_ERR_PIPE_EXECUTION_FAILED` if the pipe has no provider.
- Content, Context, Converse, MiniBank symbols. Cycle 2.
- Manifold, Junction, DistributionGrid, Splitter, Connector symbols. Cycle 2.
- P2P, MemoryServer, MemoryClient symbols. Cycle 3.
- TPipeConfig, Truncation, Tracing, Reasoning symbols. Cycle 3.
- DistributionGridEnvelope. Cycle 4.
- Real JSON parser in `TPipe_init` (cycle 1 uses a hand-rolled subset parser; cycle 2 brings in `kotlinx.serialization`).
- `@CStruct` for the init options struct (cycle 1 passes JSON; cycle 2 introduces the proper C struct).
- Real codegen for `TpipeAbiFeatures.java` from the Gradle DSL (cycle 1 ships a hand-written file; cycle 2 wires the Gradle task).
- Real Gradle task for the native-image build (cycle 1 uses a shell script; cycle 2 wires native-image into Gradle).

## Design decisions made (and the user can override)

1. **Branch name:** `work/abi-modern`. Could be `work/abi-v2`, `work/abi-modernized`, etc.
2. **Worktree location:** `.worktrees/abi-modern/` matching the existing convention.
3. **Cycle-1 feature scope:** Pipe + Pipeline. Could have been Pipe + Pipeline + Manifold (no — Manifold is cycle 2 because it depends on the worker generalization landing cleanly).
4. **Init options:** JSON for cycle 1, struct for cycle 2.
5. **Build approach:** Shell script for cycle 1, Gradle task for cycle 2.
6. **String out-parameter protocol:** Two-parameter (buffer + in-out size). Matches the spec; differs from the old worktree's three-parameter convention.
7. **Generation-based handle model:** 16-bit generation + 8-bit kind + 40-bit index. Detects stale handles across shutdown/reinit cycles.

## Verification status

- **Kotlin compile:** Not yet attempted (next step in this turn).
- **C compile:** Not yet attempted.
- **C smoke test:** Not yet executed.
- **LLDB harness:** Skeleton only; no breakpoints exercised yet.
- **Native image build:** Not yet attempted (requires the gradle classpath to be available; we don't have the printTpipeAbiClasspath task defined yet — it's a known cycle-1 simplification).

## Known landmines

1. **Gradle classpath resolution:** The `build-abi.sh` script depends on a `:printTpipeAbiClasspath` task that doesn't exist. Either the user adds it, or we wire the native-image build into Gradle directly (cycle 2 work).
2. **Provider integration:** `TPipe_Pipe_execute` cannot succeed in cycle 1 because the pipe has no provider. The smoke test expects a non-OK return; this is by design.
3. **Generation overwrites:** If the user creates a Pipe in cycle N, runs TPipe_shutdown, and then tries to use the same handle in cycle N+1, the handle will resolve to null (generation mismatch). The user is expected to release before shutdown or accept the loss.
4. **The spec's `TPipe_InitOptions` C struct is not yet implemented at the C ABI level.** Cycle 1 passes a JSON string instead. Cycle 2 brings in `@CStruct`.

## How to verify this cycle

```bash
# 1. Compile the Kotlin + Java sources
cd .worktrees/abi-modern
./gradlew compileKotlin compileJava -x test -x javadoc --no-daemon

# 2. Run the Kotlin regression test
./gradlew test --tests "com.TTT.Native.NativeBridgeTest" --no-daemon

# 3. Build the .so (requires native-image on PATH, GraalVM CE 24+)
./build-abi.sh

# 4. Build and run the C smoke test
cd test/native/c
make TPIPE_SO=$(realpath ../../../build/native-image/libtpipe-abi.so) test

# 5. Run the LLDB harness (interactive)
lldb -s ../lldb/smoke.lldb -- test/native/c/test_tpipe_abi
```

## What's next (cycle 2)

1. Wire the `native-image` build into Gradle. The `tpipeAbi { ... }` DSL becomes a first-class Gradle extension. The `tpipeAbiSharedLibrary` task is registered automatically.
2. Add Content, Context, Converse, MiniBank symbols (~80+ symbols). These are the data classes that everything else reads from and writes to.
3. Add Manifold, Junction, Splitter, Connector symbols.
4. Add the per-Group bootstrap file split (one bootstrap class per feature group) so that `tpipeAbi { exclude("manifold") }` actually removes the @CEntryPoint declarations at compile time, not just the runtime guards.
5. Add provider integration so `TPipe_Pipe_execute` can actually call a real LLM provider. This is the inflection point where the C ABI becomes genuinely useful.
6. Codegen for `TpipeAbiFeatures.java` from the Gradle DSL.
7. `@CStruct` for the init options.
