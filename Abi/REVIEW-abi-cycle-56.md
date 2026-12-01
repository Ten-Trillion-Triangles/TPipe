# Cycle 56 — Suspend-callback bridge: RuntimeForeignAccess Feature

## Goal

Fix the cycle 55 `ExceptionInInitializerError` by adding the
`Feature` class that pre-registers the 6 FFM downcall descriptors
at image build time. Without this registration, the runtime
`Linker.downcallHandle(descriptor)` calls inside
`NativeCallbackDispatcher`'s static init throw
`UnregisteredForeignStubException` (cycle 55) or
`ExceptionInInitializerError` (cycle 55b).

## Source mods

### New: `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java`

A GraalVM Native Image `Feature` implementation that registers
all 6 downcall function descriptors at image build time via
`RuntimeForeignAccess.registerForDowncall`. Implements
`Feature.duringSetup(DuringSetupAccess access)`.

```java
public class TpipeAbiForeignRegistrationFeature implements Feature {
    @Override
    public void duringSetup(DuringSetupAccess access) {
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.STREAMING_TEXT_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.COMPLETION_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.P2P_REQUEST_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.VALIDATION_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.TRANSFORMATION_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.GENERIC_DESCRIPTOR);
    }
}
```

### Build flag: `--features=...`

Added `--features=com.TTT.Native.TpipeAbiForeignRegistrationFeature`
to the `native-image` command in `build.gradle.kts`. Without
this flag, the Feature class would not be loaded during image
build and the downcall descriptors would not be registered.

### Visibility fix: `@JvmField` on the 6 descriptors

The 6 `FunctionDescriptor` fields in `NativeCallbackDispatcher`
needed `@JvmField` to be properly exposed as public static fields
to Java callers. Without `@JvmField`, Kotlin generates a private
getter that Java can't see (it sees the field as having "private
access"). The cycle 55 dispatcher had this latent issue but it
was masked by the missing Feature class.

## Findings during implementation

1. **`Feature` is in `org.graalvm.nativeimage.hosted`, not
   `org.graalvm.nativeimage`.** The first build failed with
   `cannot find symbol: class Feature` because the wrong package
   was imported. The `Feature` interface and its access
   interfaces (`DuringSetupAccess`, etc.) live in the
   `hosted` sub-package. The compile error was clear once
   corrected.

2. **`@JvmField` is required for `val` to be accessible from Java
   as a field.** Kotlin `val` inside an `object` compiles to a
   public field with a private getter. Java callers can only see
   the field through the getter, which Kotlin generates with
   package-private access. Adding `@JvmField` instructs Kotlin to
   emit a plain public static field, which Java can read
   directly. The error message "has private access" was the
   smoking gun.

3. **Build-time registration is the standard pattern for runtime
   FFM downcalls.** The GraalVM docs (verified via web search)
   confirm that `RuntimeForeignAccess.registerForDowncall` in a
   `Feature.duringSetup` is the supported way to make runtime
   `Linker.downcallHandle` calls succeed. Alternative approaches
   (META-INF `reachability-metadata.json` config files) work but
   are less type-safe.

4. **The end-to-end test now passes.** The C function pointer
   registered via `TPipe_RegisterLambda` is invoked from
   `NativeCallbackDispatcher.fireStreamingText` via the FFM
   downcall, the chunk bytes are copied into a short-lived
   `Arena`, the C side reads them, and the C side records the
   expected text. The DummyPipe's `execute()` result is "hello
   from cycle 55" (its default echo), and the callback received
   exactly that string (40 bytes including a trailing newline).

## Test results

```
[pipe suspend-callback bridge cycle 55]
  PASS  TPipe_RegisterLambda(STREAMING_TEXT)               token=2
  PASS  TPipe_Pipe_setCompletionCallbackToken(...)         rc=0
  PASS  TPipe_Pipe_executeWithCompletionCallback(...)       rc=0
  PASS  STREAMING_TEXT callback                            fired
  PASS  callback saw correct token                         token=2
  PASS  callback received chunk                            len=40
  PASS  callback chunk text                                text="hello from cycle 55..."
  PASS  TPipe_ReleaseLambda(...)                           rc=1
  PASS  TPipe_ReleaseLambda(stale token)                  rc=0
```

**Full suite:** 1730 PASS / 0 FAIL. The cycle 55's 4 end-to-end
test failures are now all PASS. The pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 56 result.

## Next step

Cycle 57+ can now use `NativeCallbackDispatcher` to fire C
function pointers from any JVM-side code path. The most
high-value next additions:

1. **`TPipe_Pipe_executeSync`** with `STREAMING_REASONING` and
   `PIPE_COMPLETION` callbacks — fires the reasoning text as it
   streams, then the completion handle.
2. **`TPipe_Pipeline_executeSync`** with the same surface — a
   pipeline run fires `PIPELINE_COMPLETION` on success.
3. **`TPipe_Pipe_abort`** and **`TPipe_Pipeline_pause/resume`** —
   the suspend methods that were previously blocked.
4. **Per-container streaming callbacks** — let the host set a
   STREAMING_TEXT callback on any of the 7 containers and have
   it fire as the container's internal async work produces text.

## ABI symbol count

Before cycle 56: 756 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 56:  756 TPipe_* function symbols (no new exports this
cycle) + 284 TPIPE_* defines (unchanged).

This is an internal cycle — the 2 new symbols from cycle 55
are now wired up end-to-end, no new exports.
