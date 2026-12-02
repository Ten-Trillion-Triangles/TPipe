# Two-Tier Verification Gates & Operational Commands

Adjust `:TPipe-Native:` to `:` only if Phase 0 structure discovery detects a legacy root-project worktree without a `:TPipe-Native` subproject.

## Tier-1 Fast Inner-Loop Gate (Run After Every Slice)

```bash
# 1. Compile all modules + verify zero JVM binary API removals
./gradlew --no-daemon build -x test checkLegacyAbi

# 2. Run native JVM unit tests + targeted core/provider tests for the touched slice
./gradlew --no-daemon :TPipe-Native:test -PtestHeapSize=1g
# (Add targeted tests, e.g. :test --tests "*.YourTest" or :TPipe-OpenRouter:test)

# 3. Regenerate full bootstrap and verify Java <-> C header exact symbol parity
./gradlew --no-daemon :TPipe-Native:generateTpipeAbiBootstrap
python3 Abi/scripts/compare_native_symbols.py \
  --java TPipe-Native/src/main/java/com/TTT/Native/TPipeBootstrap.java \
  --header test/native/c/graalvm_abi.h

# 4. Run anti-regression & hygiene preflight audit against main
python3 .agents/skills/tpipe-abi-dev/scripts/abi_preflight_audit.py --audit-diff main
```

When Tier-1 is green, commit the verified slice locally on the worktree branch and log it in `~/.local/share/tpipe-abi/<worktree-slug>/PROGRESS.md`.

---

## Tier-2 Full Native Gate (Run at Every Cycle Boundary & Before Completion)

### 1. Build All-Groups Shared Library (`.so` / `.dylib` / `.dll`)

```bash
export TPIPE_NATIVE_IMAGE_HEAP=20g
export TPIPE_NATIVE_IMAGE_PROCESSORS=4

OUTPUT_DIR=build/native-image-cycle-all ./build-abi.sh
```

### 2. Verify Exact 3-Way Symbol Parity (Java == Header == ELF, 0 Duplicates)

```bash
python3 Abi/scripts/compare_native_symbols.py \
  --java TPipe-Native/src/main/java/com/TTT/Native/TPipeBootstrap.java \
  --header test/native/c/graalvm_abi.h \
  --elf build/native-image-cycle-all/libtpipe-abi.so
```

### 3. Run C Test Suite & LLDB Harness

> **Important:** Always redirect `< /dev/null` on LLDB `make` targets so interactive stdin cannot stall or mask exit codes.

```bash
SO_PATH="$PWD/build/native-image-cycle-all/libtpipe-abi.so"

make -C test/native/c TPIPE_SO="$SO_PATH" test
make -C test/native/c TPIPE_SO="$SO_PATH" test-symbol-manifest-parity
make -C test/native/c TPIPE_SO="$SO_PATH" test-sweep-gap-closure
make -C test/native/c TPIPE_SO="$SO_PATH" test-smoke-lldb < /dev/null
make -C test/native/c TPIPE_SO="$SO_PATH" test-sweep-gap-closure-lldb < /dev/null
# Also run every slice-specific C and LLDB target added in this cycle (with < /dev/null on LLDB targets).
```

### 4. Verify Feature-Toggle Physical Pruning (Reduced Build) + Restore Full Bootstrap

```bash
OUTPUT_DIR=build/native-image-cycle-reduced \
TPIPE_ABI_BASE_NAME=tpipe-abi-reduced \
./build-abi.sh -PtpipeAbi.include=core,handle,callbacks,pipe

# Verify reduced ELF exports match reduced generated bootstrap (0 leaked disabled-group symbols)
python3 Abi/scripts/compare_native_symbols.py \
  --java TPipe-Native/build/generated/tpipeAbiBootstrap/com/TTT/Native/TPipeBootstrap.java \
  --elf build/native-image-cycle-reduced/libtpipe-abi-reduced.so

make -C test/native/c \
  TPIPE_SO="$PWD/build/native-image-cycle-reduced/libtpipe-abi-reduced.so" \
  test-feature-selection

# CRITICAL: Always restore full all-groups bootstrap immediately after any reduced build!
./gradlew --no-daemon :TPipe-Native:generateTpipeAbiBootstrap --rerun-tasks
```

### 5. Full Offline JVM Suites, Dependency Boundary & API Parity

```bash
./gradlew --no-daemon \
  :test :TPipe-Native:test :TPipe-MCP:test :TPipe-Defaults:test \
  :TPipe-TraceServer:test :TPipe-Tuner:test :TPipe-Codex:test \
  :TPipe-OpenRouter:test :TPipe-AgentCore:test \
  :aggregateDependencyBoundaryCheck checkLegacyAbi \
  -PtestHeapSize=1g

# Run offline provider tests (excluding live-credential tests that require MINIMAX_API_KEY / AWS / local Ollama)
./gradlew --no-daemon :TPipe-GenericOpenAI:test \
  --tests "*Test" -PtestHeapSize=1g --continue
# Verify 0 non-live failures (inspect report; only AnthropicStreamingLiveTest / MiniMaxLiveTest may fail without keys).
```

> **Cleanup note:** Root `:test` can dirty tracked sample HTML trace files (`interactive-trace-test.html`, `splitter_trace_demo.html`). Check `git status --short` and restore generated test artifacts before committing.
