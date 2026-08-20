package com.TTT.Native;

import com.TTT.Native.TpipeAbiFeatures;
import com.TTT.Native.ErrorCode;
import com.TTT.Native.NativeBridge;
import com.TTT.Native.TpipeNative;
import com.TTT.Native.TpipeInitOptions;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CIntPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;

import java.nio.charset.StandardCharsets;

/**
 * The GraalVM @CEntryPoint surface. Every exported TPipe_* symbol is declared here.
 *
 * Conventions:
 *  - Every method has a C-visible name via `@CEntryPoint(name = "...", publishAs = CEntryPoint.Publish.SymbolOnly)`.
 *  - Every method returns an `int` (the {@link ErrorCode} value) for non-string returns,
 *    or a `CCharPointer` for string returns. The convention is: integer returns are
 *    error codes (0 = OK); string returns are the result and never an error (errors
 *    go through `TPipe_getLastError`).
 *  - Every method that takes a handle takes a `long` (the raw C value). The Java
 *    code converts to a [com.TTT.Native.TpipeHandle] via `TpipeHandle.fromRaw(...)`.
 *  - Every method that interacts with managed state takes an `IsolateThread` as its
 *    first parameter, per GraalVM convention. Pure constant-return methods
 *    (`TPipe_getVersion`, `TPipe_errorString`) omit it.
 *  - String-out parameters follow the contract: `char* buffer` (can be null for
 *    size-query) and `int* buffer_size` (in: capacity, out: required size including
 *    null terminator).
 *  - Every method body checks the feature flag via {@link TpipeAbiFeatures} and
 *    returns {@link ErrorCode#FEATURE_DISABLED} if disabled. Native-image's
 *    constant folding turns this into a single branch.
 *
 * @see Abi/specs/graalvm-abi-overview.md for the layering
 * @see Abi/specs/graalvm-abi-symbol-export.md for the naming + error model
 */
public final class TPipeBootstrap {

    private TPipeBootstrap() {
        // entry points only
    }

    //============================================= Lifecycle =====================================================================

