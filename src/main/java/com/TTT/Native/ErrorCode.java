package com.TTT.Native;

/**
 * C-visible error codes. Every @CEntryPoint returns one of these.
 *
 * @see Abi/specs/graalvm-abi-symbol-export.md for the canonical contract.
 */
public final class ErrorCode {
    public static final int OK = 0;
    public static final int UNKNOWN = -1;
    public static final int INVALID_HANDLE = -2;
    public static final int NULL_ARGUMENT = -3;
    public static final int BUFFER_TOO_SMALL = -4;
    public static final int INVALID_ARGUMENT = -5;
    public static final int OUT_OF_MEMORY = -6;
    public static final int FEATURE_DISABLED = -7;
    public static final int NOT_INITIALIZED = -8;
    public static final int ALREADY_INITIALIZED = -9;
    public static final int PROVIDER_ERROR = -100;
    public static final int TIMEOUT = -101;
    public static final int RATE_LIMITED = -102;
    public static final int INVALID_STATE = -103;
    public static final int NOT_SUPPORTED = -104;
    public static final int ACCESS_DENIED = -105;
    public static final int PIPE_EXECUTION_FAILED = -200;
    public static final int PIPELINE_EXECUTION_FAILED = -201;
    public static final int CONTEXT_OVERFLOW = -202;
    public static final int KILL_SWITCH_TRIPPED = -203;
    public static final int VALIDATION_REJECTED = -204;
    public static final int PCP_SECURITY_VIOLATION = -300;
    public static final int PCP_EXECUTION_FAILED = -301;
    public static final int P2P_CONNECTION_FAILED = -400;
    public static final int P2P_DISCOVERY_FAILED = -401;
    public static final int P2P_AUTH_FAILED = -402;

    private ErrorCode() {
        // utility
    }
}
