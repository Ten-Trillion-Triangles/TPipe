/*
 * TPipe GraalVM Native ABI — C public header
 *
 * Cycle 1 surface: lifecycle, capability negotiation, callback bridge,
 * TPipe_Pipe_*, TPipe_Pipeline_*. Cycle 2 adds Content, Context, Converse,
 * Manifold, Junction, DistributionGrid, Splitter, Connector, P2P, Memory,
 * TPipeConfig, Truncation, Tracing, Reasoning, DistributionGridEnvelope.
 *
 * Conventions:
 *   - All symbols are C functions with C linkage.
 *   - All integer returns are TPipe_ErrorCode values (0 = OK, negative = error).
 *   - String returns are const char* owned by the .so; the host must not free.
 *   - String out-params are char* buffer (may be NULL for size query) + int* size
 *     (in: capacity, out: required size including null terminator).
 *   - Handles are uint64_t. 0 is the null handle.
 *   - Callback tokens are uint64_t. 0 is the null token.
 *
 * @see Abi/specs/graalvm-abi-symbol-export.md
 */

#ifndef TPIPE_GRAALVM_ABI_H
#define TPIPE_GRAALVM_ABI_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

/*============================================= Version =============================================*/

#define TPIPE_ABI_VERSION_MAJOR 2
#define TPIPE_ABI_VERSION_MINOR 0
#define TPIPE_ABI_VERSION_PATCH 0
#define TPIPE_ABI_VERSION "2.0.0"

/*============================================= Error codes =========================================*/

#define TPIPE_OK                              0
#define TPIPE_ERR_UNKNOWN                    -1
#define TPIPE_ERR_INVALID_HANDLE             -2
#define TPIPE_ERR_NULL_ARGUMENT              -3
#define TPIPE_ERR_BUFFER_TOO_SMALL           -4
#define TPIPE_ERR_INVALID_ARGUMENT           -5
#define TPIPE_ERR_OUT_OF_MEMORY              -6
#define TPIPE_ERR_FEATURE_DISABLED           -7
#define TPIPE_ERR_NOT_INITIALIZED            -8
#define TPIPE_ERR_ALREADY_INITIALIZED        -9
#define TPIPE_ERR_PROVIDER_ERROR           -100
#define TPIPE_ERR_TIMEOUT                  -101
#define TPIPE_ERR_RATE_LIMITED             -102
#define TPIPE_ERR_INVALID_STATE            -103
#define TPIPE_ERR_NOT_SUPPORTED            -104
#define TPIPE_ERR_PIPE_EXECUTION_FAILED    -200
#define TPIPE_ERR_PIPELINE_EXECUTION_FAILED -201
#define TPIPE_ERR_CONTEXT_OVERFLOW         -202
#define TPIPE_ERR_KILL_SWITCH_TRIPPED      -203
#define TPIPE_ERR_PCP_SECURITY_VIOLATION   -300
#define TPIPE_ERR_PCP_EXECUTION_FAILED     -301
#define TPIPE_ERR_P2P_CONNECTION_FAILED    -400
#define TPIPE_ERR_P2P_DISCOVERY_FAILED     -401
#define TPIPE_ERR_P2P_AUTH_FAILED          -402

/*============================================= Callback kinds =====================================*/

#define TPIPE_CALLBACK_KIND_STREAMING_TEXT    1
#define TPIPE_CALLBACK_KIND_STREAMING_REASONING 2
#define TPIPE_CALLBACK_KIND_PIPE_COMPLETION  3
#define TPIPE_CALLBACK_KIND_PIPELINE_COMPLETION 4
#define TPIPE_CALLBACK_KIND_P2P_REQUEST      5
#define TPIPE_CALLBACK_KIND_VALIDATION       6
#define TPIPE_CALLBACK_KIND_TRANSFORMATION   7
#define TPIPE_CALLBACK_KIND_GENERIC          99

/*============================================= Types ==============================================*/

typedef uint64_t tpipe_handle_t;
typedef uint64_t tpipe_callback_token_t;

/*============================================= Lifecycle ===========================================*/

/*
 * Initialize TPipe.
 *
 * options_json: a JSON string with init options, or NULL for defaults.
 *   For cycle 1 the recognized fields are:
 *     "processName"   (string)  process name for ps/htop visibility
 *     "maxHandles"    (number)  handle registry capacity, default 65536
 *   Cycle 2 will add: enableRemoteMemory, enableTracing, maxStringLength.
 *
 * Returns TPIPE_OK on success, TPIPE_ERR_ALREADY_INITIALIZED on duplicate init.
 */
int TPipe_init(const char* options_json);

/* Shut down TPipe. Releases all live handles, clears the callback registry. */
int TPipe_shutdown(void);

/* Returns 1 if initialized, 0 if not. Cheap; safe before init. */
int TPipe_isInitialized(void);

/* Returns the ABI/TPipe version as "abiVersion/tpipeVersion". Host must not free. */
const char* TPipe_getVersion(void);

/* Returns the capability manifest as JSON. Host must not free. Safe before init. */
const char* TPipe_getCapabilities(void);

/*
 * Returns the most recent error in the current thread as a JSON string.
 * Returns empty string if no error has been set. Host must not free.
 */
const char* TPipe_getLastError(void);

/* Returns the symbolic name for an error code (e.g. "TPIPE_ERR_NOT_INITIALIZED"). */
const char* TPipe_errorString(int code);

/*============================================= Callback bridge =====================================*/

/*
 * Register a C function pointer for use as a TPipe callback.
 *   kind:      one of TPIPE_CALLBACK_KIND_*
 *   function:  raw function pointer (host-language-specific)
 *   user_data: opaque value the host will receive on every fire
 *
 * Returns a non-zero token on success, 0 on failure.
 */
tpipe_callback_token_t TPipe_RegisterLambda(int kind, void (*function)(void), void* user_data);

/* Release a previously registered callback. Returns 1 if found, 0 if not. */
int TPipe_ReleaseLambda(tpipe_callback_token_t token);

/*============================================= Pipe ===============================================*/

tpipe_handle_t TPipe_Pipe_create(void);
int TPipe_Pipe_release(tpipe_handle_t handle);
int TPipe_Pipe_setName(tpipe_handle_t handle, const char* name);
int TPipe_Pipe_getName(tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setSystemPrompt(tpipe_handle_t handle, const char* prompt);
int TPipe_Pipe_getSystemPrompt(tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setUserPrompt(tpipe_handle_t handle, const char* prompt);
int TPipe_Pipe_execute(tpipe_handle_t handle);
int TPipe_Pipe_getResultText(tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Pipeline ===========================================*/

tpipe_handle_t TPipe_Pipeline_create(void);
int TPipe_Pipeline_release(tpipe_handle_t handle);
int TPipe_Pipeline_setName(tpipe_handle_t handle, const char* name);
int TPipe_Pipeline_getName(tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_add(tpipe_handle_t pipeline_handle, tpipe_handle_t pipe_handle);
int TPipe_Pipeline_execute(tpipe_handle_t handle);
int TPipe_Pipeline_getResultText(tpipe_handle_t handle, char* buffer, int* buffer_size);

#ifdef __cplusplus
}
#endif

#endif /* TPIPE_GRAALVM_ABI_H */
