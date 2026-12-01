# Host Requirements

**Status:** v2 spec.

## What the host must provide

A process embedding `libtpipe-abi.so` (or .dll / .dylib) must:

1. **Provide a JVM, OR** be a process where the JVM is loaded alongside the .so. Native-image with `@CEntryPoint` produces a self-contained shared library that bundles the JVM-side state; the host does not need a separate Java installation. The .so is linked as a normal C library.

2. **Call `TPipe_init` before any feature TPipe_* symbol** (with the documented exception of `TPipe_getVersion`, `TPipe_getCapabilities`, `TPipe_isInitialized`, and `TPipe_errorString`, which are safe to call pre-init). Some pure factory routes currently permit pre-init allocation because internal initialization enforcement is not uniform; that is unsupported and must not be used as a host contract.

3. **Call `TPipe_shutdown` on process exit** (or on dynamic-reload boundary). For final Graal isolate teardown, call `TPipe_finalize` after `TPipe_shutdown`; this is terminal and must not be followed by `TPipe_init`.

4. **Pass UTF-8 strings.** The ABI assumes all C strings are valid UTF-8. The host's string type is its own concern; the host is responsible for transcoding.

5. **Honor handle ownership.** The host owns the handle value. The host is responsible for calling `TPipe_<T>_release` on every handle it creates. Failing to release leaks the handle. Failing to release before `TPipe_shutdown` is silently cleaned up at shutdown, but the host should not rely on that.

6. **Be thread-safe at the application level.** TPipe's internal state is thread-safe (Kotlin uses coroutines and synchronization primitives). The host is responsible for its own concurrency; the ABI does not serialize per-handle access.

7. **Provide a sane C calling environment.** The host must compile with a C compiler that supports C11 or later. The header uses C11 features (`_Generic`, `_Static_assert`, designated initializers in struct literals).

8. **Not call into the .so from signal handlers.** The C ABI is not async-signal-safe. Signals must be deferred to a worker thread before any TPipe_* call.

9. **Not call `TPipe_shutdown` from a finalizer / destructor / atexit handler that runs during process teardown after libc cleanup has begun.** Some libc operations (e.g. `free`, `dlclose`) are not safe to call from `atexit` on all platforms.

10. **Treat the .so as a "long-lived" dependency.** Loading and unloading the .so multiple times in a process is permitted (each unload must be preceded by `TPipe_shutdown`), but the typical pattern is one load per process.

## What the host does NOT need to provide

- **A Java installation.** The .so is self-contained.
- **A `JNIEnv*`.** All JNI calls happen inside the .so, behind the @CEntryPoint boundary. The host calls C functions only.
- **Thread management for TPipe-internal work.** TPipe manages its own coroutine scope and worker threads. The host calls C functions synchronously; if a TPipe operation would block, the host should call it on a worker thread.
- **A specific allocator.** All allocations inside the ABI are done by TPipe's internal allocator. The host's `malloc` is not invoked by TPipe.
- **Configuration of JVM flags.** Native-image's AOT compilation bakes the JVM configuration. The runtime lifecycle knob is the UTF-8 JSON object accepted by `TPipe_init`; it is not a retained `TPipe_InitOptions` struct.

## Reflection-sensitive values

The ABI deep-copy entrypoints delegate to TPipe's existing Kotlin `deepCopyInternal`; the JVM implementation itself is unchanged. `TPipe_Util_deepCopyHandle` uses the handle target's runtime class as the root, while `TPipe_Util_deepCopyHandleAs` accepts the caller's declared Java binary class name (for example, `java.lang.Object`) when erased call-site behavior matters. This preserves the JVM copier's actual semantics: data classes and supported collection contents are reconstructed, while non-data-class objects, map keys, and primitive arrays retain the same aliases as the JVM helper. The copier builds new data-class instances and writes mutable body properties on those copies; it does not clear or assign fields on the source object. User-defined constructors and property getters still execute during copying, so their own side effects or exceptions are preserved rather than retried as if the copy had succeeded. When the JVM copier returns the original object, the ABI returns the same raw handle with one additional registry ownership reference; release the returned alias once, then release the original handle once. This makes alias results independently releasable without changing the JVM object's identity or state.

Native Image must retain the Kotlin/Java reflection metadata used by that implementation. TPipe-owned and provider classes are registered automatically during native-image analysis. If an embedding places its own or another third-party data class in a mutable TPipe metadata graph, the class must be on the image build classpath and its package prefix must be supplied at build time with `-J-Dtpipe.abi.reflectionPrefixes=...` (or `TPIPE_ABI_REFLECTION_PREFIXES` through the build wrapper). A class introduced only after the image is built cannot be loaded or reflectively registered in a closed-world native image, so the ABI cannot promise JVM-equivalent detachment for that runtime-only type.

## What the host gets from TPipe

- The .so is self-contained with respect to the JVM and TPipe classes, but native-image may retain dynamic system-library dependencies selected by the target toolchain. The current Linux artifact, for example, requires libc and `libz.so.1`; the embedding host must provide the target platform's reported runtime libraries.
- The .so has no network listeners enabled by default. `{"enableRemoteMemory":true}` enables the in-process Ktor memory server on loopback; the host chooses the port with `TPIPE_HTTP_PORT` (default 8080).
- The .so does not write to the filesystem except where explicitly requested (e.g. memory persistence with `STORAGE_MODE_DISK_*`).
- The .so does not fork, exec, or spawn subprocesses. PCP's Python/Kotlin/JS executors do spawn subprocesses, but only when the host opts into a PCP feature and only at the host's request.

## Linking the .so

```bash
# Linux
gcc -o my_app my_app.c -L/path/to/lib -ltpipe-abi -Wl,-rpath,/path/to/lib

# macOS
clang -o my_app my_app.c -L/path/to/lib -ltpipe-abi -Wl,-rpath,/path/to/lib

# Windows (MSVC)
cl my_app.c /I\path\to\include /link /LIBPATH:\path\to\lib tpipe-abi.lib
```

The .so exports the symbols via standard C symbol tables. The host can also use `dlopen` / `dlsym` if it wants runtime symbol resolution:

```c
void* lib = dlopen("libtpipe-abi.so", RTLD_NOW);
TPipe_init_fn init = (TPipe_init_fn)dlsym(lib, "TPipe_init");
init(NULL);
```

The `tpipe-abi.h` header provides typedefs for this usage pattern.
