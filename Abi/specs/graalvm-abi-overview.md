# GraalVM Native ABI — Overview

**Status:** v2 (modernized restart of the `work/abi-kickoff` work against `main`)
**Branch:** `work/abi-modern`
**Base commit:** `92248e19` (main @ 2026-08-17)
**Java:** 24 (GraalVM CE 24.0.2)
**Targets:** `libtpipe-abi.so` (Linux), `tpipe-abi.dll` (Windows), `libtpipe-abi.dylib` (macOS)

## What this is

The TPipe GraalVM Native ABI is the C-callable surface that lets a native host process use every TPipe feature when TPipe is compiled to a shared library via `native-image --shared`. The host may be C, C++, Rust, Go, Zig, Swift, or anything else with a C FFI. The shared library is the only artifact the host links against; everything TPipe is reachable through the C symbol set.

The C ABI is **not** a re-implementation of TPipe. It is a wrapper. TPipe owns its own feature implementations; the C ABI's job is to expose every one of them, plus to provide the small number of services that **must** live on the C side because the JVM cannot host them (notably: C function pointer bindings — see `graalvm-abi-callback-bridge.md`).

## Design constraints (non-negotiable)

1. **No feature reduction.** No TPipe feature may be removed, simplified, or hidden to make the ABI tractable. Every public field of every public class that is reachable through the normal Kotlin/Java API must be reachable through the C ABI.
2. **No regression.** Existing TPipe behavior on the JVM classpath is the source of truth. The native-image build must produce the same observable behavior, modulo things that are intrinsically OS-process-level (signal handling, fork/exec, etc.).
3. **The C ABI is a wrapper.** TPipe internals are the implementation. The C ABI is a translation layer. Wrapper functions exist to be a wrapper, not to re-derive behavior.
4. **The user controls scope.** The end user picks which feature groups are compiled into the shared library. The full library contains everything; a lean library can omit any feature group at build time. See `graalvm-abi-feature-toggles.md`.
5. **Capability-based, not version-based.** Hosts negotiate features at runtime via `TPipe_getCapabilities`, not by linking against a particular version. Adding symbols is non-breaking.

## Layering

```
┌──────────────────────────────────────────────────────────┐
│  C / C++ / Rust / Go / Swift / ... host process          │
│  Links against libtpipe-abi.so (or .dll / .dylib)        │
└──────────────────────────────────────────────────────────┘
                           │
                           │  C function calls
                           ▼
┌──────────────────────────────────────────────────────────┐
│  TPipeBootstrap.java                                     │
│  @CEntryPoint declarations (one per exported symbol)     │
│  Namespaced: TPipe_<Feature>_<Method>                    │
└──────────────────────────────────────────────────────────┘
                           │
                           │  Pure Kotlin calls
                           ▼
┌──────────────────────────────────────────────────────────┐
│  NativeBridge.kt                                         │
│  Thin shim that converts primitive args to typed objects │
│  and routes into the real TPipe API.                     │
│  Where the C-side state lives (callbacks, lambdas).      │
└──────────────────────────────────────────────────────────┘
                           │
                           │  Internal TPipe calls
                           ▼
┌──────────────────────────────────────────────────────────┐
│  com.TTT.* — Pipe, Pipeline, Manifold, Junction,         │
│  DistributionGrid, Splitter, Connector, Context*,        │
│  P2P*, PipeContextProtocol, Util, etc.                   │
└──────────────────────────────────────────────────────────┘
```

The host never sees a `com.TTT.*` class. It only sees `TPipe_*` symbols plus the opaque `tpipe_handle_t` value type.

## Surface categories

The symbol set is grouped into feature groups. Each group is a Gradle DSL toggle; see `graalvm-abi-feature-toggles.md`. The current groups (cycle 1 scope in **bold**, deferred in *italic*):

