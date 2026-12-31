package com.TTT.Native;

import com.TTT.Native.NativeCallbackDispatcher;
import org.graalvm.nativeimage.hosted.Feature;
import org.graalvm.nativeimage.hosted.RuntimeForeignAccess;

/**
 * GraalVM Native Image {@link Feature} that pre-registers the FFM downcall
 * function descriptors used by {@link NativeCallbackDispatcher} at image
 * build time.
 *
 * <p>Why this is needed: the FFM API allows JVM code to call C function
 * pointers. In native-image, every downcall signature must be registered at
 * build time so the native-image builder can generate the corresponding
 * stub code. The runtime {@code Linker.downcallHandle(descriptor)} call
 * succeeds only for descriptors that were registered at build time via
 * {@link RuntimeForeignAccess#registerForDowncall}.
 *
 * <p>The descriptors registered here cover every callback downcall shape
 * used by the public callback kinds, including the later string, content,
 * pipeline, and PumpStation callback families.
 *
 * <p>Activation: pass {@code --features=com.TTT.Native.TpipeAbiForeignRegistrationFeature}
 * to {@code native-image}.
 */
public class TpipeAbiForeignRegistrationFeature implements Feature {

    @Override
    public void duringSetup(DuringSetupAccess access) {
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.STREAMING_TEXT_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.COMPLETION_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.P2P_REQUEST_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.VALIDATION_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.TRANSFORMATION_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.GENERIC_DESCRIPTOR);
        // Cycle 146: Lambda FFI new descriptors
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.BOOL_STRING_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.VOID_STRING_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.THROWABLE_STRING_VOID_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_NOARGS_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.STRING_NOARGS_DESCRIPTOR);
        // Cycle 147: Lambda FFI additional descriptor
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.STRING_CONTENT_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.LIBC_FREE_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.RESULT_DEALLOCATOR_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.SERIALIZER_PROVIDER_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.TWO_STRING_BOOL_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.VOID_TWO_STRING_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.BPE_ENCODER_DESCRIPTOR);
        // Cycle 150: MultimodalContent lambda callbacks
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.VOID_MMC_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.BOOL_MMC_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.MMC_MMC_DESCRIPTOR);
        // Cycle 151: Multi-arg lambdas
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.MMC_MMC_MMC_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.MMC_STRING_VOID_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.THROWABLE_MMC_VOID_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.BOOL_INT_VOID_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_MMC_HANDLE_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_MMC_BOOL_DESCRIPTOR);
        // Cycle 152: Pipeline lambda callbacks
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_MMC_VOID_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_HANDLE_MMC_VOID_DESCRIPTOR);
        // Cycle 154: Manifold lambda callbacks
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.MMC_HANDLE_BOOL_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.MMC_HANDLE_HANDLE_BOOL_DESCRIPTOR);
        // Cycle 161: Splitter lambda callbacks
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_VOID_DESCRIPTOR);
        // Cycle 168: PumpStation.revealWhen lambda callback
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.INT_STRING_BOOL_DESCRIPTOR);
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.BOOL_NOARGS_DESCRIPTOR);
        // Cycle 289: streaming completion callbacks
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.STREAMING_COMPLETE_DESCRIPTOR);
        // Cycle 290: P2P trusted-registry admission-filter callback
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_HANDLE_STRING_DESCRIPTOR);
        // Main 8108b982 Slice A: DITL messageFunction hook
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.STRING_HANDLE_STRING_DESCRIPTOR);
        // PumpStation healthTriggerFunction hook: (Handle) -> String?
        RuntimeForeignAccess.registerForDowncall(NativeCallbackDispatcher.HANDLE_STRING_DESCRIPTOR);
    }
}