    /**
     * Initialize TPipe. Safe to call multiple times; subsequent calls return
     * {@link ErrorCode#ALREADY_INITIALIZED}. Pass NULL to accept defaults.
     */
    @CEntryPoint(name = "TPipe_init", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_init(IsolateThread thread, CCharPointer optionsJson) {
        try {
            TpipeInitOptions opts = parseOptions(optionsJson);
            boolean ok = TpipeNative.INSTANCE.init(opts);
            return ok ? ErrorCode.OK : ErrorCode.ALREADY_INITIALIZED;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    /** Shut down TPipe. Idempotent. */
    @CEntryPoint(name = "TPipe_shutdown", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_shutdown(IsolateThread thread) {
        boolean ok = TpipeNative.INSTANCE.shutdown();
        return ok ? ErrorCode.OK : ErrorCode.NOT_INITIALIZED;
    }

    /** Returns 1 if initialized, 0 if not. No error path. */
    @CEntryPoint(name = "TPipe_isInitialized", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_isInitialized(IsolateThread thread) {
        return TpipeNative.INSTANCE.isInitialized() ? 1 : 0;
    }

    /** Returns the ABI/TPipe version as a UTF-8 string. Host must not free. */
    @CEntryPoint(name = "TPipe_getVersion", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static CCharPointer TPipe_getVersion(IsolateThread thread) {
        String v = TpipeNative.INSTANCE.abiVersion() + "/" + TpipeNative.INSTANCE.tpipeVersion();
        return CTypeConversion.toCString(v).get();
    }

    /**
     * Returns the capability manifest as a UTF-8 JSON string. Host must not free.
     * Safe to call before init.
     */
    @CEntryPoint(name = "TPipe_getCapabilities", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static CCharPointer TPipe_getCapabilities(IsolateThread thread) {
        return CTypeConversion.toCString(TpipeNative.INSTANCE.capabilitiesJson()).get();
    }

    /**
     * Returns the most recent error in the current thread as a UTF-8 JSON string.
     * Returns an empty string if no error has been set.
     */
    @CEntryPoint(name = "TPipe_getLastError", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static CCharPointer TPipe_getLastError(IsolateThread thread) {
        return CTypeConversion.toCString(TpipeNative.INSTANCE.lastErrorJson()).get();
    }

    /**
     * Returns the symbolic name for an error code as a UTF-8 string. Host must not free.
     * Pure function; safe to call before init.
     */
    @CEntryPoint(name = "TPipe_errorString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static CCharPointer TPipe_errorString(IsolateThread thread, int code) {
        return CTypeConversion.toCString(TpipeNative.INSTANCE.errorName(code)).get();
    }

    //============================================= Callback bridge =====================================================================

    /**
     * Register a C function pointer for use as a TPipe callback. The host supplies
     * the kind, the function pointer, and optional user data. Returns a non-zero
     * token on success, 0 on failure.
     */
    @CEntryPoint(name = "TPipe_RegisterLambda", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_RegisterLambda(IsolateThread thread, int kind, long function, long userData) {
        if (!TpipeAbiFeatures.CALLBACKS) return 0L;
        try {
            com.TTT.Native.CallbackRegistry.CallbackKind k =
                com.TTT.Native.CallbackRegistry.CallbackKind.fromInt(kind);
            return com.TTT.Native.CallbackRegistry.INSTANCE.register(k, function, userData);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    /**
     * Release a previously registered callback. Returns 1 if the token was found
     * and removed, 0 if not.
     */
    @CEntryPoint(name = "TPipe_ReleaseLambda", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ReleaseLambda(IsolateThread thread, long token) {
        if (!TpipeAbiFeatures.CALLBACKS) return 0;
        try {
            return com.TTT.Native.CallbackRegistry.INSTANCE.release(token) ? 1 : 0;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0;
        }
    }

    //============================================= Pipe suspend-callback bridge (Cycle 55) ==========
    //
    // 2 new exports. The first end-to-end test of the FFM-based callback
    // dispatcher: register a STREAMING_TEXT callback token on a Pipe,
    // execute the pipe, and the bridge fires the C function pointer
    // with the result text.

    @CEntryPoint(name = "TPipe_Pipe_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_executeWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_executeWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeExecuteWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe PIPE_COMPLETION bridge (Cycle 60) ==========
    //
    // 2 new exports. The PIPE_COMPLETION callback kind fires with
    // (uint64_t token, tpipe_handle_t pipe, tpipe_handle_t content).
    // The C side receives a content handle wrapping the result; the
    // content handle is released by the bridge when the callback
    // returns, so the C side must copy any data it needs first.

    @CEntryPoint(name = "TPipe_Pipe_setPipeCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setPipeCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetPipeCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_executeWithPipeCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_executeWithPipeCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeExecuteWithPipeCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe VALIDATION bridge (Cycle 61) ==========
    //
    // 2 new exports. The VALIDATION callback fires before pipe
    // execution with a content handle wrapping the user prompt.
    // The C side returns 1 (valid) or 0 (invalid); 0 means
    // -204 (VALIDATION_REJECTED) is returned without running the
    // pipe.

    @CEntryPoint(name = "TPipe_Pipe_setValidationCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setValidationCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetValidationCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_executeWithValidationCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_executeWithValidationCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeExecuteWithValidationCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe TRANSFORMATION bridge (Cycle 62) ==========
    //
    // 2 new exports. The TRANSFORMATION callback fires before
    // pipe execution with a content handle wrapping the user
    // prompt; the C side returns a new content handle with the
    // transformed prompt. The bridge uses the transformed text
    // as the new user prompt.

    @CEntryPoint(name = "TPipe_Pipe_setTransformationCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setTransformationCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetTransformationCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_executeWithTransformationCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_executeWithTransformationCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeExecuteWithTransformationCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe P2P_REQUEST bridge (Cycle 63) ==========
    //
    // 2 new exports. The P2P_REQUEST callback returns a
    // tpipe_handle_t (response handle), not an int — the
    // success/failure distinction is whether the returned
    // handle is non-zero (success) or 0 (no callback
    // registered / callback failed / returned null).

    @CEntryPoint(name = "TPipe_Pipe_setP2PRequestCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setP2PRequestCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetP2PRequestCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_dispatchP2PRequestWithCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_dispatchP2PRequestWithCallback(IsolateThread thread, long handle, long requestHandle) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return 0L;
        try { return NativeBridge.INSTANCE.pipeDispatchP2PRequestWithCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), com.TTT.Native.TpipeHandleJvm.fromRaw(requestHandle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    //============================================= Pipe GENERIC bridge (Cycle 64) ==========
    //
    // 2 new exports. The GENERIC callback fires with a raw
    // byte payload. Useful for raw LLM tokens or any
    // opaque payload.

    @CEntryPoint(name = "TPipe_Pipe_setGenericCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setGenericCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetGenericCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_fireGenericCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_fireGenericCallback(IsolateThread thread, long handle, CCharPointer data, int dataLen) {
        if (!TpipeAbiFeatures.PIPE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] bytes = null;
            if (data.isNonNull() && dataLen > 0) {
                bytes = new byte[dataLen];
                for (int i = 0; i < dataLen; i++) bytes[i] = data.read(i);
            } else {
                bytes = new byte[0];
            }
            return NativeBridge.INSTANCE.pipeFireGenericCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Pipeline suspend-callback bridge (Cycle 57) ==========
    //
    // 2 new exports. Mirrors cycle 55's Pipe set but for Pipeline.

    @CEntryPoint(name = "TPipe_Pipeline_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_executeWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_executeWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineExecuteWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipeline PIPELINE_COMPLETION bridge (Cycle 60) ==========
    //
    // 2 new exports. The PIPELINE_COMPLETION callback kind fires with
    // (uint64_t token, tpipe_handle_t pipeline, tpipe_handle_t content).
    // Mirrors cycle 60's PIPE_COMPLETION but for Pipeline.

    @CEntryPoint(name = "TPipe_Pipeline_setPipelineCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setPipelineCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineSetPipelineCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_executeWithPipelineCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_executeWithPipelineCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineExecuteWithPipelineCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Per-container callbacks (Cycle 59) ============
    //
    // 14 new exports: 2 per container for 7 P2PInterface containers.

    // -- Manifold --
    @CEntryPoint(name = "TPipe_Manifold_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Manifold_runWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_runWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldRunWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // -- Junction --
    @CEntryPoint(name = "TPipe_Junction_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Junction_runWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_runWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionRunWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // -- Connector --
    @CEntryPoint(name = "TPipe_Connector_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.connectorSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Connector_executeWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_executeWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.connectorExecuteWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // -- MultiConnector --
    @CEntryPoint(name = "TPipe_MultiConnector_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.multiConnectorSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_MultiConnector_executeWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_executeWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.multiConnectorExecuteWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // -- Splitter --
    @CEntryPoint(name = "TPipe_Splitter_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Splitter_executeWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_executeWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterExecuteWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // -- DistributionGrid --
    @CEntryPoint(name = "TPipe_DistributionGrid_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.distributionGridSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_runWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_runWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.distributionGridRunWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // -- PumpStation --
    @CEntryPoint(name = "TPipe_PumpStation_setCompletionCallbackToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setCompletionCallbackToken(IsolateThread thread, long handle, long token) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetCompletionCallbackToken(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), token); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_runWithCompletionCallback", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_runWithCompletionCallback(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE || !TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationRunWithCompletionCallback(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe =====================================================================

    @CEntryPoint(name = "TPipe_Pipe_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_create(IsolateThread thread) {
        if (!TpipeAbiFeatures.PIPE) return 0L;
        try {
            return NativeBridge.INSTANCE.createPipe();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_release(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.releasePipe(handle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setName(IsolateThread thread, long handle, CCharPointer name) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pipeSetName(handle, s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pipeGetName(handle, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setSystemPrompt(IsolateThread thread, long handle, CCharPointer prompt) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = prompt.isNull() ? "" : CTypeConversion.toJavaString(prompt);
            return NativeBridge.INSTANCE.pipeSetSystemPrompt(handle, s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getSystemPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pipeGetSystemPrompt(handle, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setUserPrompt(IsolateThread thread, long handle, CCharPointer prompt) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = prompt.isNull() ? "" : CTypeConversion.toJavaString(prompt);
            return NativeBridge.INSTANCE.pipeSetUserPrompt(handle, s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_execute", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_execute(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.pipeExecute(handle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getResultText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getResultText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pipeGetResultText(handle, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Pipeline =====================================================================

    @CEntryPoint(name = "TPipe_Pipeline_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipeline_create(IsolateThread thread) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try {
            return NativeBridge.INSTANCE.createPipeline();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_release(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.releasePipeline(handle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_setName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setName(IsolateThread thread, long handle, CCharPointer name) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pipelineSetName(handle, s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pipelineGetName(handle, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_add", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_add(IsolateThread thread, long pipelineHandle, long pipeHandle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.pipelineAddPipe(
                pipelineHandle,
                pipeHandle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_execute", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_execute(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.pipelineExecute(handle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getResultText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getResultText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pipelineGetResultText(handle, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Pipeline runtime state (Cycle 32) ===========================

    @CEntryPoint(name = "TPipe_Pipeline_getInputTokensSpent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getInputTokensSpent(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineGetInputTokensSpent(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getOutputTokensSpent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getOutputTokensSpent(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineGetOutputTokensSpent(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getDecisionPipeName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getDecisionPipeName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pipelineGetDecisionPipeName(handle, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getLastDecisionPipeName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getLastDecisionPipeName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pipelineGetLastDecisionPipeName(handle, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getLastFailedPipeHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipeline_getLastFailedPipeHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineGetLastFailedPipeHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_hasLastError", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_hasLastError(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineHasLastError(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getPipeMetadataCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getPipeMetadataCount(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineGetPipeMetadataCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getUpdateGlobalContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getUpdateGlobalContext(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineGetUpdateGlobalContext(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipeline scalar fields (Cycle 80) =============================

    @CEntryPoint(name = "TPipe_Pipeline_setUpdateGlobalContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setUpdateGlobalContext(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineSetUpdateGlobalContext(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getPipelineContainer", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getPipelineContainer(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipelineGetPipelineContainer(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_setPipelineContainer", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setPipelineContainer(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipelineSetPipelineContainer(handle, v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_getPipeMetadataJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getPipeMetadataJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipelineGetPipeMetadataJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipeline_clearPipeMetadata", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_clearPipeMetadata(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineClearPipeMetadata(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Content (Cycle 3) =========================================

    @CEntryPoint(name = "TPipe_Content_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Content_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createContent();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Content_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseContent(
                TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_setText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_setText(IsolateThread thread, long handle, CCharPointer text) {
        try {
            String s = text.isNull() ? "" : CTypeConversion.toJavaString(text);
            return NativeBridge.INSTANCE.contentSetText(
                TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.contentGetText(
                TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getContextJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contentGetContextJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_setContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_setContextJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contentSetContextJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_getMiniBankContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getMiniBankContextJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contentGetMiniBankContextJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_setMiniBankContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_setMiniBankContextJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contentSetMiniBankContextJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_getToolsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getToolsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contentGetToolsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_setToolsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_setToolsJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contentSetToolsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Content_addBinary", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_addBinary(IsolateThread thread, long handle, CCharPointer bytes, int byteCount, CCharPointer mimeType, CCharPointer filename) {
        try {
            byte[] payload = new byte[byteCount];
            for (int i = 0; i < byteCount; i++) {
                payload[i] = bytes.read(i);
            }
            String mime = mimeType.isNull() ? "application/octet-stream" : CTypeConversion.toJavaString(mimeType);
            String fn = filename.isNull() ? null : CTypeConversion.toJavaString(filename);
            return NativeBridge.INSTANCE.contentAddBinary(
                TpipeHandleJvm.fromRaw(handle), payload, mime, fn);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getBinaryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getBinaryCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.contentGetBinaryCount(
                TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getBinaryVariant", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getBinaryVariant(IsolateThread thread, long handle, int index) {
        try {
            return NativeBridge.INSTANCE.contentGetBinaryVariant(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getBinaryMime", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getBinaryMime(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.contentGetBinaryMime(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getBinaryFilename", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getBinaryFilename(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.contentGetBinaryFilename(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getBinaryByteSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getBinaryByteSize(IsolateThread thread, long handle, int index) {
        try {
            return NativeBridge.INSTANCE.contentGetBinaryByteSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Content_getBinaryBytes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getBinaryBytes(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.contentGetBinaryBytes(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= ContextWindow (Cycle 3) ===================================

    @CEntryPoint(name = "TPipe_Context_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Context_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createContextWindow();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Context_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseContextWindow(
                TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_addElement", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_addElement(IsolateThread thread, long handle, CCharPointer text) {
        try {
            String s = text.isNull() ? "" : CTypeConversion.toJavaString(text);
            return NativeBridge.INSTANCE.contextAddElement(
                TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_getElementCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_getElementCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.contextGetElementCount(
                TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= LoreBook (Cycle 4) =========================================

    @CEntryPoint(name = "TPipe_Context_addLoreBook", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_addLoreBook(IsolateThread thread, long handle, CCharPointer key, CCharPointer value, int weight) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String v = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.contextAddLoreBook(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, v, weight);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_getLoreBookValue", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_getLoreBookValue(IsolateThread thread, long handle, CCharPointer key, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.contextGetLoreBookValue(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_getLoreBookWeight", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_getLoreBookWeight(IsolateThread thread, long handle, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextGetLoreBookWeight(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_getLoreBookKeyCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_getLoreBookKeyCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.contextGetLoreBookKeyCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_getLoreBookKeyAt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_getLoreBookKeyAt(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.contextGetLoreBookKeyAt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_removeLoreBook", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_removeLoreBook(IsolateThread thread, long handle, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextRemoveLoreBook(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= LoreBook setters + new fields (Cycle 66) ============
    //
    // 9 new exports: setValue, setWeight, get/set for linkedKeys /
    // aliasKeys / requiredKeys (JSON arrays), and combineValue.

    @CEntryPoint(name = "TPipe_Context_setLoreBookValue", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_setLoreBookValue(IsolateThread thread, long handle, CCharPointer key, CCharPointer value) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String v = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.contextSetLoreBookValue(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, v);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_setLoreBookWeight", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_setLoreBookWeight(IsolateThread thread, long handle, CCharPointer key, int weight) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextSetLoreBookWeight(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, weight);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_loreBookGetLinkedKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_loreBookGetLinkedKeysJson(IsolateThread thread, long handle, CCharPointer key, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.contextLoreBookGetLinkedKeysJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_loreBookSetLinkedKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_loreBookSetLinkedKeysJson(IsolateThread thread, long handle, CCharPointer key, CCharPointer json) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String j = json.isNull() ? "[]" : CTypeConversion.toJavaString(json);
            return NativeBridge.INSTANCE.contextLoreBookSetLinkedKeysJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, j);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_loreBookGetAliasKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_loreBookGetAliasKeysJson(IsolateThread thread, long handle, CCharPointer key, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.contextLoreBookGetAliasKeysJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_loreBookSetAliasKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_loreBookSetAliasKeysJson(IsolateThread thread, long handle, CCharPointer key, CCharPointer json) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String j = json.isNull() ? "[]" : CTypeConversion.toJavaString(json);
            return NativeBridge.INSTANCE.contextLoreBookSetAliasKeysJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, j);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_loreBookGetRequiredKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_loreBookGetRequiredKeysJson(IsolateThread thread, long handle, CCharPointer key, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.contextLoreBookGetRequiredKeysJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_loreBookSetRequiredKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_loreBookSetRequiredKeysJson(IsolateThread thread, long handle, CCharPointer key, CCharPointer json) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String j = json.isNull() ? "[]" : CTypeConversion.toJavaString(json);
            return NativeBridge.INSTANCE.contextLoreBookSetRequiredKeysJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, j);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_loreBookCombineValue", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_loreBookCombineValue(IsolateThread thread, long handle, CCharPointer key, CCharPointer otherKey) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String ok = otherKey.isNull() ? "" : CTypeConversion.toJavaString(otherKey);
            return NativeBridge.INSTANCE.contextLoreBookCombineValue(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k, ok);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= ConverseHistory (Cycle 3) ================================

    @CEntryPoint(name = "TPipe_ConverseHistory_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_ConverseHistory_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createConverseHistory();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_ConverseHistory_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ConverseHistory_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseConverseHistory(
                TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ConverseHistory_add", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ConverseHistory_add(IsolateThread thread, long handle, int role, CCharPointer text) {
        try {
            String s = text.isNull() ? "" : CTypeConversion.toJavaString(text);
            return NativeBridge.INSTANCE.converseHistoryAdd(
                TpipeHandleJvm.fromRaw(handle), role, s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= MiniBank (Cycle 5) =========================================

    @CEntryPoint(name = "TPipe_MiniBank_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_MiniBank_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createMiniBank();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_MiniBank_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MiniBank_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseMiniBank(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MiniBank_addPage", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MiniBank_addPage(IsolateThread thread, long minibankHandle, CCharPointer pageKey, long contextHandle) {
        try {
            String k = pageKey.isNull() ? "" : CTypeConversion.toJavaString(pageKey);
            return NativeBridge.INSTANCE.miniBankAddPage(
                com.TTT.Native.TpipeHandleJvm.fromRaw(minibankHandle),
                com.TTT.Native.TpipeHandleJvm.fromRaw(contextHandle),
                k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MiniBank_getPageCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MiniBank_getPageCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.miniBankGetPageCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MiniBank_getPageKeyAt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MiniBank_getPageKeyAt(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.miniBankGetPageKeyAt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MiniBank_getPage", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_MiniBank_getPage(IsolateThread thread, long minibankHandle, CCharPointer pageKey) {
        try {
            String k = pageKey.isNull() ? "" : CTypeConversion.toJavaString(pageKey);
            return NativeBridge.INSTANCE.miniBankGetPage(
                com.TTT.Native.TpipeHandleJvm.fromRaw(minibankHandle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_MiniBank_removePage", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MiniBank_removePage(IsolateThread thread, long minibankHandle, CCharPointer pageKey) {
        try {
            String k = pageKey.isNull() ? "" : CTypeConversion.toJavaString(pageKey);
            return NativeBridge.INSTANCE.miniBankRemovePage(
                com.TTT.Native.TpipeHandleJvm.fromRaw(minibankHandle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= ContextWindow extras (Cycle 5) ==============================

    @CEntryPoint(name = "TPipe_Context_getContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_getContextJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.contextGetContextJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Context_canSelectLoreBookKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Context_canSelectLoreBookKey(IsolateThread thread, long handle, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextCanSelectLoreBookKey(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= MemoryIntrospectionConfig (Cycle 13) =============================

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_MemoryIntrospectionConfig_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createMemoryIntrospectionConfig();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseMemoryIntrospectionConfig(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_addPageKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_addPageKey(IsolateThread thread, long handle, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.memoryIntrospectionConfigAddPageKey(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_removePageKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_removePageKey(IsolateThread thread, long handle, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.memoryIntrospectionConfigRemovePageKey(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_clearPageKeys", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_clearPageKeys(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigClearPageKeys(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_getPageKeyCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_getPageKeyCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigGetPageKeyCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_getAllowPageCreation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_getAllowPageCreation(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigGetAllowPageCreation(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_setAllowPageCreation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_setAllowPageCreation(IsolateThread thread, long handle, int allowed) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigSetAllowPageCreation(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), allowed != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_getAllowRead", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_getAllowRead(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigGetAllowRead(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_setAllowRead", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_setAllowRead(IsolateThread thread, long handle, int allowed) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigSetAllowRead(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), allowed != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_getAllowWrite", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_getAllowWrite(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigGetAllowWrite(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MemoryIntrospectionConfig_setAllowWrite", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MemoryIntrospectionConfig_setAllowWrite(IsolateThread thread, long handle, int allowed) {
        try {
            return NativeBridge.INSTANCE.memoryIntrospectionConfigSetAllowWrite(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), allowed != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Connector / Splitter / MultiConnector read-only (Cycle 31) ====

    @CEntryPoint(name = "TPipe_Connector_getId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.connectorGetId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Connector_getBranchCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getBranchCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.connectorGetBranchCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Connector_getBranchKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getBranchKeysJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.connectorGetBranchKeysJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Connector_getLastConnection", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getLastConnection(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.connectorGetLastConnection(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Connector_getTracingEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getTracingEnabled(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.connectorGetTracingEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.splitterGetId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getContentCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getContentCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.splitterGetContentCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getTracingEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getTracingEnabled(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.splitterGetTracingEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getChildPipelinesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getChildPipelinesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.splitterGetChildPipelinesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getChildTraceIdsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getChildTraceIdsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.splitterGetChildTraceIdsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Splitter runtime state (Cycle 83) =============================

    @CEntryPoint(name = "TPipe_Splitter_getIsExecuting", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getIsExecuting(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterGetIsExecuting(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getTotalPipelines", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getTotalPipelines(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterGetTotalPipelines(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getCompletedPipelines", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getCompletedPipelines(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterGetCompletedPipelines(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getSplitterCompleted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getSplitterCompleted(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterGetSplitterCompleted(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_getId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_getId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.multiConnectorGetId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_getConnectorCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_getConnectorCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.multiConnectorGetConnectorCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_getConnectorsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_getConnectorsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.multiConnectorGetConnectorsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= DistributionGrid (Cycle 12) =========================================

    @CEntryPoint(name = "TPipe_DistributionGrid_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGrid_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createDistributionGrid();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseDistributionGrid(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setDiscoveryMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setDiscoveryMode(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.distributionGridSetDiscoveryMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getDiscoveryMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getDiscoveryMode(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.distributionGridGetDiscoveryMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_removePeer", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_removePeer(IsolateThread thread, long handle, CCharPointer peerKey) {
        try {
            String k = peerKey.isNull() ? "" : CTypeConversion.toJavaString(peerKey);
            return NativeBridge.INSTANCE.distributionGridRemovePeer(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Connector / Splitter / MultiConnector (Cycle 11) =================

    @CEntryPoint(name = "TPipe_Connector_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Connector_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createConnector();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Connector_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseConnector(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Connector_add", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_add(IsolateThread thread, long connectorHandle, CCharPointer key, long pipelineHandle) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.connectorAdd(
                com.TTT.Native.TpipeHandleJvm.fromRaw(connectorHandle), k,
                com.TTT.Native.TpipeHandleJvm.fromRaw(pipelineHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Connector_get", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Connector_get(IsolateThread thread, long connectorHandle, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.connectorGet(
                com.TTT.Native.TpipeHandleJvm.fromRaw(connectorHandle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Connector_setDefaultPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_setDefaultPath(IsolateThread thread, long connectorHandle, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.connectorSetDefaultPath(
                com.TTT.Native.TpipeHandleJvm.fromRaw(connectorHandle), k);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Splitter_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Splitter_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createSplitter();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Splitter_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseSplitter(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Splitter_addContent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_addContent(IsolateThread thread, long splitterHandle, CCharPointer key, long contentHandle) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.splitterAddContent(
                com.TTT.Native.TpipeHandleJvm.fromRaw(splitterHandle), k,
                com.TTT.Native.TpipeHandleJvm.fromRaw(contentHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Splitter_addPipeline", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_addPipeline(IsolateThread thread, long splitterHandle, CCharPointer key, long pipelineHandle) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.splitterAddPipeline(
                com.TTT.Native.TpipeHandleJvm.fromRaw(splitterHandle), k,
                com.TTT.Native.TpipeHandleJvm.fromRaw(pipelineHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Splitter_flush", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_flush(IsolateThread thread, long splitterHandle) {
        try {
            return NativeBridge.INSTANCE.splitterFlush(
                com.TTT.Native.TpipeHandleJvm.fromRaw(splitterHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_MultiConnector_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createMultiConnector();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseMultiConnector(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_add", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_add(IsolateThread thread, long multiHandle, long connectorHandle) {
        try {
            return NativeBridge.INSTANCE.multiConnectorAdd(
                com.TTT.Native.TpipeHandleJvm.fromRaw(multiHandle),
                com.TTT.Native.TpipeHandleJvm.fromRaw(connectorHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_setMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_setMode(IsolateThread thread, long multiHandle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.multiConnectorSetMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(multiHandle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_getMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_getMode(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.multiConnectorGetMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Manifold bindings mutate (Cycle 33) =============================

    @CEntryPoint(name = "TPipe_Manifold_addWorkerHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_addWorkerHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer agentName, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String n = agentName.isNull() ? "" : CTypeConversion.toJavaString(agentName);
            byte[] nBytes = n.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldAddWorkerHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, nBytes, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_addWorkerPipelineHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_addWorkerPipelineHandle(IsolateThread thread, long handle, long pipelineHandle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.manifoldAddWorkerPipelineHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), pipelineHandle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setManagerPipelineHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setManagerPipelineHandle(IsolateThread thread, long handle, long pipelineHandle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.manifoldSetManagerPipelineHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), pipelineHandle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setSummaryPipelineHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setSummaryPipelineHandle(IsolateThread thread, long handle, long pipelineHandle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            return NativeBridge.INSTANCE.manifoldSetSummaryPipelineHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), pipelineHandle);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getSummaryPipelineHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Manifold_getSummaryPipelineHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.manifoldGetSummaryPipelineHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_Manifold_addP2pAgentName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_addP2pAgentName(IsolateThread thread, long handle, CCharPointer name) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            byte[] nBytes = n.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldAddP2pAgentName(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), nBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setP2pAgentNamesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setP2pAgentNamesJson(IsolateThread thread, long handle, CCharPointer namesJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (namesJson.isNull()) return ErrorCode.INVALID_ARGUMENT;
            String j = CTypeConversion.toJavaString(namesJson);
            byte[] jBytes = j.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetP2pAgentNamesJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), jBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Junction bindings mutate (Cycle 35) ============================

    @CEntryPoint(name = "TPipe_Junction_setModeratorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setModeratorHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetModeratorHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Junction binding handle getters (Cycle 94) =====================

    @CEntryPoint(name = "TPipe_Junction_getModeratorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_getModeratorHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.junctionGetModeratorHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_Junction_getPlannerHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_getPlannerHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.junctionGetPlannerHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_Junction_getActorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_getActorHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.junctionGetActorHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_Junction_getVerifierHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_getVerifierHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.junctionGetVerifierHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_Junction_getAdjusterHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_getAdjusterHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.junctionGetAdjusterHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_Junction_getOutputHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_getOutputHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.junctionGetOutputHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    //============================================= Junction binding introspection (cycle 101) =================
    //
    // Slot mapping: 0=moderator, 1=planner, 2=actor, 3=verifier,
    //               4=adjuster, 5=output.

    @CEntryPoint(name = "TPipe_Junction_getBindingKind", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getBindingKind(IsolateThread thread, long handle, int slot) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetBindingKind(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), slot); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getBindingRoleName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getBindingRoleName(IsolateThread thread, long handle, int slot, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetBindingRoleName(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), slot, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getBindingWeight", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_Junction_getBindingWeight(IsolateThread thread, long handle, int slot) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetBindingWeight(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), slot); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return -1.0; }
    }

    //============================================= Junction workflow state phase data (cycle 101) =============

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStatePhaseOrderJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStatePhaseOrderJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStatePhaseOrderJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStatePhaseResultsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStatePhaseResultsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStatePhaseResultsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateDiscussionDecisionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateDiscussionDecisionJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStateDiscussionDecisionJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_addParticipantHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_addParticipantHandle(IsolateThread thread, long handle, CCharPointer roleName, long componentHandle, double weight, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String n = roleName.isNull() ? "" : CTypeConversion.toJavaString(roleName);
            byte[] nBytes = n.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionAddParticipantHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), nBytes, componentHandle, weight, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setPlannerHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setPlannerHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetPlannerHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setActorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setActorHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetActorHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setVerifierHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setVerifierHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetVerifierHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setAdjusterHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setAdjusterHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetAdjusterHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setOutputHandlerHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setOutputHandlerHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetOutputHandlerHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= DistributionGrid bindings mutate (Cycle 35) ==================

    @CEntryPoint(name = "TPipe_DistributionGrid_addPeerHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_addPeerHandle(IsolateThread thread, long handle, long componentHandle, CCharPointer descriptorJson, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] dBytes = descriptorJson.isNull() ? null : CTypeConversion.toJavaString(descriptorJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] rBytes = requirementsJson.isNull() ? null : CTypeConversion.toJavaString(requirementsJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridAddPeerHandle(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), componentHandle, dBytes, rBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_addPeerDescriptorJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_addPeerDescriptorJson(IsolateThread thread, long handle, CCharPointer descriptorJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (descriptorJson.isNull()) return ErrorCode.INVALID_ARGUMENT;
            String j = CTypeConversion.toJavaString(descriptorJson);
            byte[] jBytes = j.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridAddPeerDescriptorJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), jBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= P2P core types (Cycle 10) =======================================

    @CEntryPoint(name = "TPipe_P2PDescriptor_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PDescriptor_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createP2PDescriptor();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseP2PDescriptor(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_getAgentName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAgentName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetAgentName(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setAgentName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAgentName(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String s = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.p2pDescriptorSetAgentName(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_getAgentDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAgentDescription(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetAgentDescription(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setAgentDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAgentDescription(IsolateThread thread, long handle, CCharPointer desc) {
        try {
            String s = desc.isNull() ? "" : CTypeConversion.toJavaString(desc);
            return NativeBridge.INSTANCE.p2pDescriptorSetAgentDescription(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_getContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getContextWindowSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.p2pDescriptorGetContextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setContextWindowSize(IsolateThread thread, long handle, int size) {
        try {
            return NativeBridge.INSTANCE.p2pDescriptorSetContextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), size);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_getInputPromptSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getInputPromptSchema(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetInputPromptSchema(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setInputPromptSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setInputPromptSchema(IsolateThread thread, long handle, CCharPointer schema) {
        try {
            String s = schema.isNull() ? "" : CTypeConversion.toJavaString(schema);
            return NativeBridge.INSTANCE.p2pDescriptorSetInputPromptSchema(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= P2PDescriptor.contextProtocolSchema (Cycle 73) ===

    @CEntryPoint(name = "TPipe_P2PDescriptor_getContextProtocolSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getContextProtocolSchema(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetContextProtocolSchema(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setContextProtocolSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setContextProtocolSchema(IsolateThread thread, long handle, CCharPointer schema) {
        try {
            String s = schema.isNull() ? "" : CTypeConversion.toJavaString(schema);
            return NativeBridge.INSTANCE.p2pDescriptorSetContextProtocolSchema(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PRequest_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createP2PRequest();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseP2PRequest(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_setPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setPrompt(IsolateThread thread, long requestHandle, long contentHandle) {
        try {
            return NativeBridge.INSTANCE.p2pRequestSetPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(requestHandle),
                com.TTT.Native.TpipeHandleJvm.fromRaw(contentHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_getPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PRequest_getPrompt(IsolateThread thread, long requestHandle) {
        try {
            // p2pRequestGetPrompt returns a TpipeHandle; in Java that's just a long.
            return NativeBridge.INSTANCE.p2pRequestGetPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(requestHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_getAuthBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getAuthBody(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.p2pRequestGetAuthBody(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_setAuthBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setAuthBody(IsolateThread thread, long handle, CCharPointer auth) {
        try {
            String s = auth.isNull() ? "" : CTypeConversion.toJavaString(auth);
            return NativeBridge.INSTANCE.p2pRequestSetAuthBody(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_getContextExplanationMessage", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getContextExplanationMessage(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.p2pRequestGetContextExplanationMessage(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRequest_setContextExplanationMessage", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setContextExplanationMessage(IsolateThread thread, long handle, CCharPointer msg) {
        try {
            String s = msg.isNull() ? "" : CTypeConversion.toJavaString(msg);
            return NativeBridge.INSTANCE.p2pRequestSetContextExplanationMessage(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PResponse_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PResponse_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createP2PResponse();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_P2PResponse_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PResponse_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseP2PResponse(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PResponse_setOutput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PResponse_setOutput(IsolateThread thread, long responseHandle, long contentHandle) {
        try {
            return NativeBridge.INSTANCE.p2pResponseSetOutput(
                com.TTT.Native.TpipeHandleJvm.fromRaw(responseHandle),
                com.TTT.Native.TpipeHandleJvm.fromRaw(contentHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PResponse_getOutput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PResponse_getOutput(IsolateThread thread, long responseHandle) {
        try {
            return NativeBridge.INSTANCE.p2pResponseGetOutput(
                com.TTT.Native.TpipeHandleJvm.fromRaw(responseHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    //============================================= P2PRequirements (cycle 103) =================================

    @CEntryPoint(name = "TPipe_P2PRequirements_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PRequirements_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2pRequirements(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2pRequirements(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setRequireConverseInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setRequireConverseInput(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetRequireConverseInput(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getRequireConverseInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getRequireConverseInput(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetRequireConverseInput(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setAllowAgentDuplication", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setAllowAgentDuplication(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetAllowAgentDuplication(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getAllowAgentDuplication", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getAllowAgentDuplication(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetAllowAgentDuplication(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setAllowCustomContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setAllowCustomContext(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetAllowCustomContext(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getAllowCustomContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getAllowCustomContext(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetAllowCustomContext(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setAllowCustomJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setAllowCustomJson(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetAllowCustomJson(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getAllowCustomJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getAllowCustomJson(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetAllowCustomJson(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setAllowExternalConnections", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setAllowExternalConnections(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetAllowExternalConnections(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getAllowExternalConnections", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getAllowExternalConnections(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetAllowExternalConnections(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setAllowMultiPageContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setAllowMultiPageContext(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetAllowMultiPageContext(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getAllowMultiPageContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getAllowMultiPageContext(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetAllowMultiPageContext(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setMaxTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setMaxTokens(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetMaxTokens(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getMaxTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getMaxTokens(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetMaxTokens(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_setMaxBinarySize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_setMaxBinarySize(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.p2pReqSetMaxBinarySize(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getMaxBinarySize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getMaxBinarySize(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pReqGetMaxBinarySize(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PRequirements_getAcceptedContentJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequirements_getAcceptedContentJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pReqGetAcceptedContentJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= KillSwitch (cycle 104) =====================================

    @CEntryPoint(name = "TPipe_KillSwitch_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_KillSwitch_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createKillSwitch(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_KillSwitch_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_KillSwitch_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseKillSwitch(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_KillSwitch_getInputTokenLimit", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_KillSwitch_getInputTokenLimit(IsolateThread thread, long handle, CIntPointer outValue, CIntPointer outHasValue) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        if (outValue.isNull() || outHasValue.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            int[] outValueArr = new int[] { 0 };
            int[] outHasValueArr = new int[] { 0 };
            int rc = NativeBridge.INSTANCE.killSwitchGetInputTokenLimit(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outValueArr, outHasValueArr);
            outValue.write(outValueArr[0]);
            outHasValue.write(outHasValueArr[0]);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_KillSwitch_setInputTokenLimit", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_KillSwitch_setInputTokenLimit(IsolateThread thread, long handle, int value, int hasValue) {
        try { return NativeBridge.INSTANCE.killSwitchSetInputTokenLimit(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_KillSwitch_getOutputTokenLimit", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_KillSwitch_getOutputTokenLimit(IsolateThread thread, long handle, CIntPointer outValue, CIntPointer outHasValue) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        if (outValue.isNull() || outHasValue.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            int[] outValueArr = new int[] { 0 };
            int[] outHasValueArr = new int[] { 0 };
            int rc = NativeBridge.INSTANCE.killSwitchGetOutputTokenLimit(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outValueArr, outHasValueArr);
            outValue.write(outValueArr[0]);
            outHasValue.write(outHasValueArr[0]);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_KillSwitch_setOutputTokenLimit", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_KillSwitch_setOutputTokenLimit(IsolateThread thread, long handle, int value, int hasValue) {
        try { return NativeBridge.INSTANCE.killSwitchSetOutputTokenLimit(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= PcpContext (cycle 107) =====================================
    //
    // 54 new exports. Per-instance PcpContext handle, exposing the
    // full 14-field public surface plus the 3 add*Option methods.
    // Companion to the cycle 17/69 pcpRegistry* family which only
    // operates on the global PcpRegistry context.

    @CEntryPoint(name = "TPipe_PcpContext_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PcpContext_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createPcpContext(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releasePcpContext(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getTransport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getTransport(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetTransport(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setTransport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setTransport(IsolateThread thread, long handle, int ordinal) {
        try { return NativeBridge.INSTANCE.pcpCtxSetTransport(handle, ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getEnableSessionAccessControl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getEnableSessionAccessControl(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetEnableSessionAccessControl(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setEnableSessionAccessControl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setEnableSessionAccessControl(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.pcpCtxSetEnableSessionAccessControl(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getEnableBufferAccessControl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getEnableBufferAccessControl(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetEnableBufferAccessControl(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setEnableBufferAccessControl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setEnableBufferAccessControl(IsolateThread thread, long handle, int value) {
        try { return NativeBridge.INSTANCE.pcpCtxSetEnableBufferAccessControl(handle, value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getCurrentUserId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getCurrentUserId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetCurrentUserId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setCurrentUserId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setCurrentUserId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxSetCurrentUserId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getPythonOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getPythonOptionsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetPythonOptionsJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setPythonOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setPythonOptionsJson(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxSetPythonOptionsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getKotlinOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getKotlinOptionsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetKotlinOptionsJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setKotlinOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setKotlinOptionsJson(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxSetKotlinOptionsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getJavascriptOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getJavascriptOptionsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetJavascriptOptionsJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setJavascriptOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setJavascriptOptionsJson(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxSetJavascriptOptionsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // stdioOptions

    @CEntryPoint(name = "TPipe_PcpContext_getStdioOptionCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getStdioOptionCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetStdioOptionCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getStdioOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getStdioOptionJson(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetStdioOptionJson(handle, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getStdioOptionsAllJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getStdioOptionsAllJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetStdioOptionsAllJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_addStdioOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_addStdioOptionJson(IsolateThread thread, long handle, CCharPointer optionJson) {
        try {
            String s = optionJson.isNull() ? "" : CTypeConversion.toJavaString(optionJson);
            return NativeBridge.INSTANCE.pcpCtxAddStdioOptionJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setStdioOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setStdioOptionsJson(IsolateThread thread, long handle, CCharPointer listJson) {
        try {
            String s = listJson.isNull() ? "" : CTypeConversion.toJavaString(listJson);
            return NativeBridge.INSTANCE.pcpCtxSetStdioOptionsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_clearStdioOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_clearStdioOptions(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxClearStdioOptions(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // tpipeOptions

    @CEntryPoint(name = "TPipe_PcpContext_getTPipeOptionCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getTPipeOptionCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetTPipeOptionCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getTPipeOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getTPipeOptionJson(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetTPipeOptionJson(handle, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getTPipeOptionsAllJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getTPipeOptionsAllJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetTPipeOptionsAllJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_addTPipeOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_addTPipeOptionJson(IsolateThread thread, long handle, CCharPointer optionJson) {
        try {
            String s = optionJson.isNull() ? "" : CTypeConversion.toJavaString(optionJson);
            return NativeBridge.INSTANCE.pcpCtxAddTPipeOptionJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setTPipeOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setTPipeOptionsJson(IsolateThread thread, long handle, CCharPointer listJson) {
        try {
            String s = listJson.isNull() ? "" : CTypeConversion.toJavaString(listJson);
            return NativeBridge.INSTANCE.pcpCtxSetTPipeOptionsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_clearTPipeOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_clearTPipeOptions(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxClearTPipeOptions(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // httpOptions

    @CEntryPoint(name = "TPipe_PcpContext_getHttpOptionCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getHttpOptionCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetHttpOptionCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getHttpOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getHttpOptionJson(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetHttpOptionJson(handle, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getHttpOptionsAllJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getHttpOptionsAllJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetHttpOptionsAllJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_addHttpOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_addHttpOptionJson(IsolateThread thread, long handle, CCharPointer optionJson) {
        try {
            String s = optionJson.isNull() ? "" : CTypeConversion.toJavaString(optionJson);
            return NativeBridge.INSTANCE.pcpCtxAddHttpOptionJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setHttpOptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setHttpOptionsJson(IsolateThread thread, long handle, CCharPointer listJson) {
        try {
            String s = listJson.isNull() ? "" : CTypeConversion.toJavaString(listJson);
            return NativeBridge.INSTANCE.pcpCtxSetHttpOptionsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_clearHttpOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_clearHttpOptions(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxClearHttpOptions(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // allowedDirectoryPaths

    @CEntryPoint(name = "TPipe_PcpContext_getAllowedDirectoryPathsCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getAllowedDirectoryPathsCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetAllowedDirectoryPathsCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getAllowedDirectoryPathString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getAllowedDirectoryPathString(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetAllowedDirectoryPathString(handle, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getAllowedDirectoryPathsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getAllowedDirectoryPathsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetAllowedDirectoryPathsJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_addAllowedDirectoryPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_addAllowedDirectoryPath(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxAddAllowedDirectoryPath(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setAllowedDirectoryPathsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setAllowedDirectoryPathsJson(IsolateThread thread, long handle, CCharPointer listJson) {
        try {
            String s = listJson.isNull() ? "" : CTypeConversion.toJavaString(listJson);
            return NativeBridge.INSTANCE.pcpCtxSetAllowedDirectoryPathsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_clearAllowedDirectoryPaths", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_clearAllowedDirectoryPaths(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxClearAllowedDirectoryPaths(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // forbiddenDirectoryPaths

    @CEntryPoint(name = "TPipe_PcpContext_getForbiddenDirectoryPathsCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getForbiddenDirectoryPathsCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetForbiddenDirectoryPathsCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getForbiddenDirectoryPathString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getForbiddenDirectoryPathString(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetForbiddenDirectoryPathString(handle, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getForbiddenDirectoryPathsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getForbiddenDirectoryPathsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetForbiddenDirectoryPathsJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_addForbiddenDirectoryPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_addForbiddenDirectoryPath(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxAddForbiddenDirectoryPath(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setForbiddenDirectoryPathsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setForbiddenDirectoryPathsJson(IsolateThread thread, long handle, CCharPointer listJson) {
        try {
            String s = listJson.isNull() ? "" : CTypeConversion.toJavaString(listJson);
            return NativeBridge.INSTANCE.pcpCtxSetForbiddenDirectoryPathsJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_clearForbiddenDirectoryPaths", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_clearForbiddenDirectoryPaths(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxClearForbiddenDirectoryPaths(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // allowedFiles

    @CEntryPoint(name = "TPipe_PcpContext_getAllowedFilesCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getAllowedFilesCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetAllowedFilesCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getAllowedFileString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getAllowedFileString(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetAllowedFileString(handle, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getAllowedFilesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getAllowedFilesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetAllowedFilesJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_addAllowedFile", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_addAllowedFile(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxAddAllowedFile(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setAllowedFilesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setAllowedFilesJson(IsolateThread thread, long handle, CCharPointer listJson) {
        try {
            String s = listJson.isNull() ? "" : CTypeConversion.toJavaString(listJson);
            return NativeBridge.INSTANCE.pcpCtxSetAllowedFilesJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_clearAllowedFiles", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_clearAllowedFiles(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxClearAllowedFiles(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // forbiddenFiles

    @CEntryPoint(name = "TPipe_PcpContext_getForbiddenFilesCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getForbiddenFilesCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxGetForbiddenFilesCount(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getForbiddenFileString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getForbiddenFileString(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetForbiddenFileString(handle, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_getForbiddenFilesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_getForbiddenFilesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpCtxGetForbiddenFilesJson(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_addForbiddenFile", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_addForbiddenFile(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpCtxAddForbiddenFile(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_setForbiddenFilesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_setForbiddenFilesJson(IsolateThread thread, long handle, CCharPointer listJson) {
        try {
            String s = listJson.isNull() ? "" : CTypeConversion.toJavaString(listJson);
            return NativeBridge.INSTANCE.pcpCtxSetForbiddenFilesJson(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpContext_clearForbiddenFiles", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpContext_clearForbiddenFiles(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pcpCtxClearForbiddenFiles(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pcp option data classes (cycle 108) =====================
    //
    // 64 new exports. Standalone handles for the 3 PcpContext option
    // data classes. Per-field accessors use JSON get/set (uniform across
    // simple + collection types). Cycle 107's pcpCtx* list ops work
    // alongside these — the C side can build an option on a standalone
    // handle, serialize to JSON, then add it to a PcpContext.

    @CEntryPoint(name = "TPipe_StdioContextOptions_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_StdioContextOptions_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createStdioContextOptions(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_StdioContextOptions_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseStdioContextOptions(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_StdioContextOptions_getCommand", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getCommand(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetCommand(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setCommand", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setCommand(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetCommand(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getArgs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getArgs(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetArgs(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setArgs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setArgs(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetArgs(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getPermissions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getPermissions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetPermissions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setPermissions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setPermissions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetPermissions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getDescription(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetDescription(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setDescription(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetDescription(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getExecutionMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getExecutionMode(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetExecutionMode(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setExecutionMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setExecutionMode(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetExecutionMode(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getSessionId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getSessionId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetSessionId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setSessionId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setSessionId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetSessionId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getBufferId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getBufferId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetBufferId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setBufferId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setBufferId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetBufferId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getWorkingDirectory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getWorkingDirectory(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetWorkingDirectory(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setWorkingDirectory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setWorkingDirectory(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetWorkingDirectory(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getEnvironmentVariables", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getEnvironmentVariables(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetEnvironmentVariables(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setEnvironmentVariables", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setEnvironmentVariables(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetEnvironmentVariables(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getTimeoutMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getTimeoutMs(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetTimeoutMs(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setTimeoutMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setTimeoutMs(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetTimeoutMs(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getKeepSessionAlive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getKeepSessionAlive(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetKeepSessionAlive(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setKeepSessionAlive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setKeepSessionAlive(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetKeepSessionAlive(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getBufferPersistence", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getBufferPersistence(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetBufferPersistence(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setBufferPersistence", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setBufferPersistence(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetBufferPersistence(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_getMaxBufferSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_getMaxBufferSize(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.stdioOptsGetMaxBufferSize(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_StdioContextOptions_setMaxBufferSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StdioContextOptions_setMaxBufferSize(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.stdioOptsSetMaxBufferSize(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_TPipeContextOptions_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_TPipeContextOptions_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createTPipeContextOptions(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_TPipeContextOptions_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeContextOptions_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseTPipeContextOptions(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_TPipeContextOptions_getFunctionName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeContextOptions_getFunctionName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeOptsGetFunctionName(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TPipeContextOptions_setFunctionName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeContextOptions_setFunctionName(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tpipeOptsSetFunctionName(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TPipeContextOptions_getDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeContextOptions_getDescription(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeOptsGetDescription(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TPipeContextOptions_setDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeContextOptions_setDescription(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tpipeOptsSetDescription(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TPipeContextOptions_getParams", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeContextOptions_getParams(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeOptsGetParams(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TPipeContextOptions_setParams", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeContextOptions_setParams(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tpipeOptsSetParams(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_HttpContextOptions_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_HttpContextOptions_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createHttpContextOptions(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_HttpContextOptions_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseHttpContextOptions(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_HttpContextOptions_getBaseUrl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getBaseUrl(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetBaseUrl(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setBaseUrl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setBaseUrl(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetBaseUrl(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getEndpoint", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getEndpoint(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetEndpoint(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setEndpoint", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setEndpoint(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetEndpoint(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getMethod(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetMethod(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setMethod(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetMethod(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getRequestBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getRequestBody(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetRequestBody(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setRequestBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setRequestBody(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetRequestBody(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getAllowedMethods", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getAllowedMethods(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetAllowedMethods(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setAllowedMethods", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setAllowedMethods(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetAllowedMethods(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getHeaders", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getHeaders(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetHeaders(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setHeaders", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setHeaders(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetHeaders(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getAuthType", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getAuthType(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetAuthType(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setAuthType", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setAuthType(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetAuthType(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getAuthCredentials", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getAuthCredentials(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetAuthCredentials(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setAuthCredentials", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setAuthCredentials(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetAuthCredentials(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getAllowedHosts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getAllowedHosts(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetAllowedHosts(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setAllowedHosts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setAllowedHosts(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetAllowedHosts(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getFollowRedirects", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getFollowRedirects(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetFollowRedirects(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setFollowRedirects", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setFollowRedirects(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetFollowRedirects(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getTimeoutMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getTimeoutMs(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetTimeoutMs(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setTimeoutMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setTimeoutMs(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetTimeoutMs(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getPermissions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getPermissions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetPermissions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setPermissions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setPermissions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetPermissions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_getDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_getDescription(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.httpOptsGetDescription(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_HttpContextOptions_setDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_HttpContextOptions_setDescription(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.httpOptsSetDescription(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= PcP request DTOs (cycle 109) =====================
    //
    // 22 new exports. Per-field accessors for PcPRequest (8 fields) and
    // PcPRequestList (1 field). Uses the same per-field getJson/setJson
    // pattern as cycle 108.

    @CEntryPoint(name = "TPipe_PcpRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PcpRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createPcpRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PcpRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releasePcpRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpRequest_getStdioContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getStdioContextOptions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetStdioContextOptions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setStdioContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setStdioContextOptions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetStdioContextOptions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_getTPipeContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getTPipeContextOptions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetTPipeContextOptions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setTPipeContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setTPipeContextOptions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetTPipeContextOptions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_getHttpContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getHttpContextOptions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetHttpContextOptions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setHttpContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setHttpContextOptions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetHttpContextOptions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_getPythonContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getPythonContextOptions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetPythonContextOptions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setPythonContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setPythonContextOptions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetPythonContextOptions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_getKotlinContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getKotlinContextOptions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetKotlinContextOptions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setKotlinContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setKotlinContextOptions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetKotlinContextOptions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_getJavascriptContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getJavascriptContextOptions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetJavascriptContextOptions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setJavascriptContextOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setJavascriptContextOptions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetJavascriptContextOptions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_getArgumentsOrFunctionParams", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getArgumentsOrFunctionParams(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetArgumentsOrFunctionParams(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setArgumentsOrFunctionParams", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setArgumentsOrFunctionParams(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetArgumentsOrFunctionParams(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_getCallParams", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_getCallParams(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqGetCallParams(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PcpRequest_setCallParams", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequest_setCallParams(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.pcpReqSetCallParams(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpRequestList_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PcpRequestList_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createPcpRequestList(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PcpRequestList_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequestList_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releasePcpRequestList(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PcpRequestList_getRequests", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRequestList_getRequests(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpReqListGetRequests(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe data classes (cycle 110) =====================
    //
    // 30 new exports. Standalone per-field handles for 3 Pipe data
    // classes: TokenUsage (5 var fields, get+set), TruncationPreview
    // (7 val fields, get only), BudgetAllocations (7 val fields,
    // get only).

    @CEntryPoint(name = "TPipe_TokenUsage_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_TokenUsage_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createTokenUsage(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_TokenUsage_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseTokenUsage(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_TokenUsage_getInputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_getInputTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tokenUsageGetInputTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_setInputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_setInputTokens(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tokenUsageSetInputTokens(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_getOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_getOutputTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tokenUsageGetOutputTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_setOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_setOutputTokens(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tokenUsageSetOutputTokens(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_getChildPipeTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_getChildPipeTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tokenUsageGetChildPipeTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_setChildPipeTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_setChildPipeTokens(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tokenUsageSetChildPipeTokens(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_getTotalInputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_getTotalInputTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tokenUsageGetTotalInputTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_setTotalInputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_setTotalInputTokens(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tokenUsageSetTotalInputTokens(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_getTotalOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_getTotalOutputTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tokenUsageGetTotalOutputTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenUsage_setTotalOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenUsage_setTotalOutputTokens(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tokenUsageSetTotalOutputTokens(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // TruncationPreview (val fields, get only)

    @CEntryPoint(name = "TPipe_TruncationPreview_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_TruncationPreview_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createTruncationPreview(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_TruncationPreview_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseTruncationPreview(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_TruncationPreview_getWouldTruncate", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_getWouldTruncate(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.truncPreviewGetWouldTruncate(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationPreview_getTotalTokensBefore", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_getTotalTokensBefore(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.truncPreviewGetTotalTokensBefore(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationPreview_getTotalTokensAfter", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_getTotalTokensAfter(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.truncPreviewGetTotalTokensAfter(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationPreview_getTokensSaved", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_getTokensSaved(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.truncPreviewGetTokensSaved(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationPreview_getWorkingContextWindowSpace", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_getWorkingContextWindowSpace(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.truncPreviewGetWorkingContextWindowSpace(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationPreview_getAllocations", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_getAllocations(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.truncPreviewGetAllocations(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationPreview_getPerPagePreviews", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationPreview_getPerPagePreviews(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.truncPreviewGetPerPagePreviews(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // BudgetAllocations (val fields, get only)

    @CEntryPoint(name = "TPipe_BudgetAllocations_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_BudgetAllocations_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createBudgetAllocations(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_BudgetAllocations_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseBudgetAllocations(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_BudgetAllocations_getContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_getContextWindowSize(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.budgetAllocGetContextWindowSize(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_BudgetAllocations_getSystemPromptTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_getSystemPromptTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.budgetAllocGetSystemPromptTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_BudgetAllocations_getMaxOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_getMaxOutputTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.budgetAllocGetMaxOutputTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_BudgetAllocations_getReasoningBudgetTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_getReasoningBudgetTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.budgetAllocGetReasoningBudgetTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_BudgetAllocations_getUserPromptTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_getUserPromptTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.budgetAllocGetUserPromptTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_BudgetAllocations_getBinaryTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_getBinaryTokens(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.budgetAllocGetBinaryTokens(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_BudgetAllocations_getAvailableForContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_BudgetAllocations_getAvailableForContext(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.budgetAllocGetAvailableForContext(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2P data classes (cycle 111) =============================
    //
    // 44 new TPipe_* exports. Standalone per-field handles for 5 P2P
    // data classes (see NativeBridge.kt for the field-by-field mapping).
    // Inline @CEntryPoint pattern (cycle 110+): each entry point is a
    // 4-line body, no per-class dispatch helper.

    // --- AgentRequest (5 var fields, get+set) ---
    @CEntryPoint(name = "TPipe_AgentRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_AgentRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createAgentRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseAgentRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_getAgentName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_getAgentName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.agentRequestGetAgentName(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_setAgentName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_setAgentName(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.agentRequestSetAgentName(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_getPromptSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_getPromptSchema(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.agentRequestGetPromptSchema(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_setPromptSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_setPromptSchema(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.agentRequestSetPromptSchema(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_getPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_getPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.agentRequestGetPrompt(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_setPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_setPrompt(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.agentRequestSetPrompt(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_getContent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_getContent(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.agentRequestGetContent(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_setContent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_setContent(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.agentRequestSetContent(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_getPcpRequest", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_getPcpRequest(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.agentRequestGetPcpRequest(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_AgentRequest_setPcpRequest", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AgentRequest_setPcpRequest(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.agentRequestSetPcpRequest(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- CustomJsonSchema (1 var field, get+set) ---
    @CEntryPoint(name = "TPipe_CustomJsonSchema_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_CustomJsonSchema_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createCustomJsonSchema(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_CustomJsonSchema_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_CustomJsonSchema_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseCustomJsonSchema(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_CustomJsonSchema_getSchemaContainer", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_CustomJsonSchema_getSchemaContainer(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.customJsonSchemaGetSchemaContainer(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_CustomJsonSchema_setSchemaContainer", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_CustomJsonSchema_setSchemaContainer(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.customJsonSchemaSetSchemaContainer(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PRejection (2 var fields, get+set) ---
    @CEntryPoint(name = "TPipe_P2PRejection_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PRejection_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PRejection(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PRejection_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRejection_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PRejection(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRejection_getErrorType", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRejection_getErrorType(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pRejectionGetErrorType(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRejection_setErrorType", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRejection_setErrorType(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.p2pRejectionSetErrorType(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRejection_getReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRejection_getReason(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pRejectionGetReason(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRejection_setReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRejection_setReason(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.p2pRejectionSetReason(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PTrustedRegistryAdmissionPolicy (4 var fields, get+set) ---
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PTrustedRegistryAdmissionPolicy_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PTrustedRegistryAdmissionPolicy(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PTrustedRegistryAdmissionPolicy(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_getRequireVerificationEvidence", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_getRequireVerificationEvidence(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustAdmPolicyGetRequireVerificationEvidence(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_setRequireVerificationEvidence", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_setRequireVerificationEvidence(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustAdmPolicySetRequireVerificationEvidence(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_getMinimumRemainingLeaseMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_getMinimumRemainingLeaseMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustAdmPolicyGetMinimumRemainingLeaseMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_setMinimumRemainingLeaseMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_setMinimumRemainingLeaseMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustAdmPolicySetMinimumRemainingLeaseMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_getRequireActiveModerationState", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_getRequireActiveModerationState(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustAdmPolicyGetRequireActiveModerationState(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_setRequireActiveModerationState", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_setRequireActiveModerationState(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustAdmPolicySetRequireActiveModerationState(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_getSourceLabel", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_getSourceLabel(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustAdmPolicyGetSourceLabel(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryAdmissionPolicy_setSourceLabel", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryAdmissionPolicy_setSourceLabel(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustAdmPolicySetSourceLabel(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PTrustedRegistryImportCollision (5 var fields, get+set) ---
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PTrustedRegistryImportCollision_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PTrustedRegistryImportCollision(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PTrustedRegistryImportCollision(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_getSourceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_getSourceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustImportCollGetSourceId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_setSourceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_setSourceId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustImportCollSetSourceId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustImportCollGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustImportCollSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_getAgentName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_getAgentName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustImportCollGetAgentName(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_setAgentName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_setAgentName(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustImportCollSetAgentName(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_getReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_getReason(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustImportCollGetReason(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_setReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_setReason(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustImportCollSetReason(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_getRecordedAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_getRecordedAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.trustImportCollGetRecordedAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTrustedRegistryImportCollision_setRecordedAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTrustedRegistryImportCollision_setRecordedAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.trustImportCollSetRecordedAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2P hosted registry models (cycle 112) =================
    //
    // 40 new TPipe_* exports. Standalone per-field handles for 3 P2P
    // hosted registry data classes (no nested data classes, no
    // suspend function fields). See NativeBridge.kt for the
    // field-by-field mapping.

    // --- P2PHostedRegistryListingStats (7 Int fields, get+set) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryListingStats_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryListingStats(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryListingStats(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_getTotalCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_getTotalCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatsGetTotalCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_setTotalCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_setTotalCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatsSetTotalCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_getActiveCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_getActiveCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatsGetActiveCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_setActiveCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_setActiveCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatsSetActiveCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_getPendingCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_getPendingCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatsGetPendingCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_setPendingCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_setPendingCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatsSetPendingCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_getHiddenCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_getHiddenCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatsGetHiddenCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_setHiddenCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_setHiddenCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatsSetHiddenCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_getAgentCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_getAgentCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatsGetAgentCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_setAgentCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_setAgentCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatsSetAgentCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_getGridNodeCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_getGridNodeCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatsGetGridNodeCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_setGridNodeCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_setGridNodeCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatsSetGridNodeCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_getGridRegistryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_getGridRegistryCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatsGetGridRegistryCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListingStats_setGridRegistryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListingStats_setGridRegistryCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatsSetGridRegistryCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedListingLease (3 String + 1 Long + 1 Bool, get+set) ---
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedListingLease_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedListingLease(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedListingLease(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedLeaseGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedLeaseSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_getLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_getLeaseId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedLeaseGetLeaseId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_setLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_setLeaseId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedLeaseSetLeaseId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_getOwnerRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_getOwnerRef(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedLeaseGetOwnerRef(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_setOwnerRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_setOwnerRef(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedLeaseSetOwnerRef(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_getExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_getExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedLeaseGetExpiresAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_setExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_setExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedLeaseSetExpiresAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_getRenewalRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_getRenewalRequired(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedLeaseGetRenewalRequired(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingLease_setRenewalRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingLease_setRenewalRequired(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedLeaseSetRenewalRequired(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedListingMetadata (2 String + 2 List<String> + 1 enum + 2 Long, get+set) ---
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedListingMetadata_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedListingMetadata(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedListingMetadata(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getTitle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getTitle(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetTitle(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setTitle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setTitle(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetTitle(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getSummary", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getSummary(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetSummary(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setSummary", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setSummary(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetSummary(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getCategories", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getCategories(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetCategories(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setCategories", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setCategories(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetCategories(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getTags", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getTags(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetTags(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setTags", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setTags(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetTags(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getVisibility", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getVisibility(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetVisibility(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setVisibility", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setVisibility(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetVisibility(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getSearchableText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getSearchableText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetSearchableText(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setSearchableText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setSearchableText(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetSearchableText(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getCreatedAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getCreatedAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetCreatedAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setCreatedAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setCreatedAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetCreatedAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_getUpdatedAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_getUpdatedAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMetaGetUpdatedAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedListingMetadata_setUpdatedAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedListingMetadata_setUpdatedAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMetaSetUpdatedAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2P hosted registry status/info/mutation (cycle 113) ==
    //
    // 40 new TPipe_* exports. Standalone per-field handles for 3 P2P
    // hosted registry models. Nested-data-class fields are skipped
    // (documented in NativeBridge.kt and REVIEW-abi-cycle-113.md).

    // --- P2PHostedRegistryStatus (5 of 6 fields) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryStatus_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryStatus(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryStatus(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_getRegistryName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_getRegistryName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatusGetRegistryName(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_setRegistryName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_setRegistryName(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatusSetRegistryName(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_getDurableStoreKind", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_getDurableStoreKind(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatusGetDurableStoreKind(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_setDurableStoreKind", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_setDurableStoreKind(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatusSetDurableStoreKind(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_getAuditEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_getAuditEnabled(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatusGetAuditEnabled(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_setAuditEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_setAuditEnabled(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatusSetAuditEnabled(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_getOperatorManaged", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_getOperatorManaged(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatusGetOperatorManaged(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_setOperatorManaged", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_setOperatorManaged(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatusSetOperatorManaged(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_getLastExpirySweepEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_getLastExpirySweepEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedStatusGetLastExpirySweepEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_setLastExpirySweepEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_setLastExpirySweepEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedStatusSetLastExpirySweepEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryInfo (10 of 11 fields) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryInfo_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryInfo(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryInfo(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getRegistryName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getRegistryName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetRegistryName(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setRegistryName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setRegistryName(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetRegistryName(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getSupportedListingKinds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getSupportedListingKinds(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetSupportedListingKinds(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setSupportedListingKinds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setSupportedListingKinds(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetSupportedListingKinds(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getRequireAuthForRead", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getRequireAuthForRead(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetRequireAuthForRead(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setRequireAuthForRead", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setRequireAuthForRead(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetRequireAuthForRead(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getRequireAuthForWrite", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getRequireAuthForWrite(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetRequireAuthForWrite(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setRequireAuthForWrite", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setRequireAuthForWrite(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetRequireAuthForWrite(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getAllowAnonymousPublish", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getAllowAnonymousPublish(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetAllowAnonymousPublish(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setAllowAnonymousPublish", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setAllowAnonymousPublish(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetAllowAnonymousPublish(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getListingCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getListingCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetListingCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setListingCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setListingCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetListingCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getActiveListingCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getActiveListingCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetActiveListingCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setActiveListingCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setActiveListingCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetActiveListingCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getDurableStoreKind", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getDurableStoreKind(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetDurableStoreKind(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setDurableStoreKind", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setDurableStoreKind(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetDurableStoreKind(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getAuditEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getAuditEnabled(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetAuditEnabled(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setAuditEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setAuditEnabled(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetAuditEnabled(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getOperatorManaged", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_getOperatorManaged(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedInfoGetOperatorManaged(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setOperatorManaged", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setOperatorManaged(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedInfoSetOperatorManaged(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryMutationResult (2 of 4 simple fields) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryMutationResult_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryMutationResult(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryResult_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryMutationResult(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_getAccepted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryMutationResult_getAccepted(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMutResultGetAccepted(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_setAccepted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryMutationResult_setAccepted(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMutResultSetAccepted(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_getRejectionReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryMutationResult_getRejectionReason(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.hostedMutResultGetRejectionReason(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_setRejectionReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryMutationResult_setRejectionReason(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.hostedMutResultSetRejectionReason(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Nested handle-aliasing (cycle 114) ===================
    //
    // 14 new TPipe_* exports. 8 for DistributionGridProtocolVersion
    // (3 Int fields + 2 lifecycle) and 6 nested-field handle pairs
    // (3 fields × 2 symbols each). See NativeBridge.kt for the
    // findOrAllocate-based stable identity pattern.

    // --- DistributionGridProtocolVersion (3 Int fields) ---
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridProtocolVersion_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridProtocolVersion(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridProtocolVersion_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridProtocolVersion(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_getMajor", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridProtocolVersion_getMajor(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.protoVersionGetMajor(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_setMajor", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridProtocolVersion_setMajor(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.protoVersionSetMajor(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_getMinor", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridProtocolVersion_getMinor(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.protoVersionGetMinor(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_setMinor", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridProtocolVersion_setMinor(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.protoVersionSetMinor(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_getPatch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridProtocolVersion_getPatch(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.protoVersionGetPatch(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridProtocolVersion_setPatch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridProtocolVersion_setPatch(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.protoVersionSetPatch(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- Nested field handle accessors ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_getStatsHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryStatus_getStatsHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.hostedStatusGetStatsHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryStatus_setStatsHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryStatus_setStatsHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.hostedStatusSetStatsHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_getProtocolVersionHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryInfo_getProtocolVersionHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.hostedInfoGetProtocolVersionHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryInfo_setProtocolVersionHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryInfo_setProtocolVersionHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.hostedInfoSetProtocolVersionHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_getLeaseHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryMutationResult_getLeaseHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.hostedMutResultGetLeaseHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_setLeaseHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryMutationResult_setLeaseHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.hostedMutResultSetLeaseHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2PTransport + more nested handle pairs (cycle 115) ==
    //
    // 14 new TPipe_* exports. 8 for P2PTransport (3 fields + 2
    // lifecycle) and 6 for 3 more nested-field handle pairs on
    // P2PDescriptor (pcpDescriptor, requestTemplate, transport).

    // --- P2PTransport (3 fields) ---
    @CEntryPoint(name = "TPipe_P2PTransport_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PTransport_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PTransport(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PTransport_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTransport_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PTransport(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTransport_getTransportMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTransport_getTransportMethod(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pTransportGetTransportMethod(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTransport_setTransportMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTransport_setTransportMethod(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.p2pTransportSetTransportMethod(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTransport_getTransportAddress", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTransport_getTransportAddress(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pTransportGetTransportAddress(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTransport_setTransportAddress", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTransport_setTransportAddress(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.p2pTransportSetTransportAddress(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTransport_getTransportAuthBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTransport_getTransportAuthBody(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pTransportGetTransportAuthBody(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PTransport_setTransportAuthBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PTransport_setTransportAuthBody(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.p2pTransportSetTransportAuthBody(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- 3 more nested handle pairs on P2PDescriptor ---
    @CEntryPoint(name = "TPipe_P2PDescriptor_getPcpDescriptorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PDescriptor_getPcpDescriptorHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pDescriptorGetPcpDescriptorHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setPcpDescriptorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setPcpDescriptorHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.p2pDescriptorSetPcpDescriptorHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getRequestTemplateHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PDescriptor_getRequestTemplateHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pDescriptorGetRequestTemplateHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setRequestTemplateHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setRequestTemplateHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.p2pDescriptorSetRequestTemplateHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getTransportHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PDescriptor_getTransportHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.p2pDescriptorGetTransportHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setTransportHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setTransportHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.p2pDescriptorSetTransportHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2P hosted registry request envelopes (cycle 116) ==
    //
    // 40 new TPipe_* exports. Per-field handles for 6 P2P hosted
    // registry request envelopes. See NativeBridge.kt for the
    // field-by-field mapping. The `listing` nested field on
    // Publish and Update requests is skipped (deferred).

    // --- P2PHostedRegistryPublishRequest ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryPublishRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryPublishRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryPublishRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryPublishRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_getRequestedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryPublishRequest_getRequestedLeaseSeconds(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.publishReqGetRequestedLeaseSeconds(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_setRequestedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryPublishRequest_setRequestedLeaseSeconds(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.publishReqSetRequestedLeaseSeconds(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_getReplaceExisting", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryPublishRequest_getReplaceExisting(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.publishReqGetReplaceExisting(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_setReplaceExisting", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryPublishRequest_setReplaceExisting(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.publishReqSetReplaceExisting(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryUpdateRequest ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryUpdateRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryUpdateRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryUpdateRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.updateReqGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.updateReqSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_getLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_getLeaseId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.updateReqGetLeaseId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_setLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_setLeaseId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.updateReqSetLeaseId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_getRequestedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_getRequestedLeaseSeconds(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.updateReqGetRequestedLeaseSeconds(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_setRequestedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_setRequestedLeaseSeconds(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.updateReqSetRequestedLeaseSeconds(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryRenewRequest ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryRenewRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryRenewRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRenewRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryRenewRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRenewRequest_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.renewReqGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRenewRequest_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.renewReqSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_getLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRenewRequest_getLeaseId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.renewReqGetLeaseId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_setLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRenewRequest_setLeaseId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.renewReqSetLeaseId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_getRequestedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRenewRequest_getRequestedLeaseSeconds(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.renewReqGetRequestedLeaseSeconds(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRenewRequest_setRequestedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRenewRequest_setRequestedLeaseSeconds(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.renewReqSetRequestedLeaseSeconds(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryRemoveRequest ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRemoveRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryRemoveRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryRemoveRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRemoveRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRemoveRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryRemoveRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRemoveRequest_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRemoveRequest_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.removeReqGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRemoveRequest_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRemoveRequest_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.removeReqSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRemoveRequest_getLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRemoveRequest_getLeaseId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.removeReqGetLeaseId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryRemoveRequest_setLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryRemoveRequest_setLeaseId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.removeReqSetLeaseId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryGetRequest ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryGetRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryGetRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryGetRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryGetRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryGetRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryGetRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryGetRequest_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryGetRequest_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.getReqGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryGetRequest_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryGetRequest_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.getReqSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryModerateRequest ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryModerateRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryModerateRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryModerateRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryModerateRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryModerateRequest_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.moderateReqGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryModerateRequest_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.moderateReqSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_getModerationState", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryModerateRequest_getModerationState(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.moderateReqGetModerationState(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_setModerationState", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryModerateRequest_setModerationState(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.moderateReqSetModerationState(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_getReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryModerateRequest_getReason(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.moderateReqGetReason(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryModerateRequest_setReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryModerateRequest_setReason(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.moderateReqSetReason(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2PHostedRegistryListing (cycle 117) =================
    //
    // 16 new TPipe_* exports. Per-field handles + 3 nested handle
    // pairs. See NativeBridge.kt for the field-by-field mapping.

    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryListing_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2PHostedRegistryListing(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2PHostedRegistryListing(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_getListingId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.listingGetListingId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setListingId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setListingId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.listingSetListingId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getKind", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_getKind(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.listingGetKind(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setKind", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setKind(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.listingSetKind(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getModerationState", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_getModerationState(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.listingGetModerationState(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setModerationState", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setModerationState(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.listingSetModerationState(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getAttestationRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_getAttestationRef(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.listingGetAttestationRef(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setAttestationRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setAttestationRef(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.listingSetAttestationRef(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getMetadataHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryListing_getMetadataHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.listingGetMetadataHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setMetadataHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setMetadataHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.listingSetMetadataHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getPublicDescriptorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryListing_getPublicDescriptorHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.listingGetPublicDescriptorHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setPublicDescriptorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setPublicDescriptorHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.listingSetPublicDescriptorHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getLeaseHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryListing_getLeaseHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.listingGetLeaseHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setLeaseHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setLeaseHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.listingSetLeaseHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Close deferred listing fields (cycle 118) =============
    //
    // 6 new TPipe_* exports. Closes the 3 deferred listing fields
    // from cycles 113 and 116. See NativeBridge.kt for the parent/
    // child HandleKind mapping.

    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_getListingHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryMutationResult_getListingHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.hostedMutResultGetListingHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryMutationResult_setListingHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryMutationResult_setListingHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.hostedMutResultSetListingHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_getListingHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryPublishRequest_getListingHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.publishReqGetListingHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryPublishRequest_setListingHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryPublishRequest_setListingHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.publishReqSetListingHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_getListingHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryUpdateRequest_getListingHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.updateReqGetListingHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryUpdateRequest_setListingHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryUpdateRequest_setListingHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.updateReqSetListingHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Grid advertisement types + 2 deferred fields (cycle 119) ==
    //
    // 22 new TPipe_* exports. See NativeBridge.kt for the per-class
    // and nested-pair mapping.

    // --- DistributionGridNodeAdvertisement (4 simple fields) ---
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridNodeAdvertisement_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridNodeAdvertisement(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridNodeAdvertisement(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_getRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_getRegistryId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeAdGetRegistryId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_setRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_setRegistryId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeAdSetRegistryId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_getAttestationRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_getAttestationRef(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeAdGetAttestationRef(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_setAttestationRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_setAttestationRef(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeAdSetAttestationRef(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_getDiscoveredAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_getDiscoveredAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeAdGetDiscoveredAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_setDiscoveredAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_setDiscoveredAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeAdSetDiscoveredAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_getExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_getExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeAdGetExpiresAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_setExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_setExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeAdSetExpiresAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- DistributionGridRegistryAdvertisement (3 simple fields) ---
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridRegistryAdvertisement_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridRegistryAdvertisement(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridRegistryAdvertisement(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_getAttestationRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_getAttestationRef(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.registryAdGetAttestationRef(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_setAttestationRef", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_setAttestationRef(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.registryAdSetAttestationRef(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_getDiscoveredAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_getDiscoveredAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.registryAdGetDiscoveredAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_setDiscoveredAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_setDiscoveredAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.registryAdSetDiscoveredAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_getExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_getExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.registryAdGetExpiresAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_setExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_setExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.registryAdSetExpiresAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- 2 nested handle pairs on P2PHostedRegistryListing (closes cycle 117 deferred) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getGridNodeAdvertisementHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryListing_getGridNodeAdvertisementHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.listingGetGridNodeAdvertisementHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setGridNodeAdvertisementHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setGridNodeAdvertisementHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.listingSetGridNodeAdvertisementHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_getGridRegistryAdvertisementHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryListing_getGridRegistryAdvertisementHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.listingGetGridRegistryAdvertisementHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryListing_setGridRegistryAdvertisementHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryListing_setGridRegistryAdvertisementHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.listingSetGridRegistryAdvertisementHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= 3 grid metadata types + 5 nested pairs (cycle 120) ==
    //
    // 44 new TPipe_* exports. See NativeBridge.kt for the per-class
    // and nested-pair mapping. List<X> fields and inner data classes
    // (TracePolicy, RoutingPolicy) are still skipped.

    // --- DistributionGridRegistrationLease (6 simple fields) ---
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridRegistrationLease_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridRegistrationLease(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridRegistrationLease(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_getLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_getLeaseId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regLeaseGetLeaseId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_setLeaseId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_setLeaseId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regLeaseSetLeaseId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_getNodeId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_getNodeId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regLeaseGetNodeId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_setNodeId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_setNodeId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regLeaseSetNodeId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_getRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_getRegistryId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regLeaseGetRegistryId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_setRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_setRegistryId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regLeaseSetRegistryId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_getGrantedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_getGrantedLeaseSeconds(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regLeaseGetGrantedLeaseSeconds(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_setGrantedLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_setGrantedLeaseSeconds(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regLeaseSetGrantedLeaseSeconds(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_getExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_getExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regLeaseGetExpiresAtEpochMillis(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_setExpiresAtEpochMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_setExpiresAtEpochMillis(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regLeaseSetExpiresAtEpochMillis(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_getRenewalRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_getRenewalRequired(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regLeaseGetRenewalRequired(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistrationLease_setRenewalRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistrationLease_setRenewalRequired(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regLeaseSetRenewalRequired(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- DistributionGridRegistryMetadata (5 simple fields) ---
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridRegistryMetadata_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridRegistryMetadata(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridRegistryMetadata(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_getRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_getRegistryId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regMetaGetRegistryId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_setRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_setRegistryId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regMetaSetRegistryId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_getTrustDomainId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_getTrustDomainId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regMetaGetTrustDomainId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_setTrustDomainId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_setTrustDomainId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regMetaSetTrustDomainId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_getBootstrapTrusted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_getBootstrapTrusted(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regMetaGetBootstrapTrusted(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_setBootstrapTrusted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_setBootstrapTrusted(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regMetaSetBootstrapTrusted(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_getLeaseRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_getLeaseRequired(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regMetaGetLeaseRequired(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_setLeaseRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_setLeaseRequired(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regMetaSetLeaseRequired(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_getDefaultLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_getDefaultLeaseSeconds(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regMetaGetDefaultLeaseSeconds(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_setDefaultLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_setDefaultLeaseSeconds(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regMetaSetDefaultLeaseSeconds(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_getMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_getMode(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regMetaGetMode(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_setMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_setMode(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regMetaSetMode(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- DistributionGridNodeMetadata (3 simple fields) ---
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridNodeMetadata_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridNodeMetadata(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridNodeMetadata(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getNodeId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_getNodeId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeMetaGetNodeId(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setNodeId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setNodeId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeMetaSetNodeId(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getRequiresHandshake", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_getRequiresHandshake(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeMetaGetRequiresHandshake(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setRequiresHandshake", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setRequiresHandshake(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeMetaSetRequiresHandshake(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getActsAsRegistry", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_getActsAsRegistry(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeMetaGetActsAsRegistry(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setActsAsRegistry", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setActsAsRegistry(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeMetaSetActsAsRegistry(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- 5 nested handle pairs (closes cycle 119 deferred) ---
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_getDescriptorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridNodeAdvertisement_getDescriptorHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.nodeAdGetDescriptorHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_setDescriptorHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_setDescriptorHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.nodeAdSetDescriptorHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_getMetadataHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridNodeAdvertisement_getMetadataHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.nodeAdGetMetadataHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_setMetadataHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_setMetadataHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.nodeAdSetMetadataHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_getLeaseHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridNodeAdvertisement_getLeaseHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.nodeAdGetLeaseHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeAdvertisement_setLeaseHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeAdvertisement_setLeaseHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.nodeAdSetLeaseHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_getTransportHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridRegistryAdvertisement_getTransportHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.regAdGetTransportHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_setTransportHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_setTransportHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.regAdSetTransportHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_getMetadataHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridRegistryAdvertisement_getMetadataHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.regAdGetMetadataHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryAdvertisement_setMetadataHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryAdvertisement_setMetadataHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.regAdSetMetadataHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= 2 inner data classes + 2 nested pairs (cycle 121) =======
    //
    // 38 new TPipe_* exports. See NativeBridge.kt for the per-class
    // and nested-pair mapping.

    // --- DistributionGridTracePolicy (5 simple fields) ---
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridTracePolicy_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridTracePolicy(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridTracePolicy(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_getAllowTracing", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_getAllowTracing(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tracePolicyGetAllowTracing(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_setAllowTracing", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_setAllowTracing(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tracePolicySetAllowTracing(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_getAllowTracePersistence", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_getAllowTracePersistence(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tracePolicyGetAllowTracePersistence(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_setAllowTracePersistence", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_setAllowTracePersistence(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tracePolicySetAllowTracePersistence(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_getRequireRedaction", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_getRequireRedaction(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tracePolicyGetRequireRedaction(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_setRequireRedaction", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_setRequireRedaction(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tracePolicySetRequireRedaction(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_getRejectNonCompliantNodes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_getRejectNonCompliantNodes(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tracePolicyGetRejectNonCompliantNodes(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_setRejectNonCompliantNodes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_setRejectNonCompliantNodes(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tracePolicySetRejectNonCompliantNodes(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- DistributionGridRoutingPolicy (7 simple + 1 nested handle) ---
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridRoutingPolicy_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createDistributionGridRoutingPolicy(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseDistributionGridRoutingPolicy(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getCompletionReturnMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getCompletionReturnMode(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetCompletionReturnMode(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setCompletionReturnMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setCompletionReturnMode(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetCompletionReturnMode(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getFailureReturnMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getFailureReturnMode(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetFailureReturnMode(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setFailureReturnMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setFailureReturnMode(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetFailureReturnMode(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getReturnAfterFirstLocalWork", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getReturnAfterFirstLocalWork(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetReturnAfterFirstLocalWork(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setReturnAfterFirstLocalWork", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setReturnAfterFirstLocalWork(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetReturnAfterFirstLocalWork(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getAllowRetrySamePeer", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getAllowRetrySamePeer(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetAllowRetrySamePeer(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setAllowRetrySamePeer", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setAllowRetrySamePeer(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetAllowRetrySamePeer(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getMaxRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getMaxRetryCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetMaxRetryCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setMaxRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setMaxRetryCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetMaxRetryCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getAllowAlternatePeers", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getAllowAlternatePeers(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetAllowAlternatePeers(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setAllowAlternatePeers", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setAllowAlternatePeers(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetAllowAlternatePeers(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getMaxHopCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getMaxHopCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetMaxHopCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setMaxHopCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setMaxHopCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetMaxHopCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getAllowRemotePcpForwarding", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_getAllowRemotePcpForwarding(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.routingPolicyGetAllowRemotePcpForwarding(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setAllowRemotePcpForwarding", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setAllowRemotePcpForwarding(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.routingPolicySetAllowRemotePcpForwarding(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_getExplicitReturnTransportHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridRoutingPolicy_getExplicitReturnTransportHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.routingPolicyGetExplicitReturnTransportHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRoutingPolicy_setExplicitReturnTransportHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRoutingPolicy_setExplicitReturnTransportHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.routingPolicySetExplicitReturnTransportHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- 2 nested handle pairs on DistributionGridNodeMetadata (closes cycle 120 deferred) ---
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getDefaultTracePolicyHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridNodeMetadata_getDefaultTracePolicyHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.nodeMetaGetDefaultTracePolicyHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setDefaultTracePolicyHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setDefaultTracePolicyHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.nodeMetaSetDefaultTracePolicyHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getDefaultRoutingPolicyHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGridNodeMetadata_getDefaultRoutingPolicyHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.nodeMetaGetDefaultRoutingPolicyHandle(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setDefaultRoutingPolicyHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setDefaultRoutingPolicyHandle(IsolateThread thread, long handle, long childHandle) {
        try { return NativeBridge.INSTANCE.nodeMetaSetDefaultRoutingPolicyHandle(handle, childHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= 7 List<X> fields on grid types (cycle 122) ==============
    //
    // 14 new TPipe_* exports. Per-field accessors for the 7
    // MutableList<X> fields that were deferred in cycles 119/120/121.

    // --- DistributionGridNodeMetadata List fields (4) ---
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getSupportedProtocolVersions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_getSupportedProtocolVersions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeMetaGetSupportedProtocolVersions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setSupportedProtocolVersions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setSupportedProtocolVersions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeMetaSetSupportedProtocolVersions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getRoleCapabilities", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_getRoleCapabilities(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeMetaGetRoleCapabilities(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setRoleCapabilities", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setRoleCapabilities(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeMetaSetRoleCapabilities(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getRegistryMemberships", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_getRegistryMemberships(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeMetaGetRegistryMemberships(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setRegistryMemberships", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setRegistryMemberships(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeMetaSetRegistryMemberships(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_getSupportedTransports", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_getSupportedTransports(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.nodeMetaGetSupportedTransports(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridNodeMetadata_setSupportedTransports", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridNodeMetadata_setSupportedTransports(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.nodeMetaSetSupportedTransports(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- DistributionGridRegistryMetadata List field (1) ---
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_getSupportedProtocolVersions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_getSupportedProtocolVersions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.regMetaGetSupportedProtocolVersions(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridRegistryMetadata_setSupportedProtocolVersions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridRegistryMetadata_setSupportedProtocolVersions(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.regMetaSetSupportedProtocolVersions(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- DistributionGridTracePolicy List fields (2) ---
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_getAllowedStorageClasses", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_getAllowedStorageClasses(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tracePolicyGetAllowedStorageClasses(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_setAllowedStorageClasses", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_setAllowedStorageClasses(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tracePolicySetAllowedStorageClasses(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_getDisallowedStorageClasses", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_getDisallowedStorageClasses(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tracePolicyGetDisallowedStorageClasses(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGridTracePolicy_setDisallowedStorageClasses", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGridTracePolicy_setDisallowedStorageClasses(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.tracePolicySetDisallowedStorageClasses(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2P hosted registry facet types (cycle 123) ==============
    //
    // 28 new TPipe_* exports. 3 new HandleKinds:
    //   - P2PHostedRegistryFacetRequest (lifecycle only; query field deferred)
    //   - P2PHostedRegistryFacetBucket (lifecycle + 2 simple fields)
    //   - P2PHostedRegistryFacetResult (lifecycle + 2 scalars + 7 List<FacetBucket>)

    // --- P2PHostedRegistryFacetRequest (lifecycle only) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetRequest_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryFacetRequest_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2pHostedRegistryFacetRequest(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetRequest_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetRequest_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2pHostedRegistryFacetRequest(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryFacetBucket (lifecycle + 2 fields) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetBucket_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryFacetBucket_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2pHostedRegistryFacetBucket(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetBucket_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetBucket_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2pHostedRegistryFacetBucket(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetBucket_getValue", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetBucket_getValue(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetBucketGetValue(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetBucket_setValue", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetBucket_setValue(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetBucketSetValue(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetBucket_getCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetBucket_getCount(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetBucketGetCount(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetBucket_setCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetBucket_setCount(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetBucketSetCount(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    // --- P2PHostedRegistryFacetResult (lifecycle + 2 scalars + 7 List) ---
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistryFacetResult_create(IsolateThread thread) {
        try { return NativeBridge.INSTANCE.createP2pHostedRegistryFacetResult(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_release(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.releaseP2pHostedRegistryFacetResult(handle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getAccepted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getAccepted(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetAccepted(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setAccepted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setAccepted(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetAccepted(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getRejectionReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getRejectionReason(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetRejectionReason(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setRejectionReason", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setRejectionReason(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetRejectionReason(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getListingKinds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getListingKinds(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetListingKinds(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setListingKinds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setListingKinds(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetListingKinds(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getCategories", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getCategories(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetCategories(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setCategories", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setCategories(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetCategories(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getTags", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getTags(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetTags(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setTags", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setTags(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetTags(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getTransportMethods", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getTransportMethods(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetTransportMethods(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setTransportMethods", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setTransportMethods(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetTransportMethods(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getAuthRequirements", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getAuthRequirements(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetAuthRequirements(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setAuthRequirements", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setAuthRequirements(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetAuthRequirements(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getTrustDomains", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getTrustDomains(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetTrustDomains(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setTrustDomains", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setTrustDomains(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetTrustDomains(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_getModerationStates", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_getModerationStates(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.facetResultGetModerationStates(handle, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PHostedRegistryFacetResult_setModerationStates", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistryFacetResult_setModerationStates(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.facetResultSetModerationStates(handle, s.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= TokenBudgetSettings (Cycle 9) ==============================

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_TokenBudgetSettings_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createTokenBudgetSettings();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseTokenBudgetSettings(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setUserPromptSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setUserPromptSize(IsolateThread thread, long handle, int value, int hasValue) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetSetUserPromptSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getUserPromptSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getUserPromptSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetGetUserPromptSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setMaxTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setMaxTokens(IsolateThread thread, long handle, int value, int hasValue) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetSetMaxTokens(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getMaxTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getMaxTokens(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetGetMaxTokens(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setReasoningBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setReasoningBudget(IsolateThread thread, long handle, int value, int hasValue) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetSetReasoningBudget(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getReasoningBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getReasoningBudget(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetGetReasoningBudget(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setContextWindowSize(IsolateThread thread, long handle, int value, int hasValue) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetSetContextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getContextWindowSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetGetContextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setTruncationMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setTruncationMethod(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetSetTruncationMethod(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getTruncationMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getTruncationMethod(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetGetTruncationMethod(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setMultiPageBudgetStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setMultiPageBudgetStrategy(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetSetMultiPageBudgetStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getMultiPageBudgetStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getMultiPageBudgetStrategy(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.tokenBudgetGetMultiPageBudgetStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Junction (Cycle 8) ==========================================

    @CEntryPoint(name = "TPipe_Junction_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createJunction();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseJunction(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setStrategy(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.junctionSetStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_simultaneous", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_simultaneous(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.junctionSimultaneous(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_conversational", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_conversational(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.junctionConversational(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_roundRobin", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_roundRobin(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.junctionRoundRobin(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setRounds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setRounds(IsolateThread thread, long handle, int rounds) {
        try {
            return NativeBridge.INSTANCE.junctionSetRounds(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), rounds);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setMaxNestedDepth", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setMaxNestedDepth(IsolateThread thread, long handle, int depth) {
        try {
            return NativeBridge.INSTANCE.junctionSetMaxNestedDepth(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), depth);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setModeratorIntervention", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setModeratorIntervention(IsolateThread thread, long handle, int enabled) {
        try {
            return NativeBridge.INSTANCE.junctionSetModeratorIntervention(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), enabled != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Junction strategy + moderator intervention getters (Cycle 78) ===

    @CEntryPoint(name = "TPipe_Junction_getStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getStrategy(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.junctionGetStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_isModeratorInterventionEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_isModeratorInterventionEnabled(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.junctionIsModeratorInterventionEnabled(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setVotingThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setVotingThreshold(IsolateThread thread, long handle, double threshold) {
        try {
            return NativeBridge.INSTANCE.junctionSetVotingThreshold(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), threshold);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_getVotingThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_Junction_getVotingThreshold(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return -7.0;
        try { return NativeBridge.INSTANCE.junctionGetVotingThreshold(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return -1.0; }
    }

    //============================================= Junction DiscussionState fields (Cycle 82) ====================

    @CEntryPoint(name = "TPipe_Junction_getTopic", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getTopic(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetTopic(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_setTopic", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setTopic(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetTopic(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getCurrentRound", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getCurrentRound(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetCurrentRound(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getRounds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getRounds(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetRounds(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getConsensusThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_Junction_getConsensusThreshold(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return -7.0;
        try { return NativeBridge.INSTANCE.junctionGetConsensusThreshold(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return -1.0; }
    }

    @CEntryPoint(name = "TPipe_Junction_getConsensusReached", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getConsensusReached(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetConsensusReached(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getFinalDecision", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getFinalDecision(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetFinalDecision(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_setFinalDecision", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setFinalDecision(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetFinalDecision(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getModeratorNotes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getModeratorNotes(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetModeratorNotes(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_setModeratorNotes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setModeratorNotes(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetModeratorNotes(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_pause", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_pause(IsolateThread thread, long handle) {
        try {
            NativeBridge.INSTANCE.junctionPause(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
            return ErrorCode.OK;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_resume", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_resume(IsolateThread thread, long handle) {
        try {
            NativeBridge.INSTANCE.junctionResume(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
            return ErrorCode.OK;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_enableTracing", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_enableTracing(IsolateThread thread, long handle) {
        try {
            NativeBridge.INSTANCE.junctionEnableTracing(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
            return ErrorCode.OK;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_disableTracing", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_disableTracing(IsolateThread thread, long handle) {
        try {
            NativeBridge.INSTANCE.junctionDisableTracing(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
            return ErrorCode.OK;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_clearTrace", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_clearTrace(IsolateThread thread, long handle) {
        try {
            NativeBridge.INSTANCE.junctionClearTrace(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
            return ErrorCode.OK;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Junction read-only bindings (Cycle 30) =======================

    @CEntryPoint(name = "TPipe_Junction_getId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getParentP2PInterfaceHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Junction_getParentP2PInterfaceHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.junctionGetParentP2PInterfaceHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getContainerObjectJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getContainerObjectJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetContainerObjectJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getTracingEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getTracingEnabled(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.junctionGetTracingEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getMaxNestedDepth", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getMaxNestedDepth(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.junctionGetMaxNestedDepth(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowRecipeOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowRecipeOrdinal(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.junctionGetWorkflowRecipeOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getIsPaused", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getIsPaused(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.junctionGetIsPaused(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getModeratorInterventionEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getModeratorInterventionEnabled(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.junctionGetModeratorInterventionEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getActiveBindingRolesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getActiveBindingRolesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetActiveBindingRolesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getParticipantNamesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getParticipantNamesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetParticipantNamesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= DistributionGrid read-only bindings (Cycle 30) =============

    @CEntryPoint(name = "TPipe_DistributionGrid_getId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getParentP2PInterfaceHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGrid_getParentP2PInterfaceHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridGetParentP2PInterfaceHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getContainerObjectJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getContainerObjectJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetContainerObjectJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getMaxHops", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getMaxHops(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridGetMaxHops(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getRpcTimeoutMillis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_DistributionGrid_getRpcTimeoutMillis(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridGetRpcTimeoutMillis(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getMaxSessionDurationSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getMaxSessionDurationSeconds(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridGetMaxSessionDurationSeconds(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getRoutingPolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getRoutingPolicyJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetRoutingPolicyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getMemoryPolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getMemoryPolicyJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetMemoryPolicyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getRegistryMetadataJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getRegistryMetadataJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetRegistryMetadataJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= DistributionGridRegistryMetadata (Cycle 75) ============
    //
    // 14 new exports: setRegistryMetadataJson, per-field setters/getters
    // for the 6 scalar fields of the registry metadata, and a clear method.

    @CEntryPoint(name = "TPipe_DistributionGrid_setRegistryMetadataJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRegistryMetadataJson(IsolateThread thread, long handle, CCharPointer json) {
        try {
            String s = json.isNull() ? "" : CTypeConversion.toJavaString(json);
            return NativeBridge.INSTANCE.distributionGridSetRegistryMetadataJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getRegistryMetadataRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getRegistryMetadataRegistryId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetRegistryMetadataRegistryId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setRegistryMetadataRegistryId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRegistryMetadataRegistryId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.distributionGridSetRegistryMetadataRegistryId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getRegistryMetadataTrustDomainId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getRegistryMetadataTrustDomainId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetRegistryMetadataTrustDomainId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setRegistryMetadataTrustDomainId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRegistryMetadataTrustDomainId(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.distributionGridSetRegistryMetadataTrustDomainId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_isRegistryMetadataBootstrapTrusted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_isRegistryMetadataBootstrapTrusted(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.distributionGridIsRegistryMetadataBootstrapTrusted(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setRegistryMetadataBootstrapTrusted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRegistryMetadataBootstrapTrusted(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.distributionGridSetRegistryMetadataBootstrapTrusted(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_isRegistryMetadataLeaseRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_isRegistryMetadataLeaseRequired(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.distributionGridIsRegistryMetadataLeaseRequired(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setRegistryMetadataLeaseRequired", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRegistryMetadataLeaseRequired(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.distributionGridSetRegistryMetadataLeaseRequired(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getRegistryMetadataDefaultLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getRegistryMetadataDefaultLeaseSeconds(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.distributionGridGetRegistryMetadataDefaultLeaseSeconds(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setRegistryMetadataDefaultLeaseSeconds", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRegistryMetadataDefaultLeaseSeconds(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.distributionGridSetRegistryMetadataDefaultLeaseSeconds(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getRegistryMetadataMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getRegistryMetadataMode(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.distributionGridGetRegistryMetadataMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setRegistryMetadataMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRegistryMetadataMode(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.distributionGridSetRegistryMetadataMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_clearRegistryMetadata", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_clearRegistryMetadata(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.distributionGridClearRegistryMetadata(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getTrustVerifierClassName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getTrustVerifierClassName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetTrustVerifierClassName(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_hasRouterBinding", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_hasRouterBinding(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridHasRouterBinding(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_hasWorkerBinding", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_hasWorkerBinding(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridHasWorkerBinding(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getLocalPeerCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getLocalPeerCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridGetLocalPeerCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getExternalPeerCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getExternalPeerCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.distributionGridGetExternalPeerCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Manifold (Cycle 7) ==========================================

    @CEntryPoint(name = "TPipe_Manifold_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Manifold_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createManifold();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseManifold(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.manifoldGetName(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setName(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String s = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.manifoldSetName(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setMaxLoopIterations", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setMaxLoopIterations(IsolateThread thread, long handle, int limit, int hasLimit) {
        try {
            return NativeBridge.INSTANCE.manifoldSetMaxLoopIterations(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), limit, hasLimit != 0);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getMaxLoopIterations", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getMaxLoopIterations(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldGetMaxLoopIterations(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_hasLoopLimit", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_hasLoopLimit(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldHasLoopLimit(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setContextWindowSize(IsolateThread thread, long handle, int size) {
        try {
            return NativeBridge.INSTANCE.manifoldSetContextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), size);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getContextWindowSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldGetContextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setTruncationMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setTruncationMethod(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.manifoldSetTruncationMethod(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getTruncationMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getTruncationMethod(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldGetTruncationMethod(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setManagerTokenBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setManagerTokenBudget(IsolateThread thread, long manifoldHandle, long budgetHandle) {
        try {
            return NativeBridge.INSTANCE.manifoldSetManagerTokenBudget(
                com.TTT.Native.TpipeHandleJvm.fromRaw(manifoldHandle),
                com.TTT.Native.TpipeHandleJvm.fromRaw(budgetHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getManagerTokenBudget_userPromptSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getManagerTokenBudget_userPromptSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldGetManagerTokenBudget_userPromptSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getManagerTokenBudget_maxTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getManagerTokenBudget_maxTokens(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldGetManagerTokenBudget_maxTokens(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getManagerTokenBudget_reasoningBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getManagerTokenBudget_reasoningBudget(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldGetManagerTokenBudget_reasoningBudget(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getManagerTokenBudget_contextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getManagerTokenBudget_contextWindowSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldGetManagerTokenBudget_contextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Manifold read-only bindings (Cycle 29) ==========================

    @CEntryPoint(name = "TPipe_Manifold_workersHaveOverflowProtection", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_workersHaveOverflowProtection(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.manifoldWorkersHaveOverflowProtection(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getWorkersWithoutOverflowProtection", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getWorkersWithoutOverflowProtection(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetWorkersWithoutOverflowProtection(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getWorkerNames", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getWorkerNames(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetWorkerNames(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getPipelinesFromInterfaceJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getPipelinesFromInterfaceJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetPipelinesFromInterfaceJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getManagerPipelineHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Manifold_getManagerPipelineHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.manifoldGetManagerPipelineHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getWorkerPipelineHandlesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getWorkerPipelineHandlesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetWorkerPipelineHandlesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getWorkerComponentHandlesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getWorkerComponentHandlesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetWorkerComponentHandlesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getContainerObjectJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getContainerObjectJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetContainerObjectJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getParentP2PInterfaceHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Manifold_getParentP2PInterfaceHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.manifoldGetParentP2PInterfaceHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getLoopIterationCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getLoopIterationCount(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.manifoldGetLoopIterationCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Manifold TaskProgress fields (Cycle 81) =====================

    @CEntryPoint(name = "TPipe_Manifold_getTaskDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getTaskDescription(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetTaskDescription(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_setTaskDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setTaskDescription(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetTaskDescription(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getNextTaskInstructions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getNextTaskInstructions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetNextTaskInstructions(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_setNextTaskInstructions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setNextTaskInstructions(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetNextTaskInstructions(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getTaskProgressStatus", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getTaskProgressStatus(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetTaskProgressStatus(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_setTaskProgressStatus", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setTaskProgressStatus(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetTaskProgressStatus(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getIsTaskComplete", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getIsTaskComplete(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldGetIsTaskComplete(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_setIsTaskComplete", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setIsTaskComplete(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldSetIsTaskComplete(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_isManagerBudgetControlEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_isManagerBudgetControlEnabled(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.manifoldIsManagerBudgetControlEnabled(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getInitialUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getInitialUserPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.manifoldGetInitialUserPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setInitialUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setInitialUserPrompt(IsolateThread thread, long handle, CCharPointer prompt) {
        try {
            String s = prompt.isNull() ? "" : CTypeConversion.toJavaString(prompt);
            return NativeBridge.INSTANCE.manifoldSetInitialUserPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= TruncationSettings (Cycle 6) ===================================

    @CEntryPoint(name = "TPipe_Pipe_getMultiplyWindowSizeBy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getMultiplyWindowSizeBy(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetMultiplyWindowSizeBy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setMultiplyWindowSizeBy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setMultiplyWindowSizeBy(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetMultiplyWindowSizeBy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getNonWordSplitCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getNonWordSplitCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetNonWordSplitCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setNonWordSplitCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setNonWordSplitCount(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetNonWordSplitCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_isFavorWholeWords", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_isFavorWholeWords(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeIsFavorWholeWords(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setFavorWholeWords", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setFavorWholeWords(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetFavorWholeWords(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_isSplitForNonWordChar", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_isSplitForNonWordChar(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeIsSplitForNonWordChar(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setSplitForNonWordChar", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setSplitForNonWordChar(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetSplitForNonWordChar(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_isCountSubWordsInFirstWord", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_isCountSubWordsInFirstWord(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeIsCountSubWordsInFirstWord(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setCountSubWordsInFirstWord", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setCountSubWordsInFirstWord(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetCountSubWordsInFirstWord(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_isCountOnlyFirstWordFound", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_isCountOnlyFirstWordFound(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeIsCountOnlyFirstWordFound(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setCountOnlyFirstWordFound", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setCountOnlyFirstWordFound(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetCountOnlyFirstWordFound(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getMultiPageBudgetStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getMultiPageBudgetStrategy(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetMultiPageBudgetStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setMultiPageBudgetStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setMultiPageBudgetStrategy(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.pipeSetMultiPageBudgetStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PumpStation (Cycle 14) =========================================

    @CEntryPoint(name = "TPipe_PumpStation_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_create(IsolateThread thread) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try {
            return NativeBridge.INSTANCE.createPumpStation();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releasePumpStation(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_tripKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_tripKillSwitch(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationTripKillSwitch(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle),
                outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_requestJudgeNextTurn", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_requestJudgeNextTurn(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationRequestJudgeNextTurn(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_pauseAt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_pauseAt(IsolateThread thread, long handle, int phaseOrdinal) {
        try {
            return NativeBridge.INSTANCE.pumpStationPauseAt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), phaseOrdinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- maxTurns ---

    @CEntryPoint(name = "TPipe_PumpStation_getMaxTurns", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxTurns(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetMaxTurns(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setMaxTurns", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxTurns(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetMaxTurns(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- maxTurnHistorySize ---

    @CEntryPoint(name = "TPipe_PumpStation_getMaxTurnHistorySize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxTurnHistorySize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetMaxTurnHistorySize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setMaxTurnHistorySize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxTurnHistorySize(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetMaxTurnHistorySize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- personality ---

    @CEntryPoint(name = "TPipe_PumpStation_getPersonality", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPersonality(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetPersonality(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle),
                outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setPersonality", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPersonality(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetPersonality(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- systemTask ---

    @CEntryPoint(name = "TPipe_PumpStation_getSystemTask", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSystemTask(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetSystemTask(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle),
                outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSystemTask", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSystemTask(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetSystemTask(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- userGuidelines ---

    @CEntryPoint(name = "TPipe_PumpStation_getUserGuidelines", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getUserGuidelines(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetUserGuidelines(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle),
                outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setUserGuidelines", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setUserGuidelines(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetUserGuidelines(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- entryUserPrompt ---

    @CEntryPoint(name = "TPipe_PumpStation_getEntryUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getEntryUserPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetEntryUserPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle),
                outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setEntryUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setEntryUserPrompt(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetEntryUserPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- turnSummary ---

    @CEntryPoint(name = "TPipe_PumpStation_getTurnSummary", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getTurnSummary(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetTurnSummary(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle),
                outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- concurrencyMode ---

    @CEntryPoint(name = "TPipe_PumpStation_getConcurrencyMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getConcurrencyMode(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetConcurrencyMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setConcurrencyMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setConcurrencyMode(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetConcurrencyMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- memoryManagementMode ---

    @CEntryPoint(name = "TPipe_PumpStation_getMemoryManagementMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMemoryManagementMode(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetMemoryManagementMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setMemoryManagementMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMemoryManagementMode(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetMemoryManagementMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- compactionStrategy ---

    @CEntryPoint(name = "TPipe_PumpStation_getCompactionStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getCompactionStrategy(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetCompactionStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setCompactionStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setCompactionStrategy(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetCompactionStrategy(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- compactionThreshold ---

    @CEntryPoint(name = "TPipe_PumpStation_getCompactionThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_PumpStation_getCompactionThreshold(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetCompactionThreshold(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return -1.0;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setCompactionThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setCompactionThreshold(IsolateThread thread, long handle, double value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetCompactionThreshold(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- judgeRunMode ---

    @CEntryPoint(name = "TPipe_PumpStation_getJudgeRunMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getJudgeRunMode(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetJudgeRunMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setJudgeRunMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setJudgeRunMode(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetJudgeRunMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- skipJudgeOnFirstTurn ---

    @CEntryPoint(name = "TPipe_PumpStation_getSkipJudgeOnFirstTurn", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSkipJudgeOnFirstTurn(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetSkipJudgeOnFirstTurn(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSkipJudgeOnFirstTurn", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSkipJudgeOnFirstTurn(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetSkipJudgeOnFirstTurn(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- pathExecutionShape ---

    @CEntryPoint(name = "TPipe_PumpStation_getPathExecutionShape", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathExecutionShape(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetPathExecutionShape(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getVisiblePathDescriptorsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getVisiblePathDescriptorsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pumpStationGetVisiblePathDescriptorsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Per-path add/remove/check/JSON (Cycle 68) ============
    //
    // 5 new exports. The C ABI had no way to add or remove paths
    // on a PumpStation before this cycle. The C side could only
    // configure the station's settings.

    @CEntryPoint(name = "TPipe_PumpStation_addPathJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_addPathJson(IsolateThread thread, long handle, CCharPointer json) {
        try {
            String j = json.isNull() ? "" : CTypeConversion.toJavaString(json);
            return NativeBridge.INSTANCE.pumpStationAddPathJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), j);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_removePath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_removePath(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationRemovePath(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_hasPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_hasPath(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationHasPath(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathJson(IsolateThread thread, long handle, CCharPointer name, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.pumpStationGetPathJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetPathCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PathObject per-field accessors (Cycle 70) ============
    //
    // 10 new exports. The C side previously could only configure a
    // PathObject via the full JSON descriptor in addPathJson. This
    // cycle adds per-field setters/getters for the most commonly
    // tweaked fields: description, schema, dispatchHint, riskLevel,
    // runsInBackground.

    @CEntryPoint(name = "TPipe_PumpStation_setPathDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathDescription(IsolateThread thread, long handle, CCharPointer name, CCharPointer description) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            String d = description.isNull() ? "" : CTypeConversion.toJavaString(description);
            return NativeBridge.INSTANCE.pumpStationSetPathDescription(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, d);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathDescription", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathDescription(IsolateThread thread, long handle, CCharPointer name, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.pumpStationGetPathDescription(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setPathSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathSchema(IsolateThread thread, long handle, CCharPointer name, CCharPointer schema) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            String s = schema.isNull() ? "" : CTypeConversion.toJavaString(schema);
            return NativeBridge.INSTANCE.pumpStationSetPathSchema(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathSchema", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathSchema(IsolateThread thread, long handle, CCharPointer name, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.pumpStationGetPathSchema(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setPathDispatchHint", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathDispatchHint(IsolateThread thread, long handle, CCharPointer name, CCharPointer hint) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            String h = hint.isNull() ? "" : CTypeConversion.toJavaString(hint);
            return NativeBridge.INSTANCE.pumpStationSetPathDispatchHint(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, h);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathDispatchHint", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathDispatchHint(IsolateThread thread, long handle, CCharPointer name, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.pumpStationGetPathDispatchHint(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setPathRiskLevel", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathRiskLevel(IsolateThread thread, long handle, CCharPointer name, int ordinal) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationSetPathRiskLevel(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathRiskLevel", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathRiskLevel(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationGetPathRiskLevel(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setPathRunsInBackground", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathRunsInBackground(IsolateThread thread, long handle, CCharPointer name, int value) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationSetPathRunsInBackground(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathRunsInBackground", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathRunsInBackground(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationGetPathRunsInBackground(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PathObject internalAgent binding (Cycle 71) ============
    //
    // 3 new exports. Bind / clear / check a Pipe or Pipeline handle
    // as the path's internal agent.

    @CEntryPoint(name = "TPipe_PumpStation_setPathInternalAgent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathInternalAgent(IsolateThread thread, long handle, CCharPointer name, long agentHandle) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationSetPathInternalAgent(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n,
                com.TTT.Native.TpipeHandleJvm.fromRaw(agentHandle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathInternalAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getPathInternalAgentHandle(IsolateThread thread, long handle, CCharPointer name) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try {
            byte[] n = name.isNull() ? new byte[0] : CTypeConversion.toJavaString(name).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationGetPathInternalAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_clearPathInternalAgent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_clearPathInternalAgent(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationClearPathInternalAgent(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_hasPathInternalAgent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_hasPathInternalAgent(IsolateThread thread, long handle, CCharPointer name) {
        try {
            String n = name.isNull() ? "" : CTypeConversion.toJavaString(name);
            return NativeBridge.INSTANCE.pumpStationHasPathInternalAgent(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setPathExecutionShape", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathExecutionShape(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetPathExecutionShape(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- maxConcurrentBackgroundAgents ---

    @CEntryPoint(name = "TPipe_PumpStation_getMaxConcurrentBackgroundAgents", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxConcurrentBackgroundAgents(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetMaxConcurrentBackgroundAgents(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setMaxConcurrentBackgroundAgents", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxConcurrentBackgroundAgents(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetMaxConcurrentBackgroundAgents(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- maxConcurrentForegroundAgents ---

    @CEntryPoint(name = "TPipe_PumpStation_getMaxConcurrentForegroundAgents", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxConcurrentForegroundAgents(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetMaxConcurrentForegroundAgents(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setMaxConcurrentForegroundAgents", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxConcurrentForegroundAgents(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetMaxConcurrentForegroundAgents(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- foregroundTurnInterval ---

    @CEntryPoint(name = "TPipe_PumpStation_getForegroundTurnInterval", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getForegroundTurnInterval(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetForegroundTurnInterval(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setForegroundTurnInterval", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setForegroundTurnInterval(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetForegroundTurnInterval(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- backgroundTurnInterval ---

    @CEntryPoint(name = "TPipe_PumpStation_getBackgroundTurnInterval", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getBackgroundTurnInterval(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetBackgroundTurnInterval(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setBackgroundTurnInterval", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setBackgroundTurnInterval(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetBackgroundTurnInterval(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- stopHarnessOnInvalidPathRequest ---

    @CEntryPoint(name = "TPipe_PumpStation_getStopHarnessOnInvalidPathRequest", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getStopHarnessOnInvalidPathRequest(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetStopHarnessOnInvalidPathRequest(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setStopHarnessOnInvalidPathRequest", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setStopHarnessOnInvalidPathRequest(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetStopHarnessOnInvalidPathRequest(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- requirePathSelectionRationale ---

    @CEntryPoint(name = "TPipe_PumpStation_getRequirePathSelectionRationale", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getRequirePathSelectionRationale(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetRequirePathSelectionRationale(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setRequirePathSelectionRationale", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setRequirePathSelectionRationale(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetRequirePathSelectionRationale(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- harnessIsReady ---

    @CEntryPoint(name = "TPipe_PumpStation_isHarnessReady", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_isHarnessReady(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationIsHarnessReady(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- safePruneEnabled ---

    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneEnabled(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetSafePruneEnabled(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneEnabled(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetSafePruneEnabled(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //--- safePruneSizeThreshold ---

    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneSizeThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneSizeThreshold(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pumpStationGetSafePruneSizeThreshold(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneSizeThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneSizeThreshold(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pumpStationSetSafePruneSizeThreshold(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= SafePrune strategy / policy / dryRun (Cycle 86) ============

    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneEnabledStrategies", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneEnabledStrategies(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetSafePruneEnabledStrategies(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneStrategies", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneStrategies(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetSafePruneStrategies(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneStrategyPoliciesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneStrategyPoliciesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetSafePruneStrategyPoliciesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneStrategyPolicy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneStrategyPolicy(IsolateThread thread, long handle, CCharPointer strategyName, CCharPointer policyJson, int hasPolicy) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] n = strategyName.isNull() ? new byte[0] : CTypeConversion.toJavaString(strategyName).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] p = policyJson.isNull() ? new byte[0] : CTypeConversion.toJavaString(policyJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetSafePruneStrategyPolicy(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, p, hasPolicy);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneStrategyPoliciesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneStrategyPoliciesJson(IsolateThread thread, long handle, CCharPointer policiesJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = policiesJson.isNull() ? new byte[0] : CTypeConversion.toJavaString(policiesJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetSafePruneStrategyPoliciesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneStrategyDryRunJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneStrategyDryRunJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetSafePruneStrategyDryRunJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneStrategyDryRun", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneStrategyDryRun(IsolateThread thread, long handle, CCharPointer strategyName, int dryRun) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] n = strategyName.isNull() ? new byte[0] : CTypeConversion.toJavaString(strategyName).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetSafePruneStrategyDryRun(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), n, dryRun);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneStrategyDryRunAll", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneStrategyDryRunAll(IsolateThread thread, long handle, int dryRun) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetSafePruneStrategyDryRunAll(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), dryRun); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= TPipeConfig (Cycle 15) ===========================================
    //
    // TPipeConfig is a Kotlin singleton (`object`), so the C ABI uses
    // static-method-style entry points that do not take a handle. The
    // string-setter functions accept a `const char*` (UTF-8) and copy
    // into a Java byte[]; the string-getter functions follow the standard
    // (buffer, bufferSize) out-param pattern.

    @CEntryPoint(name = "TPipe_TPipeConfig_setConfigDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_setConfigDir(IsolateThread thread, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.tpipeConfigSetConfigDir(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getConfigDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getConfigDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetConfigDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_setInstanceID", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_setInstanceID(IsolateThread thread, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.tpipeConfigSetInstanceID(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getInstanceID", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getInstanceID(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetInstanceID(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getTPipeConfigDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getTPipeConfigDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetTPipeConfigDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getMemoryDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getMemoryDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetMemoryDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getLorebookDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getLorebookDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetLorebookDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getTodoListDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getTodoListDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetTodoListDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getDebugDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getDebugDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetDebugDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getTraceDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getTraceDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetTraceDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getTodoDir", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getTodoDir(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetTodoDir(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_isRemoteMemoryEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_isRemoteMemoryEnabled(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.tpipeConfigIsRemoteMemoryEnabled();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_setRemoteMemoryEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_setRemoteMemoryEnabled(IsolateThread thread, int value) {
        try {
            return NativeBridge.INSTANCE.tpipeConfigSetRemoteMemoryEnabled(value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getRemoteMemoryUrl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getRemoteMemoryUrl(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetRemoteMemoryUrl(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_setRemoteMemoryUrl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_setRemoteMemoryUrl(IsolateThread thread, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.tpipeConfigSetRemoteMemoryUrl(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_getRemoteMemoryAuthToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_getRemoteMemoryAuthToken(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.tpipeConfigGetRemoteMemoryAuthToken(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_setRemoteMemoryAuthToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_setRemoteMemoryAuthToken(IsolateThread thread, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.tpipeConfigSetRemoteMemoryAuthToken(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_isUseRemoteMemoryGlobally", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_isUseRemoteMemoryGlobally(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.tpipeConfigIsUseRemoteMemoryGlobally();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_setUseRemoteMemoryGlobally", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_setUseRemoteMemoryGlobally(IsolateThread thread, int value) {
        try {
            return NativeBridge.INSTANCE.tpipeConfigSetUseRemoteMemoryGlobally(value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_isEnforceMemoryVersioning", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_isEnforceMemoryVersioning(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.tpipeConfigIsEnforceMemoryVersioning();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_setEnforceMemoryVersioning", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_setEnforceMemoryVersioning(IsolateThread thread, int value) {
        try {
            return NativeBridge.INSTANCE.tpipeConfigSetEnforceMemoryVersioning(value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_TPipeConfig_addRemoteAuth", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TPipeConfig_addRemoteAuth(IsolateThread thread, CCharPointer address, CCharPointer token) {
        try {
            String a = address.isNull() ? "" : CTypeConversion.toJavaString(address);
            String t = token.isNull() ? "" : CTypeConversion.toJavaString(token);
            byte[] aBytes = a.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] tBytes = t.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.tpipeConfigAddRemoteAuth(aBytes, tBytes);
        } catch (Throwable t2) {
            TpipeNative.INSTANCE.setLastError(t2);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= AuthRegistry (Cycle 74) ============
    //
    // 5 new exports. Direct access to the AuthRegistry backing store.

    @CEntryPoint(name = "TPipe_AuthRegistry_registerToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AuthRegistry_registerToken(IsolateThread thread, CCharPointer address, CCharPointer token) {
        try {
            String a = address.isNull() ? "" : CTypeConversion.toJavaString(address);
            String t = token.isNull() ? "" : CTypeConversion.toJavaString(token);
            return NativeBridge.INSTANCE.authRegistryRegisterToken(a, t);
        } catch (Throwable t2) {
            TpipeNative.INSTANCE.setLastError(t2);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_AuthRegistry_getToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AuthRegistry_getToken(IsolateThread thread, CCharPointer address, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String a = address.isNull() ? "" : CTypeConversion.toJavaString(address);
            int[] sizeHolder = new int[1];
            byte[] bytes = null;
            if (buffer.isNonNull()) {
                sizeHolder[0] = bufferSize.read();
                bytes = new byte[sizeHolder[0]];
            }
            int rc = NativeBridge.INSTANCE.authRegistryGetToken(a, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t2) {
            TpipeNative.INSTANCE.setLastError(t2);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_AuthRegistry_removeToken", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AuthRegistry_removeToken(IsolateThread thread, CCharPointer address) {
        try {
            String a = address.isNull() ? "" : CTypeConversion.toJavaString(address);
            return NativeBridge.INSTANCE.authRegistryRemoveToken(a);
        } catch (Throwable t2) {
            TpipeNative.INSTANCE.setLastError(t2);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_AuthRegistry_clear", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AuthRegistry_clear(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.authRegistryClear();
        } catch (Throwable t2) {
            TpipeNative.INSTANCE.setLastError(t2);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_AuthRegistry_size", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AuthRegistry_size(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.authRegistrySize();
        } catch (Throwable t2) {
            TpipeNative.INSTANCE.setLastError(t2);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_AuthRegistry_getAllAddressesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AuthRegistry_getAllAddressesJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.CORE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.authRegistryGetAllAddressesJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_AuthRegistry_getAllTokensJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_AuthRegistry_getAllTokensJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.CORE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.authRegistryGetAllTokensJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Junction workflowState field getters (Cycle 98) =================
    //
    // Cycle 98 adds 13 read-only accessors for the Junction's private workflowState data class.
    // The field is `private var workflowState: JunctionWorkflowState` on Junction.

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateCurrentCycle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateCurrentCycle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetWorkflowStateCurrentCycle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateMaxCycles", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateMaxCycles(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetWorkflowStateMaxCycles(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateCompleted", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateCompleted(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetWorkflowStateCompleted(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateHandoffOnly", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateHandoffOnly(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetWorkflowStateHandoffOnly(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateRepeatRequested", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateRepeatRequested(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetWorkflowStateRepeatRequested(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateVerificationPassed", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateVerificationPassed(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionGetWorkflowStateVerificationPassed(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStatePlanText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStatePlanText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStatePlanText(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateVoteText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateVoteText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStateVoteText(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateActText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateActText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStateActText(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateVerifyText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateVerifyText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStateVerifyText(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateAdjustText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateAdjustText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStateAdjustText(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateOutputText", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateOutputText(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStateOutputText(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getWorkflowStateRoundLogJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getWorkflowStateRoundLogJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetWorkflowStateRoundLogJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= StreamingCallbackManager (Cycle 15) =============================

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_StreamingCallbackManager_create(IsolateThread thread) {
        if (!TpipeAbiFeatures.CORE) return 0L;
        try {
            return NativeBridge.INSTANCE.createStreamingCallbackManager();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseStreamingCallbackManager(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_setExecutionMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_setExecutionMode(IsolateThread thread, long handle, int ordinal) {
        try {
            return NativeBridge.INSTANCE.streamingCallbackManagerSetExecutionMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_getExecutionMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_getExecutionMode(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.streamingCallbackManagerGetExecutionMode(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_callbackCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_callbackCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.streamingCallbackManagerCallbackCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_completeCallbackCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_completeCallbackCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.streamingCallbackManagerCompleteCallbackCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_hasCallbacks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_hasCallbacks(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.streamingCallbackManagerHasCallbacks(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_clearCallbacks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_clearCallbacks(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.streamingCallbackManagerClearCallbacks(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_StreamingCallbackManager_clearCompleteCallbacks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_StreamingCallbackManager_clearCompleteCallbacks(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.streamingCallbackManagerClearCompleteCallbacks(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_obtainStreamingCallbackManager", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_obtainStreamingCallbackManager(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeObtainStreamingCallbackManager(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    //============================================= P2PRegistry (Cycle 16) ============================================

    @CEntryPoint(name = "TPipe_P2PRegistry_listClientAgentCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_listClientAgentCount(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryListClientAgentCount();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_getClientAgentNameAt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_getClientAgentNameAt(IsolateThread thread, int index, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pRegistryGetClientAgentNameAt(index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_getClientAgentJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_getClientAgentJson(IsolateThread thread, CCharPointer agentName, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String name = agentName.isNull() ? "" : CTypeConversion.toJavaString(agentName);
            byte[] nameBytes = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pRegistryGetClientAgentJson(nameBytes, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_loadAgentsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_loadAgentsJson(IsolateThread thread, CCharPointer agentsJson) {
        try {
            String s = agentsJson.isNull() ? "" : CTypeConversion.toJavaString(agentsJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRegistryLoadAgentsJson(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_removeClientAgent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_removeClientAgent(IsolateThread thread, CCharPointer agentName) {
        try {
            String s = agentName.isNull() ? "" : CTypeConversion.toJavaString(agentName);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRegistryRemoveClientAgent(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_clearClientAgents", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_clearClientAgents(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryClearClientAgents();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_clearGlobalAuthMechanism", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_clearGlobalAuthMechanism(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryClearGlobalAuthMechanism();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= P2PRegistry trusted-registry refresh (Cycle 76) ============
    //
    // 3 new exports. Controls the background job that periodically
    // pulls agent listings from trusted hosted registries.

    @CEntryPoint(name = "TPipe_P2PRegistry_startTrustedRegistryAutoRefresh", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_startTrustedRegistryAutoRefresh(IsolateThread thread, long intervalMs) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryStartTrustedRegistryAutoRefresh(intervalMs);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_stopTrustedRegistryAutoRefresh", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_stopTrustedRegistryAutoRefresh(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryStopTrustedRegistryAutoRefresh();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_isTrustedRegistryAutoRefreshRunning", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_isTrustedRegistryAutoRefreshRunning(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryIsTrustedRegistryAutoRefreshRunning();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_executeP2pRequestJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_executeP2pRequestJson(IsolateThread thread, CCharPointer requestJson, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String s = requestJson.isNull() ? "" : CTypeConversion.toJavaString(requestJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pRegistryExecuteP2pRequestJson(bytes, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_getTrustedRegistrySourceCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_getTrustedRegistrySourceCount(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryGetTrustedRegistrySourceCount();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PRegistry_clearTrustedRegistryImportState", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRegistry_clearTrustedRegistryImportState(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pRegistryClearTrustedRegistryImportState();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= P2PStdioHost (Cycle 16) =========================================

    @CEntryPoint(name = "TPipe_P2PStdioHost_runOnce", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PStdioHost_runOnce(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pStdioHostRunOnce();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PStdioHost_runLoop", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PStdioHost_runLoop(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.p2pStdioHostRunLoop();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= P2PHostedRegistry (Cycle 16) ====================================

    @CEntryPoint(name = "TPipe_P2PHostedRegistry_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_P2PHostedRegistry_create(IsolateThread thread, CCharPointer registryName, CCharPointer transportAddress) {
        try {
            String n = registryName.isNull() ? "" : CTypeConversion.toJavaString(registryName);
            String a = transportAddress.isNull() ? "" : CTypeConversion.toJavaString(transportAddress);
            byte[] nBytes = n.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] aBytes = a.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.createP2PHostedRegistry(nBytes, aBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_P2PHostedRegistry_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistry_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releaseP2PHostedRegistry(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PHostedRegistry_getListingCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistry_getListingCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.p2pHostedRegistryGetListingCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_P2PHostedRegistry_listListingsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PHostedRegistry_listListingsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pHostedRegistryListListingsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PcpRegistry (Cycle 17) ==========================================

    @CEntryPoint(name = "TPipe_PcpRegistry_getGlobalContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_getGlobalContextJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpRegistryGetGlobalContextJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_setGlobalContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_setGlobalContextJson(IsolateThread thread, CCharPointer contextJson) {
        try {
            String s = contextJson.isNull() ? "" : CTypeConversion.toJavaString(contextJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pcpRegistrySetGlobalContextJson(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_clearGlobalContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_clearGlobalContext(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pcpRegistryClearGlobalContext();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PcpContext option accessors (Cycle 69) ============
    //
    // 11 new exports. Adds per-list add / count / get / clear for the
    // 3 option lists in the global PcpContext (stdio, tpipe, http).

    @CEntryPoint(name = "TPipe_PcpRegistry_addStdioOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_addStdioOptionJson(IsolateThread thread, CCharPointer optionJson) {
        try {
            String s = optionJson.isNull() ? "" : CTypeConversion.toJavaString(optionJson);
            return NativeBridge.INSTANCE.pcpRegistryAddStdioOptionJson(s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_addTPipeOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_addTPipeOptionJson(IsolateThread thread, CCharPointer optionJson) {
        try {
            String s = optionJson.isNull() ? "" : CTypeConversion.toJavaString(optionJson);
            return NativeBridge.INSTANCE.pcpRegistryAddTPipeOptionJson(s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_addHttpOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_addHttpOptionJson(IsolateThread thread, CCharPointer optionJson) {
        try {
            String s = optionJson.isNull() ? "" : CTypeConversion.toJavaString(optionJson);
            return NativeBridge.INSTANCE.pcpRegistryAddHttpOptionJson(s);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_getStdioOptionCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_getStdioOptionCount(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pcpRegistryGetStdioOptionCount();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_getTPipeOptionCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_getTPipeOptionCount(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pcpRegistryGetTPipeOptionCount();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_getHttpOptionCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_getHttpOptionCount(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pcpRegistryGetHttpOptionCount();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_getStdioOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_getStdioOptionJson(IsolateThread thread, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pcpRegistryGetStdioOptionJson(index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_getTPipeOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_getTPipeOptionJson(IsolateThread thread, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pcpRegistryGetTPipeOptionJson(index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_getHttpOptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_getHttpOptionJson(IsolateThread thread, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;

        try {
        int[] sizeHolder = new int[1];
        byte[] bytes = null;
        if (buffer.isNonNull()) {
            sizeHolder[0] = bufferSize.read();
            bytes = new byte[sizeHolder[0]];
        }
            int rc = NativeBridge.INSTANCE.pcpRegistryGetHttpOptionJson(index, bytes, sizeHolder);
            if (rc == ErrorCode.OK && bytes != null) {
                copyBytesToCBuffer(bytes, sizeHolder[0], buffer);
            }
            if (bufferSize.isNonNull()) bufferSize.write(sizeHolder[0]);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_clearStdioOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_clearStdioOptions(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pcpRegistryClearStdioOptions();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_clearTPipeOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_clearTPipeOptions(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pcpRegistryClearTPipeOptions();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_clearHttpOptions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_clearHttpOptions(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pcpRegistryClearHttpOptions();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_executeRequestJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_executeRequestJson(IsolateThread thread, CCharPointer requestJson, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String s = requestJson.isNull() ? "" : CTypeConversion.toJavaString(requestJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpRegistryExecuteRequestJson(bytes, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpRegistry_executeRequestsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpRegistry_executeRequestsJson(IsolateThread thread, CCharPointer requestsJson, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String s = requestsJson.isNull() ? "" : CTypeConversion.toJavaString(requestsJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pcpRegistryExecuteRequestsJson(bytes, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PcpThreadPool (Cycle 17) =====================================

    @CEntryPoint(name = "TPipe_PcpThreadPool_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PcpThreadPool_create(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.createPcpThreadPool();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return 0L;
        }
    }

    @CEntryPoint(name = "TPipe_PcpThreadPool_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpThreadPool_release(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.releasePcpThreadPool(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PcpThreadPool_getMaxConcurrency", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PcpThreadPool_getMaxConcurrency(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pcpThreadPoolGetMaxConcurrency(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PipeTracer (Cycle 18) ==========================================

    @CEntryPoint(name = "TPipe_PipeTracer_enable", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_enable(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pipeTracerEnable();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_disable", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_disable(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pipeTracerDisable();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_isEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_isEnabled(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pipeTracerIsEnabled();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_setMaxHistory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_setMaxHistory(IsolateThread thread, int max) {
        try {
            return NativeBridge.INSTANCE.pipeTracerSetMaxHistory(max);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_getMaxHistory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_getMaxHistory(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pipeTracerGetMaxHistory();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_startTrace", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_startTrace(IsolateThread thread, CCharPointer pipelineId) {
        try {
            String s = pipelineId.isNull() ? "" : CTypeConversion.toJavaString(pipelineId);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeTracerStartTrace(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_clearTrace", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_clearTrace(IsolateThread thread, CCharPointer pipelineId) {
        try {
            String s = pipelineId.isNull() ? "" : CTypeConversion.toJavaString(pipelineId);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeTracerClearTrace(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_clearAllTraces", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_clearAllTraces(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.pipeTracerClearAllTraces();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PipeTracer addEvent + replaceTrace (Cycle 77) ============
    //
    // 2 new exports. Lets the C side append a single trace event or
    // replace the whole event list for a pipeline.

    @CEntryPoint(name = "TPipe_PipeTracer_addEventJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_addEventJson(IsolateThread thread, CCharPointer pipelineId, CCharPointer eventJson) {
        try {
            String id = pipelineId.isNull() ? "" : CTypeConversion.toJavaString(pipelineId);
            String json = eventJson.isNull() ? "" : CTypeConversion.toJavaString(eventJson);
            byte[] idBytes = id.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] jsonBytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeTracerAddEventJson(idBytes, jsonBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_replaceTraceJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_replaceTraceJson(IsolateThread thread, CCharPointer pipelineId, CCharPointer eventsJson) {
        try {
            String id = pipelineId.isNull() ? "" : CTypeConversion.toJavaString(pipelineId);
            String json = eventsJson.isNull() ? "" : CTypeConversion.toJavaString(eventsJson);
            byte[] idBytes = id.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] jsonBytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeTracerReplaceTraceJson(idBytes, jsonBytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_getTraceEventCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_getTraceEventCount(IsolateThread thread, CCharPointer pipelineId) {
        try {
            String s = pipelineId.isNull() ? "" : CTypeConversion.toJavaString(pipelineId);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeTracerGetTraceEventCount(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_getTraceEventJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_getTraceEventJson(IsolateThread thread, CCharPointer pipelineId, int index, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            String s = pipelineId.isNull() ? "" : CTypeConversion.toJavaString(pipelineId);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeTracerGetTraceEventJson(bytes, index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTracer_getAllTracesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTracer_getAllTracesJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeTracerGetAllTracesJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= RemoteTraceConfig (Cycle 18) ====================================

    @CEntryPoint(name = "TPipe_RemoteTraceConfig_getRemoteServerUrl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_RemoteTraceConfig_getRemoteServerUrl(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.remoteTraceConfigGetRemoteServerUrl(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_RemoteTraceConfig_setRemoteServerUrl", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_RemoteTraceConfig_setRemoteServerUrl(IsolateThread thread, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.remoteTraceConfigSetRemoteServerUrl(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_RemoteTraceConfig_getAuthHeader", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_RemoteTraceConfig_getAuthHeader(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.remoteTraceConfigGetAuthHeader(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_RemoteTraceConfig_setAuthHeader", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_RemoteTraceConfig_setAuthHeader(IsolateThread thread, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.remoteTraceConfigSetAuthHeader(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_RemoteTraceConfig_isDispatchAutomatically", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_RemoteTraceConfig_isDispatchAutomatically(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.remoteTraceConfigIsDispatchAutomatically();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_RemoteTraceConfig_setDispatchAutomatically", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_RemoteTraceConfig_setDispatchAutomatically(IsolateThread thread, int value) {
        try {
            return NativeBridge.INSTANCE.remoteTraceConfigSetDispatchAutomatically(value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Stall detector (Cycle 19) ======================================

    @CEntryPoint(name = "TPipe_Pipe_getEnableStallDetector", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getEnableStallDetector(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetEnableStallDetector(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setEnableStallDetector", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setEnableStallDetector(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetEnableStallDetector(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getStallDetectorConfigJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getStallDetectorConfigJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetStallDetectorConfigJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setStallDetectorConfigJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setStallDetectorConfigJson(IsolateThread thread, long handle, CCharPointer configJson) {
        try {
            String s = configJson.isNull() ? "" : CTypeConversion.toJavaString(configJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetStallDetectorConfigJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Stall detector per-field (Cycle 72) ============
    //
    // 10 new exports. Per-field setters/getters for the 5 fields of
    // StreamingStallConfig: windowSize, stddevMultiplier, stallMinSilenceMs,
    // maxStallRetries, warmupTokenCount.

    @CEntryPoint(name = "TPipe_Pipe_getStallWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getStallWindowSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetStallWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setStallWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setStallWindowSize(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetStallWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getStallStddevMultiplier", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_Pipe_getStallStddevMultiplier(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetStallStddevMultiplier(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return (double) ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setStallStddevMultiplier", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setStallStddevMultiplier(IsolateThread thread, long handle, double value) {
        try {
            return NativeBridge.INSTANCE.pipeSetStallStddevMultiplier(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getStallMinSilenceMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_getStallMinSilenceMs(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetStallMinSilenceMs(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return (long) ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setStallMinSilenceMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setStallMinSilenceMs(IsolateThread thread, long handle, long value) {
        try {
            return NativeBridge.INSTANCE.pipeSetStallMinSilenceMs(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getStallMaxRetries", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getStallMaxRetries(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetStallMaxRetries(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setStallMaxRetries", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setStallMaxRetries(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetStallMaxRetries(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getStallWarmupTokenCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getStallWarmupTokenCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetStallWarmupTokenCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setStallWarmupTokenCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setStallWarmupTokenCount(IsolateThread thread, long handle, int value) {
        try {
            return NativeBridge.INSTANCE.pipeSetStallWarmupTokenCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Pipe getters (Cycle 21) =======================================

    @CEntryPoint(name = "TPipe_Pipe_getModelName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getModelName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetModelName(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setModelName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setModelName(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetModelName(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getProvider", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getProvider(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetProvider(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_hasContextOverflowProtectionConfigured", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_hasContextOverflowProtectionConfigured(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeHasContextOverflowProtectionConfigured(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getMiddlePrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getMiddlePrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetMiddlePrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setMiddlePrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setMiddlePrompt(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetMiddlePrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getFooterPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getFooterPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetFooterPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setFooterPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setFooterPrompt(IsolateThread thread, long handle, CCharPointer value) {
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetFooterPrompt(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getContextWindowSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getContextWindowSize(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeGetContextWindowSize(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= P2PInterface on Pipe (Cycle 22) =============================

    @CEntryPoint(name = "TPipe_Pipe_getP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer descriptionJson) {
        try {
            String s = descriptionJson.isNull() ? "" : CTypeConversion.toJavaString(descriptionJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getP2pTransportJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setP2pTransportJson(IsolateThread thread, long handle, CCharPointer transportJson) {
        try {
            String s = transportJson.isNull() ? "" : CTypeConversion.toJavaString(transportJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer requirementsJson) {
        try {
            String s = requirementsJson.isNull() ? "" : CTypeConversion.toJavaString(requirementsJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_getLastErrorMessage", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getLastErrorMessage(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetLastErrorMessage(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Per-handle P2PInterface (Cycle 25) =============================

    @CEntryPoint(name = "TPipe_Manifold_getP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer descriptionJson) {
        try {
            String s = descriptionJson.isNull() ? "" : CTypeConversion.toJavaString(descriptionJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getP2pTransportJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setP2pTransportJson(IsolateThread thread, long handle, CCharPointer transportJson) {
        try {
            String s = transportJson.isNull() ? "" : CTypeConversion.toJavaString(transportJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_getP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Manifold_setP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer requirementsJson) {
        try {
            String s = requirementsJson.isNull() ? "" : CTypeConversion.toJavaString(requirementsJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_getP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer descriptionJson) {
        try {
            String s = descriptionJson.isNull() ? "" : CTypeConversion.toJavaString(descriptionJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_getP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getP2pTransportJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setP2pTransportJson(IsolateThread thread, long handle, CCharPointer transportJson) {
        try {
            String s = transportJson.isNull() ? "" : CTypeConversion.toJavaString(transportJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_getP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Junction_setP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer requirementsJson) {
        try {
            String s = requirementsJson.isNull() ? "" : CTypeConversion.toJavaString(requirementsJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer descriptionJson) {
        try {
            String s = descriptionJson.isNull() ? "" : CTypeConversion.toJavaString(descriptionJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridSetP2pDescriptionJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getP2pTransportJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setP2pTransportJson(IsolateThread thread, long handle, CCharPointer transportJson) {
        try {
            String s = transportJson.isNull() ? "" : CTypeConversion.toJavaString(transportJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridSetP2pTransportJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_setP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer requirementsJson) {
        try {
            String s = requirementsJson.isNull() ? "" : CTypeConversion.toJavaString(requirementsJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridSetP2pRequirementsJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= PipeTimeoutManager (Cycle 26) ===================================

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_startTracking", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_startTracking(IsolateThread thread, long handle, long timeoutMs) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerStartTracking(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), timeoutMs);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_stopTracking", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_stopTracking(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerStopTracking(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_isTimeout", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_isTimeout(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerIsTimeout(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_clearTimeout", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_clearTimeout(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerClearTimeout(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_getRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_getRetryCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerGetRetryCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_incrementRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_incrementRetryCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerIncrementRetryCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_clearRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_clearRetryCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerClearRetryCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_getStallRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_getStallRetryCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerGetStallRetryCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_incrementStallRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_incrementStallRetryCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerIncrementStallRetryCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_PipeTimeoutManager_clearStallRetryCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PipeTimeoutManager_clearStallRetryCount(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeTimeoutManagerClearStallRetryCount(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Pipe killSwitch (Cycle 26) =====================================

    @CEntryPoint(name = "TPipe_Pipe_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer killSwitchJson) {
        try {
            String s = killSwitchJson.isNull() ? "" : CTypeConversion.toJavaString(killSwitchJson);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_Pipe_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_clearKillSwitch(IsolateThread thread, long handle) {
        try {
            return NativeBridge.INSTANCE.pipeClearKillSwitch(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Pipe runtime state (Cycle 28) ===================================

    @CEntryPoint(name = "TPipe_Pipe_getInputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getInputTokens(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetInputTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getOutputTokens(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetOutputTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getTotalInputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getTotalInputTokens(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetTotalInputTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getTotalOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getTotalOutputTokens(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetTotalOutputTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getChildPipeTokensJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getChildPipeTokensJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetChildPipeTokensJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getContentCopyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getContentCopyJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetContentCopyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getCachedInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getCachedInput(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetCachedInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getUsageBreakdown", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getUsageBreakdown(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetUsageBreakdown(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_calculateAvailableContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_calculateAvailableContext(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeCalculateAvailableContext(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_isReasoningPipe", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_isReasoningPipe(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeIsReasoningPipe(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getContextWindowHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_getContextWindowHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetContextWindowHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getMiniBankHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_getMiniBankHandle(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetMiniBankHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getParentPipe", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_getParentPipe(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetParentPipe(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getPipeRoleOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getPipeRoleOrdinal(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetPipeRoleOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setPipeRoleOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setPipeRoleOrdinal(IsolateThread thread, long handle, int ordinal) {
        try { return NativeBridge.INSTANCE.pipeSetPipeRoleOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getPipeTimeout", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_Pipe_getPipeTimeout(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetPipeTimeout(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setPipeTimeout", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setPipeTimeout(IsolateThread thread, long handle, long valueMs) {
        try { return NativeBridge.INSTANCE.pipeSetPipeTimeout(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), valueMs); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getEnablePipeTimeout", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getEnablePipeTimeout(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetEnablePipeTimeout(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setEnablePipeTimeout", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setEnablePipeTimeout(IsolateThread thread, long handle, int enabled) {
        try { return NativeBridge.INSTANCE.pipeSetEnablePipeTimeout(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), enabled); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getApplyTimeoutRecursively", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getApplyTimeoutRecursively(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetApplyTimeoutRecursively(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setApplyTimeoutRecursively", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setApplyTimeoutRecursively(IsolateThread thread, long handle, int enabled) {
        try { return NativeBridge.INSTANCE.pipeSetApplyTimeoutRecursively(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), enabled); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setStreamingEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setStreamingEnabled(IsolateThread thread, long handle, int enabled) {
        try { return NativeBridge.INSTANCE.pipeSetStreamingEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), enabled); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setDisabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setDisabled(IsolateThread thread, long handle, int disabled) {
        try { return NativeBridge.INSTANCE.pipeSetDisabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), disabled); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_isDisabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_isDisabled(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeIsDisabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setConverseRole", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setConverseRole(IsolateThread thread, long handle, int ordinal) {
        try { return NativeBridge.INSTANCE.pipeSetConverseRole(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getConverseRole", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getConverseRole(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetConverseRole(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setPromptMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setPromptMode(IsolateThread thread, long handle, int ordinal) {
        try { return NativeBridge.INSTANCE.pipeSetPromptMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getPromptMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getPromptMode(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeGetPromptMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_copySystemPromptToUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_copySystemPromptToUserPrompt(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeCopySystemPromptToUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_enableSemanticCompression", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_enableSemanticCompression(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeEnableSemanticCompression(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_enableSemanticDecompression", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_enableSemanticDecompression(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeEnableSemanticDecompression(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_applySystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_applySystemPrompt(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeApplySystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_addChildUsage", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_addChildUsage(IsolateThread thread, long handle, CCharPointer pipeName, int inputTokens, int outputTokens) {
        try {
            String n = pipeName.isNull() ? "" : CTypeConversion.toJavaString(pipeName);
            byte[] nBytes = n.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeAddChildUsage(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), nBytes, inputTokens, outputTokens);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_recalculateTotals", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_recalculateTotals(IsolateThread thread, long handle) {
        try { return NativeBridge.INSTANCE.pipeRecalculateTotals(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe prompt settings (Cycle 36) ===================================

    private static int pipeGetSetIntImpl(String bridgeMethod, long handle, int value, boolean isGet) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            var h = com.TTT.Native.TpipeHandleJvm.fromRaw(handle);
            return (Integer) NativeBridge.INSTANCE.getClass()
                .getMethod(bridgeMethod, com.TTT.Native.TpipeHandleJvm.class, int.class)
                .invoke(NativeBridge.INSTANCE, h, value);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getUserPromptSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getUserPromptSize(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetUserPromptSize(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setUserPromptSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setUserPromptSize(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetUserPromptSize(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getMaxTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getMaxTokens(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetMaxTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setMaxTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setMaxTokens(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetMaxTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getReasoningBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getReasoningBudget(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetReasoningBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setReasoningBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setReasoningBudget(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetReasoningBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getSubtractReasoningFromInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getSubtractReasoningFromInput(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetSubtractReasoningFromInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setSubtractReasoningFromInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setSubtractReasoningFromInput(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetSubtractReasoningFromInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getAllowUserPromptTruncation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getAllowUserPromptTruncation(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetAllowUserPromptTruncation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setAllowUserPromptTruncation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setAllowUserPromptTruncation(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetAllowUserPromptTruncation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getPreserveJsonInUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getPreserveJsonInUserPrompt(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetPreserveJsonInUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setPreserveJsonInUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setPreserveJsonInUserPrompt(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetPreserveJsonInUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getCompressUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getCompressUserPrompt(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetCompressUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setCompressUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setCompressUserPrompt(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetCompressUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getTruncateContextWindowAsString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getTruncateContextWindowAsString(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetTruncateContextWindowAsString(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setTruncateContextWindowAsString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setTruncateContextWindowAsString(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetTruncateContextWindowAsString(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getPreserveTextMatches", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getPreserveTextMatches(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetPreserveTextMatches(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setPreserveTextMatches", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setPreserveTextMatches(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetPreserveTextMatches(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getReserveEmptyPageBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getReserveEmptyPageBudget(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetReserveEmptyPageBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setReserveEmptyPageBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setReserveEmptyPageBudget(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetReserveEmptyPageBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getTruncationMethodOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getTruncationMethodOrdinal(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetTruncationMethodOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setTruncationMethodOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setTruncationMethodOrdinal(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetTruncationMethodOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_getPageWeightsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getPageWeightsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetPageWeightsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setPageWeightsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setPageWeightsJson(IsolateThread thread, long handle, CCharPointer weightsJson) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (weightsJson.isNull()) return ErrorCode.INVALID_ARGUMENT;
            String j = CTypeConversion.toJavaString(weightsJson);
            byte[] jBytes = j.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetPageWeightsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), jBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipe scalar fields (Cycle 79) ====================================
    //
    // Cycle 79 closes the remaining simple scalar fields on Pipe (timeout
    // strategy, retry attempts, todo/snapshot/cache flags, current-pipeline
    // id, todo page key/instructions, json input/output, plus three Pipe
    // query/action helpers and the last-error JSON serialization).
    //
    // 24 new C entry points.

    @CEntryPoint(name = "TPipe_Pipe_getTimeoutStrategyOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getTimeoutStrategyOrdinal(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetTimeoutStrategyOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setTimeoutStrategyOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setTimeoutStrategyOrdinal(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetTimeoutStrategyOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getMaxRetryAttempts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getMaxRetryAttempts(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetMaxRetryAttempts(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setMaxRetryAttempts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setMaxRetryAttempts(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetMaxRetryAttempts(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getSaveSnapshot", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getSaveSnapshot(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetSaveSnapshot(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setSaveSnapshot", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setSaveSnapshot(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetSaveSnapshot(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getCacheInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getCacheInput(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetCacheInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setCacheInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setCacheInput(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetCacheInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getInjectTodoList", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getInjectTodoList(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeGetInjectTodoList(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setInjectTodoList", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setInjectTodoList(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetInjectTodoList(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getCurrentPipelineId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getCurrentPipelineId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetCurrentPipelineId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setCurrentPipelineId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setCurrentPipelineId(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetCurrentPipelineId(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getTodoPageKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getTodoPageKey(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetTodoPageKey(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setTodoPageKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setTodoPageKey(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (value.isNull()) return ErrorCode.INVALID_ARGUMENT;
            byte[] v = CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetTodoPageKey(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getTodoListInstructions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getTodoListInstructions(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetTodoListInstructions(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setTodoListInstructions", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setTodoListInstructions(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (value.isNull()) return ErrorCode.INVALID_ARGUMENT;
            byte[] v = CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetTodoListInstructions(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getJsonInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getJsonInput(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetJsonInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setJsonInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setJsonInput(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (value.isNull()) return ErrorCode.INVALID_ARGUMENT;
            byte[] v = CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetJsonInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getJsonOutput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getJsonOutput(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetJsonOutput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_setJsonOutput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setJsonOutput(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (value.isNull()) return ErrorCode.INVALID_ARGUMENT;
            byte[] v = CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeSetJsonOutput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_forceCacheInputJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_forceCacheInputJson(IsolateThread thread, long handle, CCharPointer contentJson) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try {
            if (contentJson.isNull()) return ErrorCode.INVALID_ARGUMENT;
            String j = CTypeConversion.toJavaString(contentJson);
            byte[] jBytes = j.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipeForceCacheInputJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), jBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_forceSaveSnapshot", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_forceSaveSnapshot(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeForceSaveSnapshot(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_cacheInputNow", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_cacheInputNow(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeCacheInputNow(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_hasError", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_hasError(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeHasError(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_clearLastError", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_clearLastError(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeClearLastError(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getLastErrorJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getLastErrorJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetLastErrorJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Pipe_getPipeMetadataJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_getPipeMetadataJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipeGetPipeMetadataJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= ContextLock (Cycle 20) ==========================================

    @CEntryPoint(name = "TPipe_ContextLock_addLock", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_addLock(IsolateThread thread, CCharPointer key, CCharPointer pageKeys, int isPageKey) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String p = pageKeys.isNull() ? "" : CTypeConversion.toJavaString(pageKeys);
            byte[] kBytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] pBytes = p.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextLockAddLock(kBytes, pBytes, isPageKey);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_removeLock", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_removeLock(IsolateThread thread, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] bytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextLockRemoveLock(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_isKeyLocked", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_isKeyLocked(IsolateThread thread, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] bytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextLockIsKeyLocked(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_isPageLocked", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_isPageLocked(IsolateThread thread, CCharPointer pageKey) {
        try {
            String p = pageKey.isNull() ? "" : CTypeConversion.toJavaString(pageKey);
            byte[] bytes = p.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextLockIsPageLocked(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_getLockKeyCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_getLockKeyCount(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.contextLockGetLockKeyCount();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_getLockKeyAt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_getLockKeyAt(IsolateThread thread, int index, CCharPointer buffer, CIntPointer bufferSize) {
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextLockGetLockKeyAt(index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_clearAllLocks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_clearAllLocks(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.contextLockClearAllLocks();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_enableRemoteLocking", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_enableRemoteLocking(IsolateThread thread, int enabled) {
        try {
            return NativeBridge.INSTANCE.contextLockEnableRemoteLocking(enabled);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextLock_isRemoteLockingEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_isRemoteLockingEnabled(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.contextLockIsRemoteLockingEnabled();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= ContextBank (Cycle 20) =========================================

    @CEntryPoint(name = "TPipe_ContextBank_evictFromMemory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_evictFromMemory(IsolateThread thread, CCharPointer key) {
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] bytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextBankEvictFromMemory(bytes);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_evictAllFromMemory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_evictAllFromMemory(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.contextBankEvictAllFromMemory();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_clearCache", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_clearCache(IsolateThread thread) {
        try {
            return NativeBridge.INSTANCE.contextBankClearCache();
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= ContextBank CRUD (Cycle 34) =====================================

    @CEntryPoint(name = "TPipe_ContextBank_emplaceJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_emplaceJson(IsolateThread thread, CCharPointer key, CCharPointer contextJson, int persistToDisk, int skipRemote) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String j = contextJson.isNull() ? "" : CTypeConversion.toJavaString(contextJson);
            return NativeBridge.INSTANCE.contextBankEmplaceJson(
                k.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                j.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                persistToDisk, skipRemote);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_deleteKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_deleteKey(IsolateThread thread, CCharPointer key, int skipRemote) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextBankDeleteKey(
                k.getBytes(java.nio.charset.StandardCharsets.UTF_8), skipRemote);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getContextJson(IsolateThread thread, CCharPointer key, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] kBytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextBankGetContextJson(kBytes, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_contextWindowExists", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_contextWindowExists(IsolateThread thread, CCharPointer key) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextBankContextWindowExists(
                k.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getPageKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getPageKeysJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextBankGetPageKeysJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getTodoListKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getTodoListKeysJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextBankGetTodoListKeysJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_setStorageMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_setStorageMode(IsolateThread thread, CCharPointer key, int ordinal) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextBankSetStorageMode(
                k.getBytes(java.nio.charset.StandardCharsets.UTF_8), ordinal);
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getStorageMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getStorageMode(IsolateThread thread, CCharPointer key) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            return NativeBridge.INSTANCE.contextBankGetStorageMode(
                k.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_clearBankedContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_clearBankedContext(IsolateThread thread) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contextBankClearBankedContext(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_updateBankedContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_updateBankedContext(IsolateThread thread, CCharPointer contextJson) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String j = contextJson.isNull() ? "" : CTypeConversion.toJavaString(contextJson);
            return NativeBridge.INSTANCE.contextBankUpdateBankedContext(
                j.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getBankedContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getBankedContextJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextBankGetBankedContextJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) {
            TpipeNative.INSTANCE.setLastError(t);
            return ErrorCode.UNKNOWN;
        }
    }

    //============================================= Helpers =====================================================================

    /**
     * Copy a Java byte array (with a known filled length) into a GraalVM CCharPointer
     * buffer. Used by all string-out parameters.
     */
    private static void copyBytesToCBuffer(byte[] src, int filledLength, CCharPointer dst) {
        for (int i = 0; i < filledLength; i++) {
            dst.write(i, src[i]);
        }
    }

    /**
     * Minimal options parser. The host can pass a JSON string or null. For cycle 1,
     * we accept null and a hand-rolled subset:
     *   {"processName":"foo","maxHandles":1234}
     * Anything beyond that is silently ignored. Cycle 2 brings in a real JSON parser.
     */
    private static TpipeInitOptions parseOptions(CCharPointer optionsJson) {
        if (optionsJson.isNull()) {
            return null;
        }
        String json = CTypeConversion.toJavaString(optionsJson);
        if (json == null || json.isEmpty()) {
            return null;
        }
        String processName = "TPipe";
        long maxHandles = 65536L;
        try {
            int i = json.indexOf("\"processName\"");
            if (i >= 0) {
                int colon = json.indexOf(':', i);
                int q1 = json.indexOf('"', colon + 1);
                int q2 = json.indexOf('"', q1 + 1);
                if (q1 > 0 && q2 > q1) {
                    processName = json.substring(q1 + 1, q2);
                }
            }
            int j = json.indexOf("\"maxHandles\"");
            if (j >= 0) {
                int colon = json.indexOf(':', j);
                int end = colon + 1;
                while (end < json.length() && (Character.isWhitespace(json.charAt(end)) || json.charAt(end) == '-')) end++;
                int start = end;
                while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) end++;
                maxHandles = Long.parseLong(json.substring(start, end));
            }
        } catch (Throwable ignored) {
            // Fall through with defaults
        }
        return new TpipeInitOptions(
            1,
            processName,
            false,
            false,
            maxHandles,
            16L * 1024L * 1024L
        );
    }

    /**
     * Allocate a Java byte[] of the requested size when the C buffer is non-null.
     * When the C buffer is null (size-query call), the returned array is also null
     * and the size holder is left at zero — the bridge will write the required
     * size into it and the caller skips the copy-back step.
     */
    private static byte[] readOutBuf(CCharPointer buffer, int capacity) {
        if (buffer.isNull()) {
            return null;
        }
        return new byte[capacity];
    }

    /**
     * After the bridge returns, copy the filled length of the Java byte array
     * into the CCharPointer (if it was non-null) and update the size out-parameter
     * to the required size.
     */
    private static void writeOutResult(byte[] outBuf, int[] sizeHolder, CCharPointer buffer, CIntPointer bufferSize) {
        bufferSize.write(sizeHolder[0]);
        // Defensive: only copy if the caller's buffer can actually hold the data.
        // copyStringOut() sets sizeHolder[0] to the required size BEFORE checking
        // buffer capacity, so when it returns -4 (buffer too small) sizeHolder[0]
        // is the required size and outBuf is the (too-small) caller buffer.
        // Without this guard, copyBytesToCBuffer reads past outBuf's end.
        if (outBuf != null && buffer.isNonNull() && sizeHolder[0] > 0 && outBuf.length >= sizeHolder[0]) {
            copyBytesToCBuffer(outBuf, sizeHolder[0], buffer);
        }
    }

    //============================================= DistributionGrid setters (Cycle 46) ===================

    @CEntryPoint(name = "TPipe_DistributionGrid_setMaxHops", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setMaxHops(IsolateThread thread, long handle, int max) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.distributionGridSetMaxHops(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), max); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_setRpcTimeout", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRpcTimeout(IsolateThread thread, long handle, long millis) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.distributionGridSetRpcTimeout(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), millis); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_setMaxSessionDuration", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setMaxSessionDuration(IsolateThread thread, long handle, int seconds) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.distributionGridSetMaxSessionDuration(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), seconds); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_setRoutingPolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setRoutingPolicyJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridSetRoutingPolicyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_setMemoryPolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setMemoryPolicyJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridSetMemoryPolicyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= TraceReport/FailureAnalysis/TraceId (Cycle 47) =====
    //
    // 19 new exports: getTraceReport on 7 containers, getFailureAnalysis
    // on 5 containers (Connector and MultiConnector do not have it),
    // getTraceId on 7 containers (PumpStation already had one). All
    // three calls return string-shaped data and follow the
    // buffer + bufferSize out-param protocol.

    @CEntryPoint(name = "TPipe_Pipeline_getTraceReport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getTraceReport(IsolateThread thread, long handle, int formatOrdinal, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipelineGetTraceReport(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), formatOrdinal, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_getFailureAnalysis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getFailureAnalysis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipelineGetFailureAnalysis(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipelineGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getTraceReport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getTraceReport(IsolateThread thread, long handle, int formatOrdinal, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetTraceReport(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), formatOrdinal, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Manifold_getFailureAnalysis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getFailureAnalysis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetFailureAnalysis(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Manifold_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getTraceReport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getTraceReport(IsolateThread thread, long handle, int formatOrdinal, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetTraceReport(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), formatOrdinal, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Junction_getFailureAnalysis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getFailureAnalysis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetFailureAnalysis(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Junction_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Connector_getTraceReport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getTraceReport(IsolateThread thread, long handle, int formatOrdinal, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.connectorGetTraceReport(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), formatOrdinal, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Connector_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.connectorGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_getTraceReport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_getTraceReport(IsolateThread thread, long handle, int formatOrdinal, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.multiConnectorGetTraceReport(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), formatOrdinal, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_MultiConnector_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.multiConnectorGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getTraceReport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getTraceReport(IsolateThread thread, long handle, int formatOrdinal, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.splitterGetTraceReport(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), formatOrdinal, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Splitter_getFailureAnalysis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getFailureAnalysis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.splitterGetFailureAnalysis(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Splitter_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.splitterGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getTraceReport", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getTraceReport(IsolateThread thread, long handle, int formatOrdinal, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetTraceReport(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), formatOrdinal, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_getFailureAnalysis", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getFailureAnalysis(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetFailureAnalysis(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_getTraceId", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getTraceId(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetTraceId(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= Junction/Manifold workflow+summary setters (Cycle 48) =

    @CEntryPoint(name = "TPipe_Junction_setMemoryPolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setMemoryPolicyJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetMemoryPolicyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_setWorkflowRecipe", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setWorkflowRecipe(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionSetWorkflowRecipe(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_setSummaryMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setSummaryMode(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldSetSummaryMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_setSummaryMiniBankKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setSummaryMiniBankKey(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            return NativeBridge.INSTANCE.manifoldSetSummaryMiniBankKey(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), s);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Manifold summary getters (Cycle 87) =============================

    @CEntryPoint(name = "TPipe_Manifold_getSummaryModeOrdinal", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getSummaryModeOrdinal(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldGetSummaryModeOrdinal(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getSummaryMiniBankKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getSummaryMiniBankKey(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetSummaryMiniBankKey(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_setInjectSummaryIntoMiniBank", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setInjectSummaryIntoMiniBank(IsolateThread thread, long handle, int enabled) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldSetInjectSummaryIntoMiniBank(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), enabled != 0); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getInjectSummaryIntoMiniBank", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getInjectSummaryIntoMiniBank(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldGetInjectSummaryIntoMiniBank(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= PumpStation setters + ConverseHistory/Junction (Cycle 50)

    @CEntryPoint(name = "TPipe_PumpStation_setMaxCompactionAttempts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxCompactionAttempts(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxCompactionAttempts(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setChunkTokenBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setChunkTokenBudget(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetChunkTokenBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxChunks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxChunks(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxChunks(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxParallelChunks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxParallelChunks(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxParallelChunks(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxCompactionBackups", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxCompactionBackups(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxCompactionBackups(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setHybridWholeHeadroom", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setHybridWholeHeadroom(IsolateThread thread, long handle, double value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetHybridWholeHeadroom(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxHarnessTurns", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxHarnessTurns(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxHarnessTurns(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxGoalFailAttempts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxGoalFailAttempts(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxGoalFailAttempts(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setBlowoutThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setBlowoutThreshold(IsolateThread thread, long handle, double value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetBlowoutThreshold(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMemoryUpdateTimeoutMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMemoryUpdateTimeoutMs(IsolateThread thread, long handle, long value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMemoryUpdateTimeoutMs(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxBlowoutRecoveries", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxBlowoutRecoveries(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxBlowoutRecoveries(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxRepairPromptTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxRepairPromptTokens(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxRepairPromptTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneProtectRecentN", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneProtectRecentN(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetSafePruneProtectRecentN(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneHashWindow", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneHashWindow(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetSafePruneHashWindow(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setSafePruneMaxToolArgLength", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setSafePruneMaxToolArgLength(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetSafePruneMaxToolArgLength(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setAsyncPathsAppendToTurnHistory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setAsyncPathsAppendToTurnHistory(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetAsyncPathsAppendToTurnHistory(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setAsyncAgentsAppendToTurnHistory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setAsyncAgentsAppendToTurnHistory(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetAsyncAgentsAppendToTurnHistory(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setAsyncJobsScopedToStation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setAsyncJobsScopedToStation(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetAsyncJobsScopedToStation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setJudgeJsonContractEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setJudgeJsonContractEnabled(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetJudgeJsonContractEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setPathSafetyJsonContractEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathSafetyJsonContractEnabled(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetPathSafetyJsonContractEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= PumpStation getters (Cycle 54) ===================
    //
    // 21 new exports: per-field getters for the same fields that cycle 50
    // shipped setters for, plus a few extras.

    @CEntryPoint(name = "TPipe_PumpStation_getMaxCompactionAttempts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxCompactionAttempts(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxCompactionAttempts(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getChunkTokenBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getChunkTokenBudget(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetChunkTokenBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxChunks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxChunks(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxChunks(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxParallelChunks", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxParallelChunks(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxParallelChunks(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxCompactionBackups", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxCompactionBackups(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxCompactionBackups(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getHybridWholeHeadroom", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_PumpStation_getHybridWholeHeadroom(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetHybridWholeHeadroom(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxHarnessTurns", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxHarnessTurns(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxHarnessTurns(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxGoalFailAttempts", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxGoalFailAttempts(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxGoalFailAttempts(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getBlowoutThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_PumpStation_getBlowoutThreshold(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetBlowoutThreshold(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMemoryUpdateTimeoutMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getMemoryUpdateTimeoutMs(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMemoryUpdateTimeoutMs(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxBlowoutRecoveries", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxBlowoutRecoveries(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxBlowoutRecoveries(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxRepairPromptTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxRepairPromptTokens(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxRepairPromptTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= PumpStation scalar batch 3 (cycle 102) ====================

    @CEntryPoint(name = "TPipe_PumpStation_getAccumulatedInputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getAccumulatedInputTokens(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetAccumulatedInputTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getAccumulatedOutputTokens", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getAccumulatedOutputTokens(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetAccumulatedOutputTokens(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getLastHealthCheckTurn", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getLastHealthCheckTurn(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetLastHealthCheckTurn(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getLastSelectedPathName", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getLastSelectedPathName(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetLastSelectedPathName(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getConsecutivePathCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getConsecutivePathCount(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetConsecutivePathCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_isHarnessIsReady", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_isHarnessIsReady(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationIsHarnessIsReady(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getAsyncJobGracePeriodMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getAsyncJobGracePeriodMs(IsolateThread thread, long handle, CIntPointer outValue, CIntPointer outHasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (outValue.isNull() || outHasValue.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            int[] outValueArr = new int[] { 0 };
            int[] outHasValueArr = new int[] { 0 };
            int rc = NativeBridge.INSTANCE.pumpStationGetAsyncJobGracePeriodMs(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outValueArr, outHasValueArr);
            outValue.write(outValueArr[0]);
            outHasValue.write(outHasValueArr[0]);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setAsyncJobGracePeriodMs", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setAsyncJobGracePeriodMs(IsolateThread thread, long handle, int value, int hasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetAsyncJobGracePeriodMs(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getHealthAgentTurnInterval", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getHealthAgentTurnInterval(IsolateThread thread, long handle, CIntPointer outValue, CIntPointer outHasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (outValue.isNull() || outHasValue.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            int[] outValueArr = new int[] { 0 };
            int[] outHasValueArr = new int[] { 0 };
            int rc = NativeBridge.INSTANCE.pumpStationGetHealthAgentTurnInterval(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outValueArr, outHasValueArr);
            outValue.write(outValueArr[0]);
            outHasValue.write(outHasValueArr[0]);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getHealthAgentErrorRatioThreshold", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getHealthAgentErrorRatioThreshold(IsolateThread thread, long handle, CIntPointer outBitsHigh, CIntPointer outBitsLow, CIntPointer outHasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (outBitsHigh.isNull() || outBitsLow.isNull() || outHasValue.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            long[] outBitsArr = new long[] { 0L };
            int[] outHasValueArr = new int[] { 0 };
            int rc = NativeBridge.INSTANCE.pumpStationGetHealthAgentErrorRatioThreshold(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBitsArr, outHasValueArr);
            outBitsHigh.write((int)(outBitsArr[0] >>> 32));
            outBitsLow.write((int)(outBitsArr[0] & 0xFFFFFFFFL));
            outHasValue.write(outHasValueArr[0]);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= PumpStation scalars batch 4 (cycle 105) ================

    @CEntryPoint(name = "TPipe_PumpStation_getDispatcherPipelineHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getDispatcherPipelineHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetDispatcherPipelineHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getHealthAgentConcurrencyMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getHealthAgentConcurrencyMode(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetHealthAgentConcurrencyMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_setHealthAgentConcurrencyMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setHealthAgentConcurrencyMode(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetHealthAgentConcurrencyMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPausePhasesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPausePhasesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetPausePhasesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getAdditionalHarnessAgentSlotsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getAdditionalHarnessAgentSlotsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetAdditionalHarnessAgentSlotsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getParentInterfaceHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getParentInterfaceHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetParentInterfaceHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getInternalAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getInternalAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetInternalAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getParentTokenBudgetSettingsHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getParentTokenBudgetSettingsHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetParentTokenBudgetSettingsHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getMaxRawTurnHistorySize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxRawTurnHistorySize(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxRawTurnHistorySize(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxRawTurnHistorySize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxRawTurnHistorySize(IsolateThread thread, long handle, int value, int hasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxRawTurnHistorySize(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxConsecutiveSamePath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxConsecutiveSamePath(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxConsecutiveSamePath(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxConsecutiveSamePath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxConsecutiveSamePath(IsolateThread thread, long handle, int value, int hasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxConsecutiveSamePath(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxTotalPathCallsPerPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxTotalPathCallsPerPath(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxTotalPathCallsPerPath(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxTotalPathCallsPerPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxTotalPathCallsPerPath(IsolateThread thread, long handle, int value, int hasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxTotalPathCallsPerPath(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMaxConsecutiveUnknownPaths", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMaxConsecutiveUnknownPaths(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetMaxConsecutiveUnknownPaths(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMaxConsecutiveUnknownPaths", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMaxConsecutiveUnknownPaths(IsolateThread thread, long handle, int value, int hasValue) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationSetMaxConsecutiveUnknownPaths(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value, hasValue); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getFailurePolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getFailurePolicyJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetFailurePolicyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setFailurePolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setFailurePolicyJson(IsolateThread thread, long handle, CCharPointer policyJson) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = policyJson.isNull() ? new byte[0] : CTypeConversion.toJavaString(policyJson).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetFailurePolicyJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getMetaPageKeys", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getMetaPageKeys(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetMetaPageKeys(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setMetaPageKeys", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setMetaPageKeys(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetMetaPageKeys(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= PumpStation custom system prompts (Cycle 85) ====================

    @CEntryPoint(name = "TPipe_PumpStation_getJudgeSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getJudgeSystemPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetJudgeSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setJudgeSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setJudgeSystemPrompt(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetJudgeSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getDispatchSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getDispatchSystemPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetDispatchSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setDispatchSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setDispatchSystemPrompt(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetDispatchSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getPathSafetySystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathSafetySystemPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetPathSafetySystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setPathSafetySystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setPathSafetySystemPrompt(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetPathSafetySystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getHealthSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getHealthSystemPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetHealthSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setHealthSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setHealthSystemPrompt(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetHealthSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getLorebookSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getLorebookSystemPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetLorebookSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setLorebookSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setLorebookSystemPrompt(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetLorebookSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getGoalSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getGoalSystemPrompt(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetGoalSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setGoalSystemPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setGoalSystemPrompt(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetGoalSystemPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= PumpStation agent handle getters (Cycle 93) =====================

    @CEntryPoint(name = "TPipe_PumpStation_getInterventionAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getInterventionAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetInterventionAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getHealthAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getHealthAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetHealthAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getLorebookAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getLorebookAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetLorebookAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getSummaryAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getSummaryAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetSummaryAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getGoalAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getGoalAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetGoalAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPostGoalAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getPostGoalAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetPostGoalAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPreInitAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getPreInitAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetPreInitAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getPathSafetyAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_PumpStation_getPathSafetyAgentHandle(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.pumpStationGetPathSafetyAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneProtectRecentN", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneProtectRecentN(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetSafePruneProtectRecentN(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneHashWindow", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneHashWindow(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetSafePruneHashWindow(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getSafePruneMaxToolArgLength", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getSafePruneMaxToolArgLength(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetSafePruneMaxToolArgLength(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getJudgeJsonContractEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getJudgeJsonContractEnabled(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetJudgeJsonContractEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getPathSafetyJsonContractEnabled", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getPathSafetyJsonContractEnabled(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetPathSafetyJsonContractEnabled(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getAsyncPathsAppendToTurnHistory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getAsyncPathsAppendToTurnHistory(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetAsyncPathsAppendToTurnHistory(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getAsyncAgentsAppendToTurnHistory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getAsyncAgentsAppendToTurnHistory(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetAsyncAgentsAppendToTurnHistory(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_getAsyncJobsScopedToStation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getAsyncJobsScopedToStation(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationGetAsyncJobsScopedToStation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ConverseHistory_getSize", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ConverseHistory_getSize(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.converseHistoryGetSize(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_ConverseHistory_clear", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ConverseHistory_clear(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.converseHistoryClear(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_ConverseHistory_getAtJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ConverseHistory_getAtJson(IsolateThread thread, long handle, int index, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.converseHistoryGetAtJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_ConverseHistory_removeAt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ConverseHistory_removeAt(IsolateThread thread, long handle, int index) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.converseHistoryRemoveAt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), index); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_ConverseHistory_getHistoryJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ConverseHistory_getHistoryJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.converseHistoryGetHistoryJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_setSummaryAgentHandle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setSummaryAgentHandle(IsolateThread thread, long handle, long agentHandle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionSetSummaryAgentHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), agentHandle); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= KillSwitch on 8 containers (Cycle 51) ==============
    //
    // 24 new exports. Each container implements P2PInterface, so the
    // killSwitch field is accessed through that interface. The bridge
    // handles the @Transient onTripped callback skip via @Serializable.

    @CEntryPoint(name = "TPipe_Pipeline_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pipelineGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipelineSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Manifold_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.manifoldGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Manifold_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.manifoldSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Manifold_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Junction_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.junctionGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Junction_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.junctionSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Junction_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Connector_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.connectorGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Connector_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.connectorSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Connector_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.connectorClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_MultiConnector_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.multiConnectorGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_MultiConnector_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.multiConnectorSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_MultiConnector_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.multiConnectorClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_Splitter_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.splitterGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Splitter_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.splitterSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Splitter_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_PumpStation_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.pumpStationGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pumpStationSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getKillSwitchJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetKillSwitchJson(
                com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_setKillSwitchJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_setKillSwitchJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.distributionGridSetKillSwitchJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_clearKillSwitch", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_clearKillSwitch(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.distributionGridClearKillSwitch(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= DistributionGrid bindings + collection getters (Cycle 88) =======

    @CEntryPoint(name = "TPipe_DistributionGrid_getRouterBindingKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getRouterBindingKey(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetRouterBindingKey(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getWorkerBindingKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getWorkerBindingKey(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetWorkerBindingKey(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getLocalPeerKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getLocalPeerKeysJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetLocalPeerKeysJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getExternalPeerKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getExternalPeerKeysJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetExternalPeerKeysJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getBootstrapRegistryIdsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getBootstrapRegistryIdsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetBootstrapRegistryIdsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getBootstrapCatalogSourceIdsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getBootstrapCatalogSourceIdsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetBootstrapCatalogSourceIdsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getDiscoveredRegistryIdsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getDiscoveredRegistryIdsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetDiscoveredRegistryIdsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getDiscoveredNodeIdsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getDiscoveredNodeIdsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetDiscoveredNodeIdsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getActiveRegistryLeaseIdsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getActiveRegistryLeaseIdsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetActiveRegistryLeaseIdsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= DistributionGrid status arrays (Cycle 92) ===================

    @CEntryPoint(name = "TPipe_DistributionGrid_getBootstrapCatalogSourceStatusesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getBootstrapCatalogSourceStatusesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetBootstrapCatalogSourceStatusesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getPublicListingAutoRenewIdsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getPublicListingAutoRenewIdsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetPublicListingAutoRenewIdsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_DistributionGrid_getPublicListingAutoRenewStatusesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_getPublicListingAutoRenewStatusesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.distributionGridGetPublicListingAutoRenewStatusesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= ContextBank cache + extras (Cycle 49) ================

    @CEntryPoint(name = "TPipe_ContextBank_configureCachePolicyJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_configureCachePolicyJson(IsolateThread thread, CCharPointer value) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextBankConfigureCachePolicyJson(sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getCacheStatisticsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getCacheStatisticsJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextBankGetCacheStatisticsJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_deletePersistingBankKey", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_deletePersistingBankKey(IsolateThread thread, CCharPointer key, int skipRemote) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextBankDeletePersistingBankKey(sBytes, skipRemote);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_evictTodoListFromMemory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_evictTodoListFromMemory(IsolateThread thread, CCharPointer key) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextBankEvictTodoListFromMemory(sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_evictAllTodoListsFromMemory", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_evictAllTodoListsFromMemory(IsolateThread thread) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contextBankEvictAllTodoListsFromMemory(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_emplaceTodoListJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_emplaceTodoListJson(IsolateThread thread, CCharPointer key, CCharPointer todoListJson, int allowUpdatesOnly, int allowCompletionsOnly, int persistToDisk, int skipRemote) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String ks = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            String ts = todoListJson.isNull() ? "" : CTypeConversion.toJavaString(todoListJson);
            byte[] kBytes = ks.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] tBytes = ts.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextBankEmplaceTodoListJson(kBytes, tBytes, allowUpdatesOnly, allowCompletionsOnly, persistToDisk, skipRemote);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getBankedContextWindowJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getBankedContextWindowJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextBankGetBankedContextWindowJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_getContextFromBankJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_getContextFromBankJson(IsolateThread thread, CCharPointer key, int copy, int skipRemote, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            String s = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.contextBankGetContextFromBankJson(sBytes, copy, skipRemote, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_ContextBank_swapBank", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextBank_swapBank(IsolateThread thread, CCharPointer key, int copy) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextBankSwapBank(sBytes, copy);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= P2PRequest + P2PResponse missing fields (Cycle 45) ==
    //
    // 14 new exports: 7 JSON getter/setter pairs for the missing fields
    // on P2PRequest (transport, returnAddress, context,
    // customContextDescriptions, pcpRequest, inputSchema, outputSchema)
    // and 1 pair for P2PResponse.rejection.

    @CEntryPoint(name = "TPipe_P2PRequest_getTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getTransportJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pRequestGetTransportJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_setTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setTransportJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRequestSetTransportJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_getReturnAddressJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getReturnAddressJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pRequestGetReturnAddressJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_setReturnAddressJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setReturnAddressJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRequestSetReturnAddressJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_getContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getContextJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pRequestGetContextJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_setContextJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setContextJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRequestSetContextJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_getCustomContextDescriptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getCustomContextDescriptionsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pRequestGetCustomContextDescriptionsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_setCustomContextDescriptionsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setCustomContextDescriptionsJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRequestSetCustomContextDescriptionsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_getPcpRequestJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getPcpRequestJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pRequestGetPcpRequestJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_setPcpRequestJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setPcpRequestJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRequestSetPcpRequestJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_getInputSchemaJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getInputSchemaJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pRequestGetInputSchemaJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_setInputSchemaJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setInputSchemaJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRequestSetInputSchemaJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_getOutputSchemaJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_getOutputSchemaJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pRequestGetOutputSchemaJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PRequest_setOutputSchemaJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PRequest_setOutputSchemaJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pRequestSetOutputSchemaJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PResponse_getRejectionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PResponse_getRejectionJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pResponseGetRejectionJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PResponse_setRejectionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PResponse_setRejectionJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pResponseSetRejectionJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= P2PDescriptor complex JSON fields (Cycle 44) ===========
    //
    // 12 new exports: 6 JSON getter/setter pairs for the remaining
    // complex-typed fields on com.TTT.P2P.P2PDescriptor.

    @CEntryPoint(name = "TPipe_P2PDescriptor_getSupportedContentTypesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getSupportedContentTypesJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetSupportedContentTypesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setSupportedContentTypesJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setSupportedContentTypesJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetSupportedContentTypesJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getAgentSkillsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAgentSkillsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetAgentSkillsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setAgentSkillsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAgentSkillsJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetAgentSkillsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getPcpDescriptorJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getPcpDescriptorJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetPcpDescriptorJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setPcpDescriptorJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setPcpDescriptorJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetPcpDescriptorJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getAllowedModelsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAllowedModelsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetAllowedModelsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setAllowedModelsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAllowedModelsJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetAllowedModelsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getRequestTemplateJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getRequestTemplateJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetRequestTemplateJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setRequestTemplateJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setRequestTemplateJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetRequestTemplateJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getDistributionGridMetadataJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getDistributionGridMetadataJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetDistributionGridMetadataJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setDistributionGridMetadataJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setDistributionGridMetadataJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetDistributionGridMetadataJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= P2PDescriptor handle (Cycle 43) ============================
    //
    // 22 new exports: handle lifecycle + 9 boolean get/set pairs + 1
    // contextProtocol enum get/set + 1 JSON get + 1 JSON set.

    @CEntryPoint(name = "TPipe_P2PDescriptor_getRequiresAuth", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getRequiresAuth(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetRequiresAuth(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setRequiresAuth", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setRequiresAuth(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetRequiresAuth(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getUsesConverse", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getUsesConverse(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetUsesConverse(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setUsesConverse", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setUsesConverse(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetUsesConverse(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getAllowsAgentDuplication", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAllowsAgentDuplication(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetAllowsAgentDuplication(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setAllowsAgentDuplication", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAllowsAgentDuplication(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetAllowsAgentDuplication(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getAllowsCustomContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAllowsCustomContext(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetAllowsCustomContext(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setAllowsCustomContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAllowsCustomContext(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetAllowsCustomContext(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getAllowsCustomAgentJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAllowsCustomAgentJson(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetAllowsCustomAgentJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setAllowsCustomAgentJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAllowsCustomAgentJson(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetAllowsCustomAgentJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getRecordsInteractionContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getRecordsInteractionContext(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetRecordsInteractionContext(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setRecordsInteractionContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setRecordsInteractionContext(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetRecordsInteractionContext(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getRecordsPromptContent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getRecordsPromptContent(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetRecordsPromptContent(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setRecordsPromptContent", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setRecordsPromptContent(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetRecordsPromptContent(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getAllowsExternalContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getAllowsExternalContext(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetAllowsExternalContext(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setAllowsExternalContext", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setAllowsExternalContext(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetAllowsExternalContext(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_getContextProtocol", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getContextProtocol(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetContextProtocol(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setContextProtocol", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setContextProtocol(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetContextProtocol(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2PDescriptor.transport (Cycle 100) =========================
    //
    // Cycle 100 adds per-field accessors for the embedded
    // P2PDescriptor.transport (P2PTransport data class):
    // transportMethod (enum ordinal), transportAddress, transportAuthBody.

    @CEntryPoint(name = "TPipe_P2PDescriptor_getTransportMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getTransportMethod(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorGetTransportMethod(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setTransportMethod", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setTransportMethod(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.p2pDescriptorSetTransportMethod(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_getTransportAddress", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getTransportAddress(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetTransportAddress(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setTransportAddress", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setTransportAddress(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetTransportAddress(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_getTransportAuthBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getTransportAuthBody(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        if (bufferSize.isNull()) return ErrorCode.NULL_ARGUMENT;
        try {
            byte[] outBuf = readOutBuf(buffer, bufferSize.read());
            int[] sizeArr = new int[] { bufferSize.read() };
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetTransportAuthBody(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_setTransportAuthBody", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setTransportAuthBody(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            byte[] v = value.isNull() ? new byte[0] : CTypeConversion.toJavaString(value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetTransportAuthBody(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), v);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    @CEntryPoint(name = "TPipe_P2PDescriptor_getJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_getJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.p2pDescriptorGetJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_P2PDescriptor_setFromJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_P2PDescriptor_setFromJson(IsolateThread thread, long handle, CCharPointer json) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = json.isNull() ? "" : CTypeConversion.toJavaString(json);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.p2pDescriptorSetFromJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }


    //============================================= TokenBudgetSettings handle extras + MultimodalContent flags (Cycle 42) ====

    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getSubtractReasoningFromInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getSubtractReasoningFromInput(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetGetSubtractReasoningFromInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setSubtractReasoningFromInput", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setSubtractReasoningFromInput(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetSetSubtractReasoningFromInput(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getAllowUserPromptTruncation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getAllowUserPromptTruncation(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetGetAllowUserPromptTruncation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setAllowUserPromptTruncation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setAllowUserPromptTruncation(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetSetAllowUserPromptTruncation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getPreserveJsonInUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getPreserveJsonInUserPrompt(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetGetPreserveJsonInUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setPreserveJsonInUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setPreserveJsonInUserPrompt(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetSetPreserveJsonInUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getCompressUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getCompressUserPrompt(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetGetCompressUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setCompressUserPrompt", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setCompressUserPrompt(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetSetCompressUserPrompt(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getTruncateContextWindowAsString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getTruncateContextWindowAsString(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetGetTruncateContextWindowAsString(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setTruncateContextWindowAsString", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setTruncateContextWindowAsString(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetSetTruncateContextWindowAsString(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getPreserveTextMatches", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getPreserveTextMatches(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetGetPreserveTextMatches(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setPreserveTextMatches", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setPreserveTextMatches(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetSetPreserveTextMatches(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getReserveEmptyPageBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getReserveEmptyPageBudget(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetGetReserveEmptyPageBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setReserveEmptyPageBudget", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setReserveEmptyPageBudget(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.tokenBudgetSetReserveEmptyPageBudget(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_getPageWeightsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_getPageWeightsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.tokenBudgetGetPageWeightsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TokenBudgetSettings_setPageWeightsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TokenBudgetSettings_setPageWeightsJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.tokenBudgetSetPageWeightsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_IsTerminatePipeline", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_IsTerminatePipeline(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentIsTerminatePipeline(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_SetTerminatePipeline", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_SetTerminatePipeline(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentSetTerminatePipeline(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_IsUseSnapshot", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_IsUseSnapshot(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentIsUseSnapshot(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_SetUseSnapshot", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_SetUseSnapshot(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentSetUseSnapshot(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_IsRepeatPipe", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_IsRepeatPipe(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentIsRepeatPipe(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_SetRepeatPipe", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_SetRepeatPipe(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentSetRepeatPipe(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_IsPassPipeline", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_IsPassPipeline(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentIsPassPipeline(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_SetPassPipeline", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_SetPassPipeline(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentSetPassPipeline(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_IsInteruptPipeline", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_IsInteruptPipeline(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentIsInteruptPipeline(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_SetInteruptPipeline", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_SetInteruptPipeline(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentSetInteruptPipeline(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_IsSkipReasoningPipe", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_IsSkipReasoningPipe(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentIsSkipReasoningPipe(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_SetSkipReasoningPipe", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_SetSkipReasoningPipe(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.contentSetSkipReasoningPipe(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_getModelReasoning", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_getModelReasoning(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.contentGetModelReasoning(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Content_setModelReasoning", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Content_setModelReasoning(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contentSetModelReasoning(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= TruncationSettings handle (Cycle 41) =========================
    //
    // 43 new exports: handle lifecycle + per-field accessors for every property
    // on com.TTT.Pipe.TruncationSettings, plus TPipe_Pipe_setTruncationSettings
    // to apply the handle to a Pipe.

    @CEntryPoint(name = "TPipe_TruncationSettings_create", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static long TPipe_TruncationSettings_create(IsolateThread thread) {
        if (!TpipeAbiFeatures.PIPELINE) return 0L;
        try { return NativeBridge.INSTANCE.createTruncationSettings(); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return 0L; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_release", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_release(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.releaseTruncationSettings(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getCountSubWordsInFirstWord", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getCountSubWordsInFirstWord(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetCountSubWordsInFirstWord(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setCountSubWordsInFirstWord", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setCountSubWordsInFirstWord(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetCountSubWordsInFirstWord(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getFavorWholeWords", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getFavorWholeWords(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetFavorWholeWords(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setFavorWholeWords", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setFavorWholeWords(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetFavorWholeWords(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getCountOnlyFirstWordFound", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getCountOnlyFirstWordFound(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetCountOnlyFirstWordFound(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setCountOnlyFirstWordFound", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setCountOnlyFirstWordFound(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetCountOnlyFirstWordFound(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getSplitForNonWordChar", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getSplitForNonWordChar(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetSplitForNonWordChar(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setSplitForNonWordChar", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setSplitForNonWordChar(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetSplitForNonWordChar(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getAlwaysSplitIfWholeWordExists", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getAlwaysSplitIfWholeWordExists(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetAlwaysSplitIfWholeWordExists(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setAlwaysSplitIfWholeWordExists", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setAlwaysSplitIfWholeWordExists(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetAlwaysSplitIfWholeWordExists(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getCountSubWordsIfSplit", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getCountSubWordsIfSplit(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetCountSubWordsIfSplit(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setCountSubWordsIfSplit", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setCountSubWordsIfSplit(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetCountSubWordsIfSplit(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getFillMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getFillMode(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetFillMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setFillMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setFillMode(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetFillMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getFillAndSplitMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getFillAndSplitMode(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetFillAndSplitMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setFillAndSplitMode", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setFillAndSplitMode(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetFillAndSplitMode(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getMultiplyWindowSizeBy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getMultiplyWindowSizeBy(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetMultiplyWindowSizeBy(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setMultiplyWindowSizeBy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setMultiplyWindowSizeBy(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetMultiplyWindowSizeBy(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getNonWordSplitCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getNonWordSplitCount(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetNonWordSplitCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setNonWordSplitCount", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setNonWordSplitCount(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetNonWordSplitCount(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getBinaryEncoderThresholdBytes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getBinaryEncoderThresholdBytes(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetBinaryEncoderThresholdBytes(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setBinaryEncoderThresholdBytes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setBinaryEncoderThresholdBytes(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetBinaryEncoderThresholdBytes(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getBinaryChunkSizeBytes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getBinaryChunkSizeBytes(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetBinaryChunkSizeBytes(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setBinaryChunkSizeBytes", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setBinaryChunkSizeBytes(IsolateThread thread, long handle, int value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetBinaryChunkSizeBytes(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getTokenCountingBias", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_TruncationSettings_getTokenCountingBias(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetTokenCountingBias(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setTokenCountingBias", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setTokenCountingBias(IsolateThread thread, long handle, double value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetTokenCountingBias(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getBinaryFudgeFactor", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static double TPipe_TruncationSettings_getBinaryFudgeFactor(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetBinaryFudgeFactor(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setBinaryFudgeFactor", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setBinaryFudgeFactor(IsolateThread thread, long handle, double value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetBinaryFudgeFactor(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), value); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getMultiPageBudgetStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getMultiPageBudgetStrategy(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetMultiPageBudgetStrategy(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setMultiPageBudgetStrategy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setMultiPageBudgetStrategy(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetMultiPageBudgetStrategy(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getBinaryTokenEstimation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getBinaryTokenEstimation(IsolateThread thread, long handle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsGetBinaryTokenEstimation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setBinaryTokenEstimation", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setBinaryTokenEstimation(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.truncationSettingsSetBinaryTokenEstimation(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getDictionaryLocale", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getDictionaryLocale(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.truncationSettingsGetDictionaryLocale(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setDictionaryLocale", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setDictionaryLocale(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.truncationSettingsSetDictionaryLocale(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getDictionaryPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getDictionaryPath(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.truncationSettingsGetDictionaryPath(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setDictionaryPath", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setDictionaryPath(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.truncationSettingsSetDictionaryPath(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getPageWeightsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getPageWeightsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.truncationSettingsGetPageWeightsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setPageWeightsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setPageWeightsJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.truncationSettingsSetPageWeightsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_getBinaryMimeOverrideJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_getBinaryMimeOverrideJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.truncationSettingsGetBinaryMimeOverrideJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_TruncationSettings_setBinaryMimeOverrideJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_TruncationSettings_setBinaryMimeOverrideJson(IsolateThread thread, long handle, CCharPointer value) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try {
            String s = value.isNull() ? "" : CTypeConversion.toJavaString(value);
            byte[] sBytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.truncationSettingsSetBinaryMimeOverrideJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), sBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipe_setTruncationSettings", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_setTruncationSettings(IsolateThread thread, long handle, long tsHandle) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeSetTruncationSettings(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), com.TTT.Native.TpipeHandleJvm.fromRaw(tsHandle)); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= P2P recursive methods (Cycle 37) ===================================
    //
    // 9 enablePipeTimeoutRecursive entries (one per container type that overrides
    // P2PInterface.enablePipeTimeoutRecursive) plus 1 setConverseRoleRecursive
    // on Pipeline. Total: 10 new exports.

    @CEntryPoint(name = "TPipe_Pipe_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipe_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipeEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Manifold_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Manifold_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.manifoldEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Junction_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Junction_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.junctionEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_DistributionGrid_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_DistributionGrid_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.distributionGridEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Connector_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Connector_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.connectorEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_MultiConnector_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_MultiConnector_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.multiConnectorEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Splitter_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Splitter_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.splitterEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_PumpStation_enablePipeTimeoutRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_PumpStation_enablePipeTimeoutRecursive(IsolateThread thread, long handle, int applyRecursively, long duration, int autoRetry, int retryLimit) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pumpStationEnablePipeTimeoutRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), applyRecursively, duration, autoRetry, retryLimit); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_setConverseRoleRecursive", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setConverseRoleRecursive(IsolateThread thread, long handle, int ordinal) {
        if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;
        try { return NativeBridge.INSTANCE.pipelineSetConverseRoleRecursive(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), ordinal); }
        catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= ContextLock extras (Cycle 38) ===================================
    //
    // 4 new exports: per-bundle state surface of ContextLock.

    @CEntryPoint(name = "TPipe_ContextLock_getKeyBundleJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_getKeyBundleJson(IsolateThread thread, CCharPointer key, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] kBytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.contextLockGetKeyBundleJson(kBytes, outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_ContextLock_lockKeyBundle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_lockKeyBundle(IsolateThread thread, CCharPointer key) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] kBytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextLockLockKeyBundle(kBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_ContextLock_unlockKeyBundle", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_unlockKeyBundle(IsolateThread thread, CCharPointer key) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            String k = key.isNull() ? "" : CTypeConversion.toJavaString(key);
            byte[] kBytes = k.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.contextLockUnlockKeyBundle(kBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_ContextLock_getLockKeysJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_ContextLock_getLockKeysJson(IsolateThread thread, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.MEMORY) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.contextLockGetLockKeysJson(outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }

    //============================================= Pipeline P2PInterface (Cycle 39) ===================================
    //
    // 6 new exports: read/write access to Pipeline's p2pDescriptor,
    // p2pTransport, p2pRequirements. Setting a Pipeline's
    // p2pDescriptor.agentName before adding it to a Junction or DistributionGrid
    // is what enables multi-role bindings (Junction's binding key is
    // p2pDescriptor.agentName, not pipelineName).

    @CEntryPoint(name = "TPipe_Pipeline_setP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer descriptionJson) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String j = descriptionJson.isNull() ? "" : CTypeConversion.toJavaString(descriptionJson);
            byte[] jBytes = j.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipelineSetP2pDescriptionJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), jBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_getP2pDescriptionJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getP2pDescriptionJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.pipelineGetP2pDescriptionJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_setP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setP2pTransportJson(IsolateThread thread, long handle, CCharPointer transportJson) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String j = transportJson.isNull() ? "" : CTypeConversion.toJavaString(transportJson);
            byte[] jBytes = j.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipelineSetP2pTransportJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), jBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_getP2pTransportJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getP2pTransportJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.pipelineGetP2pTransportJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_setP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_setP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer requirementsJson) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            String j = requirementsJson.isNull() ? "" : CTypeConversion.toJavaString(requirementsJson);
            byte[] jBytes = j.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return NativeBridge.INSTANCE.pipelineSetP2pRequirementsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), jBytes);
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
    @CEntryPoint(name = "TPipe_Pipeline_getP2pRequirementsJson", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int TPipe_Pipeline_getP2pRequirementsJson(IsolateThread thread, long handle, CCharPointer buffer, CIntPointer bufferSize) {
        if (!TpipeAbiFeatures.P2P) return ErrorCode.FEATURE_DISABLED;
        try {
            int[] sizeArr = new int[]{bufferSize.read()};
            byte[] outBuf = readOutBuf(buffer, sizeArr[0]);
            int rc = NativeBridge.INSTANCE.pipelineGetP2pRequirementsJson(com.TTT.Native.TpipeHandleJvm.fromRaw(handle), outBuf, sizeArr);
            writeOutResult(outBuf, sizeArr, buffer, bufferSize);
            return rc;
        } catch (Throwable t) { TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN; }
    }
}
