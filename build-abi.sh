#!/usr/bin/env bash
#
# Build the TPipe GraalVM Native ABI shared library.
#
# The Gradle-managed task owns source generation, compilation, metadata, and
# the native-image invocation. Keeping this script as a thin entrypoint makes
# the standalone build path use the same generated ABI as Gradle tests.
#
# Usage:
#   ./build-abi.sh            # builds the platform shared library in build/native-image/
#   ./build-abi.sh clean      # cleans the build output
#
# Requirements:
#   - Java 24 (GraalVM CE 24+ recommended)
#   - `native-image` on PATH
#   - The C toolchain (gcc/clang) for the smoke test

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

OUTPUT_DIR="${OUTPUT_DIR:-build/native-image}"
ABI_BASE_NAME="${TPIPE_ABI_BASE_NAME:-tpipe-abi}"

case "$(uname -s)" in
    Darwin*) ABI_LIBRARY="lib${ABI_BASE_NAME}.dylib" ;;
    MINGW*|MSYS*|CYGWIN*) ABI_LIBRARY="${ABI_BASE_NAME}.dll" ;;
    *) ABI_LIBRARY="lib${ABI_BASE_NAME}.so" ;;
esac

if [ "${1:-}" = "clean" ]; then
    rm -rf "$OUTPUT_DIR"
    echo "cleaned $OUTPUT_DIR"
    exit 0
fi

echo "[1/1] Building the ABI through the Gradle-managed native-image task..."
echo "       This runs generateTpipeAbiBootstrap before compilation, so selectable feature constants"
echo "       and the filtered TPipeBootstrap are always present in the standalone build path."
GRADLE_REFLECTION_PREFIXES=()
if [ -n "${TPIPE_ABI_REFLECTION_PREFIXES:-}" ]; then
    GRADLE_REFLECTION_PREFIXES=("-PtpipeAbi.reflectionPrefixes=${TPIPE_ABI_REFLECTION_PREFIXES}")
fi
GRADLE_REFLECTION_CLASSPATH=()
if [ -n "${TPIPE_ABI_REFLECTION_CLASSPATH:-}" ]; then
    GRADLE_REFLECTION_CLASSPATH=("-PtpipeAbi.reflectionClasspath=${TPIPE_ABI_REFLECTION_CLASSPATH}")
fi
"$ROOT/gradlew" :TPipe-Native:tpipeAbiSharedLibrary --no-daemon --console=plain \
    -PtpipeAbi.outputDirectory="$OUTPUT_DIR" \
    -PtpipeAbi.outputBaseName="$ABI_BASE_NAME" \
    "${GRADLE_REFLECTION_PREFIXES[@]}" \
    "${GRADLE_REFLECTION_CLASSPATH[@]}" \
    "$@"
if [ ! -f "$OUTPUT_DIR/$ABI_LIBRARY" ]; then
    echo "Build failed: expected platform shared library was not produced: $OUTPUT_DIR/$ABI_LIBRARY" >&2
    exit 1
fi
echo "Build complete: $OUTPUT_DIR/$ABI_LIBRARY"
exit 0

: <<'LEGACY_DIRECT_BUILD'

# 1. Compile the Kotlin sources we need (the Native/ tree, plus the
#    dependencies the bridge calls into: Pipe, Pipeline, ProcessName).
#    The Gradle `compileKotlin` task does this for the whole project; for
#    the ABI we just need the Native/ tree + the few TPipe classes the
#    bridge touches. Cycle 2 wires the full Gradle classpath.

echo "[1/3] Compiling Kotlin classes (Native/ tree + bridge dependencies)..."
KOTLINC="${KOTLINC:-$(command -v kotlinc || true)}"
if [ -z "$KOTLINC" ]; then
    echo "  error: kotlinc not on PATH. Set KOTLINC or add kotlinc to PATH." >&2
    exit 1
fi

# Get the full classpath from a Gradle dry-run.
CLASSPATH="$($ROOT/gradlew -q :printTpipeAbiClasspath 2>/dev/null || true)"
if [ -z "$CLASSPATH" ]; then
    echo "  error: could not resolve classpath. Add a :printTpipeAbiClasspath task or pass CLASSPATH=..." >&2
    exit 1
fi

"$KOTLINC" -d "$CLASS_OUTPUT_DIR" \
    -cp "$CLASSPATH" \
    -jvm-target 24 \
    src/main/kotlin/com/TTT/Native/*.kt

echo "[2/3] Compiling Java sources (TPipeBootstrap + error code)..."
JAVAC="${JAVAC:-$(command -v javac || true)}"
if [ -z "$JAVAC" ]; then
    echo "  error: javac not on PATH." >&2
    exit 1
fi

"$JAVAC" -d "$CLASS_OUTPUT_DIR" \
    -cp "$CLASS_OUTPUT_DIR:$CLASSPATH" \
    --release 24 \
    src/main/java/com/TTT/Native/*.java

# 2. Reachability metadata. The native-image build needs to know which
#    classes are reachable reflectively. We write a minimal one; cycle 2
#    will run GraalVM's tracing agent to generate a fuller one.
echo "[3/3] Writing reachability metadata and running native-image..."
mkdir -p "$OUTPUT_DIR/META-INF/native-image"
cat > "$OUTPUT_DIR/META-INF/native-image/tpipe-abi.json" <<EOF
{
  "name": "tpipe-abi",
  "image-kind": "shared-library",
  "entries": []
}
EOF

# 3. Run native-image. The --shared flag produces a .so; the
#    --no-fallback flag disallows falling back to JVM; the
#    --enable-monitoring=heapdump flag adds heap dump support.
NATIVE_IMAGE="${NATIVE_IMAGE:-$(command -v native-image || true)}"
if [ -z "$NATIVE_IMAGE" ]; then
    echo "  error: native-image not on PATH. Set NATIVE_IMAGE or add GraalVM bin/ to PATH." >&2
    exit 1
fi

"$NATIVE_IMAGE" \
    --shared \
    --no-fallback \
    --no-server \
    --enable-monitoring=heapdump \
    -H:Name="${ABI_LIBRARY%.*}" \
    -H:Class="$CLASS_OUTPUT_DIR" \
    -H:Path="$OUTPUT_DIR" \
    -cp "$CLASS_OUTPUT_DIR:$CLASSPATH" \
    -H:ReflectionConfigurationFiles="$OUTPUT_DIR/META-INF/native-image/tpipe-abi.json"

echo ""
echo "=========================================="
LEGACY_DIRECT_BUILD
echo "Build complete: $OUTPUT_DIR/$ABI_LIBRARY"
echo "Run smoke test: cd test/native/c && make TPIPE_SO=$ROOT/$OUTPUT_DIR/$ABI_LIBRARY test"
echo "=========================================="