- **CORE** — lifecycle, version, capabilities, error reporting
- **HANDLE** — opaque handle types and the handle registry (always on, never disabled)
- **PIPE** — `TPipe_Pipe_*` (~200+ symbols)
- **PIPELINE** — `TPipe_Pipeline_*` (~100+ symbols)
- **CONTENT** — `TPipe_Content_*`, `TPipe_Binary_*` (~50 symbols)
- **CONTEXT** — `TPipe_Context_*`, `TPipe_ContextWindow_*`, `TPipe_ConverseHistory_*` (~80 symbols)
- **MANIFOLD** — `TPipe_Manifold_*` (cycle 2+)
- **JUNCTION** — `TPipe_Junction_*` (cycle 2+)
- **DISTRIBUTION_GRID** — `TPipe_DistributionGrid_*` (cycle 2+)
- **SPLITTER** — `TPipe_Splitter_*` (cycle 2+)
- **CONNECTOR** — `TPipe_Connector_*` (cycle 2+)
- **P2P** — `TPipe_P2P_*` (cycle 2+)
- **MEMORY** — `TPipe_MemoryServer_*`, `TPipe_MemoryClient_*` (cycle 2+)
- **PIPE_CONFIG** — `TPipe_TPipeConfig_*` (cycle 2+)
- **TRUNCATION** — `TPipe_TruncationPreview_*` (cycle 2+)
- **TRACING** — `TPipe_Trace_*` (cycle 2+)
- **REASONING** — `TPipe_ReasoningRound_*` (cycle 2+)
- **CALLBACKS** — `TPipe_RegisterLambda` / `TPipe_ReleaseLambda` (always on, but only useful if a callback-using feature is enabled)
- **DISTRIBUTION_GRID_ENVELOPE** — custom serialization for cross-process handoff (cycle 3+)

Cycle 1 ships CORE + HANDLE + the C-side callback bridge + the build infrastructure. Pipe and Pipeline are the first TPipe features. Everything else cycles in.

## Symbol naming

`TPipe_<Group>_<Method>` — group is `Pipe`, `Pipeline`, `Context`, etc. (PascalCase, matches the Kotlin class). Method is the Kotlin method name in `snake_case`. Getters are `TPipe_Foo_getBar`. Boolean getters are `TPipe_Foo_hasBar` or `TPipe_Foo_isBaz` depending on the Kotlin naming. Builder setters are `TPipe_Foo_setBar`. For the full naming spec, see `graalvm-abi-symbol-export.md`.

## Handle model

Opaque 64-bit values of type `tpipe_handle_t`. A handle is a registry index into a JVM-side map. The map is `HandleRegistry` in `com.TTT.Native`. The map is generational: when a generation fills, the next `TPipe_create` starts a new generation. Each `TPipe_<T>_create` returns a handle; each `TPipe_<T>_release` removes it.

Handles are NOT thread-safe by themselves. The host owns concurrency. Two threads using the same handle simultaneously is the host's bug; TPipe will detect this in debug builds via a `Thread.holdsLock` check and log a warning.

## Error model

Every ABI function returns `TPipe_ErrorCode` (a 32-bit signed int) as the first return value, or `TPIPE_OK` (= 0) on success. The last error is stashed in a thread-local; `TPipe_getLastError` returns it as a JSON string. The error model and codes are defined in `graalvm-abi-symbol-export.md`.

## String model

C strings are UTF-8 null-terminated. The host allocates; the ABI copies. To pass a string back, the host passes a `char*` buffer and a `size_t` capacity. The ABI returns `TPIPE_ERR_BUFFER_TOO_SMALL` if the buffer is too small and sets `*required_size` so the host can reallocate. To return a string of variable size, the host passes `NULL` and `*required_size` is set to the required size including the null termin.

## Build

```bash
./gradlew tpipeAbiSharedLibrary
# Produces build/native-image/libtpipe-abi.so (or .dll / .dylib)
```

The Gradle task wires the GraalVM `native-image` CLI to the Kotlin/Java compile output, with the right `--shared`, `--no-fallback`, `--enable-monitoring`, and feature-toggle flags. See `graalvm-abi-feature-toggles.md` for the toggle mechanism.

## Test strategy

Each cycle runs:

1. **C test program** (`test/native/c/test_tpipe_abi.c`) — drives representative symbols from each enabled feature group, asserts behavior, returns 0 on success.
2. **LLDB harness** (`test/native/lldb/smoke.lldb`) — loads the .so, sets breakpoints on every entry point in cycle scope, calls them, prints state. Used for interactive debugging when the C test fails.
3. **Kotlin regression test** (`src/test/kotlin/com/TTT/Native/`) — exercises the Kotlin shim layer in isolation, no native-image required. Faster signal.

The C test is the gate. The Kotlin test is the development loop. The LLDB harness is the deep debugger.

## Constraints from main

This worktree is based on main at `92248e19`. The main branch has accumulated API changes since the old `work/abi-kickoff` was cut. Symbols and behavior we expose here must reflect the **current** main-branch TPipe, not the snapshot the old worktree saw. When in doubt, `git log main -- src/main/kotlin/...` for the file in question.

## Out of scope (deliberately)

- C++ wrapper. The surface is C; a C++ wrapper is a separate project.
- C++ class hierarchy. C symbols only.
- Stable ABI across major TPipe versions. The ABI is intentionally not version-pinned. Hosts use `TPipe_getCapabilities` to detect features.
