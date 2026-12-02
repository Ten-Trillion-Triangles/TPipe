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
    -Dorg.gradle.jvmargs=-Xmx4g \
    -PtpipeAbi.outputDirectory="$OUTPUT_DIR" \
    -PtpipeAbi.outputBaseName="$ABI_BASE_NAME" \
    ${GRADLE_REFLECTION_PREFIXES[@]+"${GRADLE_REFLECTION_PREFIXES[@]}"} \
    ${GRADLE_REFLECTION_CLASSPATH[@]+"${GRADLE_REFLECTION_CLASSPATH[@]}"} \
    "$@"
if [ ! -f "$OUTPUT_DIR/$ABI_LIBRARY" ]; then
    echo "Build failed: expected platform shared library was not produced: $OUTPUT_DIR/$ABI_LIBRARY" >&2
    exit 1
fi
echo "Build complete: $OUTPUT_DIR/$ABI_LIBRARY"
exit 0
