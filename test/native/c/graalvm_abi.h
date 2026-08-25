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

/* The native-image build generates `graal_isolate.h` next to the .so. We
 * include it for the `graal_isolatethread_t` type and the `graal_create_isolate`
 * / `graal_attach_thread` / `graal_tear_down_isolate` lifecycle functions
 * that all @CEntryPoint methods require. */
#include "graal_isolate.h"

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
#define TPIPE_ERR_VALIDATION_REJECTED      -204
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
#define TPIPE_CALLBACK_KIND_BOOL_STRING      8
#define TPIPE_CALLBACK_KIND_VOID_STRING      9
#define TPIPE_CALLBACK_KIND_HANDLE_NOARGS   10
#define TPIPE_CALLBACK_KIND_STRING_STRING   11
#define TPIPE_CALLBACK_KIND_VOID_MMC        12
#define TPIPE_CALLBACK_KIND_BOOL_MMC        13
#define TPIPE_CALLBACK_KIND_MMC_MMC         14
#define TPIPE_CALLBACK_KIND_MMC_MMC_MMC     15
#define TPIPE_CALLBACK_KIND_MMC_STRING_VOID 16
#define TPIPE_CALLBACK_KIND_BOOL_INT_VOID   17
#define TPIPE_CALLBACK_KIND_HANDLE_MMC_HANDLE 18
#define TPIPE_CALLBACK_KIND_HANDLE_MMC_BOOL  19
#define TPIPE_CALLBACK_KIND_HANDLE_MMC_VOID  20
#define TPIPE_CALLBACK_KIND_HANDLE_HANDLE_MMC_VOID 21
#define TPIPE_CALLBACK_KIND_MMC_HANDLE_BOOL  22
#define TPIPE_CALLBACK_KIND_MMC_HANDLE_HANDLE_BOOL 23
#define TPIPE_CALLBACK_KIND_HANDLE_VOID      24
#define TPIPE_CALLBACK_KIND_INT_STRING_BOOL  25
#define TPIPE_CALLBACK_KIND_GENERIC          99

/*============================================= Enum ordinals (Cycle 23) ==============================*/
/*  Stable ordinals for the enums most-commonly referenced by the C ABI.  */
/*  These match the declaration order in the corresponding Kotlin source   */
/*  files. If a new ordinal is added in the middle of an enum, the C ABI   */
/*  breaks — always append, never insert.                                   */

/* com.TTT.PipeContextProtocol.Transport */
#define TPIPE_TRANSPORT_AUTO        0
#define TPIPE_TRANSPORT_STDIO       1
#define TPIPE_TRANSPORT_TPIPE       2
#define TPIPE_TRANSPORT_HTTP        3
#define TPIPE_TRANSPORT_PYTHON      4
#define TPIPE_TRANSPORT_KOTLIN      5
#define TPIPE_TRANSPORT_JAVASCRIPT  6
#define TPIPE_TRANSPORT_UNKNOWN     7

/* com.TTT.Debug.TraceFormat */
#define TPIPE_TRACE_FORMAT_JSON     0
#define TPIPE_TRACE_FORMAT_HTML     1
#define TPIPE_TRACE_FORMAT_MARKDOWN 2
#define TPIPE_TRACE_FORMAT_CONSOLE  3

/* com.TTT.Debug.TraceDetailLevel */
#define TPIPE_TRACE_DETAIL_MINIMAL  0
#define TPIPE_TRACE_DETAIL_NORMAL   1
#define TPIPE_TRACE_DETAIL_VERBOSE  2
#define TPIPE_TRACE_DETAIL_DEBUG    3

/* com.TTT.Pipe.StreamingExecutionMode */
#define TPIPE_STREAMING_MODE_SEQUENTIAL  0
#define TPIPE_STREAMING_MODE_CONCURRENT  1

/* com.TTT.P2P.P2PConcurrencyMode */
#define TPIPE_P2P_CONCURRENCY_SHARED    0
#define TPIPE_P2P_CONCURRENCY_ISOLATED   1

/* com.TTT.Pipeline.PumpStationPausePhase — 11 ordinals */
#define TPIPE_PAUSE_PHASE_BEFORE_JUDGE              0
#define TPIPE_PAUSE_PHASE_AFTER_JUDGE               1
#define TPIPE_PAUSE_PHASE_BEFORE_DISPATCH           2
#define TPIPE_PAUSE_PHASE_AFTER_DISPATCH            3
#define TPIPE_PAUSE_PHASE_BEFORE_PATH_SAFETY         4
#define TPIPE_PAUSE_PHASE_BEFORE_PATH_EXECUTION      5
#define TPIPE_PAUSE_PHASE_AFTER_PATH_EXECUTION       6
#define TPIPE_PAUSE_PHASE_BEFORE_MEMORY_UPDATE       7
#define TPIPE_PAUSE_PHASE_BEFORE_COMPACTION          8
#define TPIPE_PAUSE_PHASE_BEFORE_GOAL_VALIDATION     9
#define TPIPE_PAUSE_PHASE_BEFORE_EXIT              10

/* com.TTT.PipeContextProtocol.StdioExecutionMode */
#define TPIPE_STDIO_MODE_ONE_SHOT      0
#define TPIPE_STDIO_MODE_INTERACTIVE   1
#define TPIPE_STDIO_MODE_CONNECT       2
#define TPIPE_STDIO_MODE_BUFFER_REPLAY 3

/* com.TTT.Enums.ContextWindowSettings (Cycle 40: fix) */
#define TPIPE_CTX_WINDOW_TRUNCATE_TOP     0
#define TPIPE_CTX_WINDOW_TRUNCATE_BOTTOM  1
#define TPIPE_CTX_WINDOW_TRUNCATE_MIDDLE  2

/*============================================= Additional enum ordinals (Cycle 40) =======================*/
/*  27 enums that were either missing from the header or had wrong names
 *  (Cycle 23 only shipped ~10 enum defines; the remaining 25+ were
 *  ordinal-only). The audit at cycle 39 found:
 *    - ContextWindowSettings previously named DEFAULT/COMPACTION/TRUNCATION
 *      but the actual enum is TruncateTop/TruncateBottom/TruncateMiddle.
 *      Fixed above.
 *    - The enums below were referenced by ordinal in accessors but had no
 *      symbolic name available to C clients. Adding them now.
 *  Each define set must match the declaration order in the Kotlin source. */

/* com.TTT.Enums.ProviderName */
#define TPIPE_PROVIDER_AWS         0
#define TPIPE_PROVIDER_NAI         1
#define TPIPE_PROVIDER_GEMINI      2
#define TPIPE_PROVIDER_GPT         3
#define TPIPE_PROVIDER_OLLAMA      4
#define TPIPE_PROVIDER_OPEN_ROUTER 5

/* com.TTT.Enums.PromptMode */
#define TPIPE_PROMPT_MODE_SINGLE      0
#define TPIPE_PROMPT_MODE_CHAT        1
#define TPIPE_PROMPT_MODE_INTERNAL    2

/* com.TTT.Enums.SummaryMode */
#define TPIPE_SUMMARY_MODE_APPEND     0
#define TPIPE_SUMMARY_MODE_REGENERATE 1

/* com.TTT.Enums.PipeRole */
#define TPIPE_PIPE_ROLE_DECISION      0
#define TPIPE_PIPE_ROLE_PREPROCESSOR  1
#define TPIPE_PIPE_ROLE_POSTPROCESSOR 2
#define TPIPE_PIPE_ROLE_CONTEXT_LOADER 3
#define TPIPE_PIPE_ROLE_VALIDATOR     4
#define TPIPE_PIPE_ROLE_OTHER         5

/* com.TTT.Enums.SystemContextInjectionPoint */
#define TPIPE_CTX_INJECT_BEGINNING 0
#define TPIPE_CTX_INJECT_MIDDLE    1
#define TPIPE_CTX_INJECT_FOOTER    2

/* com.TTT.Pipe.PipeTimeoutStrategy */
#define TPIPE_TIMEOUT_STRATEGY_FAIL         0
#define TPIPE_TIMEOUT_STRATEGY_RETRY        1
#define TPIPE_TIMEOUT_STRATEGY_CUSTOM_LOGIC 2

/* com.TTT.P2P.P2PDescriptor.ContextProtocol */
#define TPIPE_CONTEXT_PROTOCOL_PCP      0
#define TPIPE_CONTEXT_PROTOCOL_MCP      1
#define TPIPE_CONTEXT_PROTOCOL_PROVIDER 2
#define TPIPE_CONTEXT_PROTOCOL_NONE     3

/* com.TTT.P2P.P2PDescriptor.SupportedContentTypes */
#define TPIPE_CONTENT_TYPE_TEXT        0
#define TPIPE_CONTENT_TYPE_IMAGE       1
#define TPIPE_CONTENT_TYPE_VIDEO       2
#define TPIPE_CONTENT_TYPE_AUDIO       3
#define TPIPE_CONTENT_TYPE_APPLICATION 4
#define TPIPE_CONTENT_TYPE_OTHER       5
#define TPIPE_CONTENT_TYPE_NONE        6

/* com.TTT.P2P.P2PDescriptor.InputSchema */
#define TPIPE_INPUT_SCHEMA_PLAIN_TEXT 0
#define TPIPE_INPUT_SCHEMA_JSON       1
#define TPIPE_INPUT_SCHEMA_XML        2
#define TPIPE_INPUT_SCHEMA_HTML       3
#define TPIPE_INPUT_SCHEMA_CSV        4
#define TPIPE_INPUT_SCHEMA_TSV        5
#define TPIPE_INPUT_SCHEMA_YAML       6
#define TPIPE_INPUT_SCHEMA_MARKDOWN   7
#define TPIPE_INPUT_SCHEMA_BYTES      8
#define TPIPE_INPUT_SCHEMA_OTHER      9
#define TPIPE_INPUT_SCHEMA_NONE      10

/* com.TTT.Pipeline.Junction.DiscussionStrategy */
#define TPIPE_DISCUSSION_SIMULTANEOUS  0
#define TPIPE_DISCUSSION_CONVERSATIONAL 1
#define TPIPE_DISCUSSION_ROUND_ROBIN    2

/* com.TTT.Pipeline.DistributionGrid.PeerDiscoveryMode */
#define TPIPE_DG_DISCOVERY_EXPLICIT_ONLY 0
#define TPIPE_DG_DISCOVERY_REGISTRY_ONLY 1
#define TPIPE_DG_DISCOVERY_HYBRID        2

/* com.TTT.Pipeline.DistributionGrid.DirectiveKind */
#define TPIPE_DG_DIRECTIVE_RUN_LOCAL_WORKER    0
#define TPIPE_DG_DIRECTIVE_HAND_OFF_TO_PEER    1
#define TPIPE_DG_DIRECTIVE_RETURN_TO_SENDER    2
#define TPIPE_DG_DIRECTIVE_RETURN_TO_ORIGIN    3
#define TPIPE_DG_DIRECTIVE_RETURN_TO_TRANSPORT 4
#define TPIPE_DG_DIRECTIVE_RETRY_SAME_PEER     5
#define TPIPE_DG_DIRECTIVE_TRY_ALTERNATE_PEER  6
#define TPIPE_DG_DIRECTIVE_REJECT              7
#define TPIPE_DG_DIRECTIVE_TERMINATE           8

/* com.TTT.Pipeline.DistributionGrid.OutcomeStatus */
#define TPIPE_DG_OUTCOME_SUCCESS  0
#define TPIPE_DG_OUTCOME_FAILURE  1
#define TPIPE_DG_OUTCOME_REJECTED 2

/* com.TTT.Pipeline.DistributionGrid.FailureKind */
#define TPIPE_DG_FAILURE_HANDSHAKE_REJECTED   0
#define TPIPE_DG_FAILURE_SESSION_REJECTED     1
#define TPIPE_DG_FAILURE_TRUST_REJECTED       2
#define TPIPE_DG_FAILURE_POLICY_REJECTED      3
#define TPIPE_DG_FAILURE_ROUTING_FAILURE      4
#define TPIPE_DG_FAILURE_WORKER_FAILURE       5
#define TPIPE_DG_FAILURE_TRANSPORT_FAILURE    6
#define TPIPE_DG_FAILURE_VALIDATION_FAILURE   7
#define TPIPE_DG_FAILURE_DURABILITY_FAILURE   8
#define TPIPE_DG_FAILURE_UNKNOWN              9

/* com.TTT.Pipeline.DistributionGrid.ReturnMode */
#define TPIPE_DG_RETURN_TO_SENDER         0
#define TPIPE_DG_RETURN_TO_ORIGIN         1
#define TPIPE_DG_RETURN_TO_TRANSPORT      2
#define TPIPE_DG_RETURN_AFTER_LOCAL_WORK  3
#define TPIPE_DG_RETURN_FAILURE_UPSTREAM  4

/* com.TTT.Pipeline.PumpStation.Status */
#define TPIPE_PS_STATUS_NOT_STARTED         0
#define TPIPE_PS_STATUS_RUNNING             1
#define TPIPE_PS_STATUS_WAITING_ON_BACKGROUND 2
#define TPIPE_PS_STATUS_SUSPENDED           3
#define TPIPE_PS_STATUS_COMPLETED           4
#define TPIPE_PS_STATUS_FAILED              5
#define TPIPE_PS_STATUS_TERMINATED          6

/* com.TTT.Pipeline.PumpStation.Phase */
#define TPIPE_PS_PHASE_PRE_INIT         0
#define TPIPE_PS_PHASE_HEALTH_CHECK     1
#define TPIPE_PS_PHASE_JUDGE            2
#define TPIPE_PS_PHASE_DISPATCH         3
#define TPIPE_PS_PHASE_PATH_SAFETY      4
#define TPIPE_PS_PHASE_PATH_EXECUTION   5
#define TPIPE_PS_PHASE_PATH_VALIDATION  6
#define TPIPE_PS_PHASE_INTERVENTION     7
#define TPIPE_PS_PHASE_FOREGROUND_AGENTS 8
#define TPIPE_PS_PHASE_MEMORY_UPDATE    9
#define TPIPE_PS_PHASE_COMPACTION      10
#define TPIPE_PS_PHASE_SAFE_PRUNE      11
#define TPIPE_PS_PHASE_SAFE_PRUNE_DRY_RUN 12
#define TPIPE_PS_PHASE_GOAL_VALIDATION 13
#define TPIPE_PS_PHASE_EXIT            14

/* com.TTT.Pipeline.PumpStation.Error */
#define TPIPE_PS_ERROR_UNKNOWN_PATH              0
#define TPIPE_PS_ERROR_INVALID_PATH_REQUEST      1
#define TPIPE_PS_ERROR_DISPATCH_JSON_REPAIR_FAILED 2
#define TPIPE_PS_ERROR_PATH_EXECUTION_EXCEPTION  3
#define TPIPE_PS_ERROR_PATH_TIMEOUT              4
#define TPIPE_PS_ERROR_TOKEN_BUDGET_EXCEEDED     5
#define TPIPE_PS_ERROR_MEMORY_BLOWOUT            6
#define TPIPE_PS_ERROR_KILL_SWITCH_TRIPPED       7
#define TPIPE_PS_ERROR_MAX_TURNS_EXCEEDED        8
#define TPIPE_PS_ERROR_LOOP_GUARD_TRIGGERED      9
#define TPIPE_PS_ERROR_P2P_REQUEST_INVALID      10
#define TPIPE_PS_ERROR_INIT_NOT_CALLED          11
#define TPIPE_PS_ERROR_COMPACTION_INFLATED      12
#define TPIPE_PS_ERROR_COMPACTION_ROLLED_BACK  13

/* com.TTT.Pipeline.PumpStation.ExitReason */
#define TPIPE_PS_EXIT_JUDGE_COMPLETE          0
#define TPIPE_PS_EXIT_PASS_SIGNAL             1
#define TPIPE_PS_EXIT_TERMINATE_SIGNAL        2
#define TPIPE_PS_EXIT_MAX_TURNS_HIT           3
#define TPIPE_PS_EXIT_KILL_SWITCH_TRIPPED     4
#define TPIPE_PS_EXIT_LOOP_GUARD_TRIPPED      5
#define TPIPE_PS_EXIT_GOAL_VALIDATION_FAILED  6
#define TPIPE_PS_EXIT_INTERVENTION_TERMINATED 7
#define TPIPE_PS_EXIT_ERROR                   8

/* com.TTT.Pipeline.PumpStation.PathRiskLevel */
#define TPIPE_PATH_RISK_LOW    0
#define TPIPE_PATH_RISK_MEDIUM 1
#define TPIPE_PATH_RISK_HIGH   2

/* com.TTT.Pipeline.PumpStation.SafePruneStrategy */
#define TPIPE_SAFE_PRUNE_REPLACE_WITH_SUMMARY_REF 0
#define TPIPE_SAFE_PRUNE_DROP_PURE_ECHOES         1
#define TPIPE_SAFE_PRUNE_COLLAPSE_TOOL_CALL_RESULTS 2
#define TPIPE_SAFE_PRUNE_DEDUPLICATE_BY_HASH      3
#define TPIPE_SAFE_PRUNE_STRIP_LONG_TOOL_ARGUMENTS 4
#define TPIPE_SAFE_PRUNE_METADATA_ONLY_COMPRESSION 5

/* com.TTT.Context.ConverseRole */
#define TPIPE_CONVERSE_ROLE_DEVELOPER     0
#define TPIPE_CONVERSE_ROLE_SYSTEM        1
#define TPIPE_CONVERSE_ROLE_USER          2
#define TPIPE_CONVERSE_ROLE_SUPERVISOR    3
#define TPIPE_CONVERSE_ROLE_AGENT         4
#define TPIPE_CONVERSE_ROLE_ASSISTANT     5
#define TPIPE_CONVERSE_ROLE_TOOL_RESPONSE 6
#define TPIPE_CONVERSE_ROLE_PCP_RESPONSE  7
#define TPIPE_CONVERSE_ROLE_MCP_RESPONSE  8
#define TPIPE_CONVERSE_ROLE_HARNESS       9

/* com.TTT.Context.StorageMode */
#define TPIPE_STORAGE_MODE_MEMORY_ONLY    0
#define TPIPE_STORAGE_MODE_MEMORY_AND_DISK 1
#define TPIPE_STORAGE_MODE_DISK_ONLY      2
#define TPIPE_STORAGE_MODE_DISK_WITH_CACHE 3

/* com.TTT.Context.StorageMetadata.EvictionPolicy */
#define TPIPE_EVICTION_LRU     0
#define TPIPE_EVICTION_LFU     1
#define TPIPE_EVICTION_FIFO    2
#define TPIPE_EVICTION_MANUAL  3

/* com.TTT.Context.MemoryErrorType */
#define TPIPE_MEMORY_ERROR_AUTH          0
#define TPIPE_MEMORY_ERROR_BAD_REQUEST   1
#define TPIPE_MEMORY_ERROR_NOT_FOUND     2
#define TPIPE_MEMORY_ERROR_CONFLICT      3
#define TPIPE_MEMORY_ERROR_TRANSPORT     4
#define TPIPE_MEMORY_ERROR_SERIALIZATION 5
#define TPIPE_MEMORY_ERROR_SERVER        6
#define TPIPE_MEMORY_ERROR_UNKNOWN       7

/* com.TTT.Pipeline.JunctionMemoryRole */
#define TPIPE_JUNCTION_MEMORY_DISCUSSION_PARTICIPANT 0
#define TPIPE_JUNCTION_MEMORY_DISCUSSION_MODERATOR   1
#define TPIPE_JUNCTION_MEMORY_WORKFLOW_PLANNER       2
#define TPIPE_JUNCTION_MEMORY_WORKFLOW_ACTOR         3
#define TPIPE_JUNCTION_MEMORY_WORKFLOW_VERIFIER      4
#define TPIPE_JUNCTION_MEMORY_WORKFLOW_ADJUSTER      5
#define TPIPE_JUNCTION_MEMORY_WORKFLOW_OUTPUT        6

/* com.TTT.Pipeline.LorebookOperation */
#define TPIPE_LOREBOOK_OP_MERGE   0
#define TPIPE_LOREBOOK_OP_REPLACE 1

/* com.TTT.Context.Dictionary.BinaryEstimationMode (Cycle 41) */
#define TPIPE_BEM_PER_ENCODER_RULE  0
#define TPIPE_BEM_PER_MIME_TYPE     1
#define TPIPE_BEM_EXTERNAL_ENCODER  2
#define TPIPE_BEM_HYBRID            3

/* com.TTT.Pipe.TruncationSettings (within Pipe) — MultiPageBudgetStrategy */
#define TPIPE_MPBS_EQUAL_SPLIT     0
#define TPIPE_MPBS_WEIGHTED_SPLIT  1
#define TPIPE_MPBS_PRIORITY_FILL  2
#define TPIPE_MPBS_DYNAMIC_FILL   3
#define TPIPE_MPBS_DYNAMIC_SIZE_FILL 4

/* com.TTT.Pipeline.PumpStationConcurrencyMode */
#define TPIPE_PS_CONCURRENCY_ASYNC    0
#define TPIPE_PS_CONCURRENCY_BLOCKING 1

/* com.TTT.Pipeline.PumpStationMemoryManagementMode */
#define TPIPE_PS_MEM_MGMT_COMPACTION 0
#define TPIPE_PS_MEM_MGMT_TRUNCATION 1
#define TPIPE_PS_MEM_MGMT_HYBRID     2

/* com.TTT.Pipeline.PumpStationCompactionStrategy */
#define TPIPE_PS_COMPACTION_WHOLE   0
#define TPIPE_PS_COMPACTION_CHUNKED 1
#define TPIPE_PS_COMPACTION_HYBRID  2

/* com.TTT.Pipeline.PumpStationJudgeRunMode */
#define TPIPE_PS_JUDGE_ALWAYS          0
#define TPIPE_PS_JUDGE_FLAG_TRIGGERED   1

/* com.TTT.Pipeline.PathExecutionShape */
#define TPIPE_PATH_SHAPE_SINGLE_PATH 0
#define TPIPE_PATH_SHAPE_MULTI_PATH  1

/* com.TTT.P2P.P2PError — error type ordinals (reused by P2PRejection) */
#define TPIPE_P2P_ERROR_JSON       1
#define TPIPE_P2P_ERROR_TRANSPORT  2
#define TPIPE_P2P_ERROR_PROMPT     3
#define TPIPE_P2P_ERROR_AUTH       4
#define TPIPE_P2P_ERROR_VALIDATION 5
#define TPIPE_P2P_ERROR_TIMEOUT    6

/* com.TTT.P2P.P2PHostedListingKind */
#define TPIPE_HOSTED_LISTING_AGENT         0
#define TPIPE_HOSTED_LISTING_GRID_NODE      1
#define TPIPE_HOSTED_LISTING_GRID_REGISTRY  2

/*============================================= Types ==============================================*/

typedef uint64_t tpipe_handle_t;
typedef uint64_t tpipe_callback_token_t;

/*============================================= Lifecycle ===========================================*/

/*
 * Initialize TPipe. Every @CEntryPoint method requires a per-thread
 * `graal_isolatethread_t*` context — obtain one with `graal_create_isolate`
 * before calling any other TPipe_* function.
 *
 * options_json: a JSON string with init options, or NULL for defaults.
 *   For cycle 1 the recognized fields are:
 *     "processName"   (string)  process name for ps/htop visibility
 *     "maxHandles"    (number)  handle registry capacity, default 65536
 *   Cycle 2 will add: enableRemoteMemory, enableTracing, maxStringLength.
 *
 * Returns TPIPE_OK on success, TPIPE_ERR_ALREADY_INITIALIZED on duplicate init.
 */
int TPipe_init(graal_isolatethread_t* thread, const char* options_json);

/* Shut down TPipe. Releases all live handles, clears the callback registry. */
int TPipe_shutdown(graal_isolatethread_t* thread);

/* Returns 1 if initialized, 0 if not. Cheap; safe before init. */
int TPipe_isInitialized(graal_isolatethread_t* thread);

/* Returns the ABI/TPipe version as "abiVersion/tpipeVersion". Host must not free. */
const char* TPipe_getVersion(graal_isolatethread_t* thread);

/* Returns the capability manifest as JSON. Host must not free. Safe before init. */
const char* TPipe_getCapabilities(graal_isolatethread_t* thread);

/*
 * Returns the most recent error in the current thread as a JSON string.
 * Returns empty string if no error has been set. Host must not free.
 */
const char* TPipe_getLastError(graal_isolatethread_t* thread);

/* Returns the symbolic name for an error code (e.g. "TPIPE_ERR_NOT_INITIALIZED"). */
const char* TPipe_errorString(graal_isolatethread_t* thread, int code);

/*============================================= Callback bridge =====================================*/

/*
 * Register a C function pointer for use as a TPipe callback.
 *   kind:      one of TPIPE_CALLBACK_KIND_*
 *   function:  raw function pointer (host-language-specific)
 *   user_data: opaque value the host will receive on every fire
 *
 * Returns a non-zero token on success, 0 on failure.
 */
tpipe_callback_token_t TPipe_RegisterLambda(graal_isolatethread_t* thread, int kind, void (*function)(void), void* user_data);

/*  Cycle 253: 1 new TPipe_UnregisterLambda entry point that completes
 *  the C ABI callback register/release pair.
 *
 *  TPipe_UnregisterLambda(token) returns 0 on success (the token was
 *  found and removed from the CallbackRegistry) or -2 if the token
 *  is unknown. Added so the C tests for cycles 189, 192, 193, 196,
 *  200, 207 (which had been commented out in cycle 251) can be
 *  re-enabled. */
int TPipe_UnregisterLambda(graal_isolatethread_t* thread, tpipe_callback_token_t token);

/* Release a previously registered callback. Returns 1 if found, 0 if not. */
int TPipe_ReleaseLambda(graal_isolatethread_t* thread, tpipe_callback_token_t token);

/*============================================= Pipe suspend-callback bridge (Cycle 55) ===========*/
/*  2 new exports: setCompletionCallbackToken and executeWithCompletionCallback. */
/*  The C side registers a STREAMING_TEXT callback via TPipe_RegisterLambda,        */
/*  sets it on a Pipe via setCompletionCallbackToken, then calls                   */
/*  executeWithCompletionCallback; the JVM side runs the pipe and fires the         */
/*  callback with the result text via the FFM Linker.downcallHandle.                 */

int TPipe_Pipe_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_executeWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe PIPE_COMPLETION bridge (Cycle 60) ==============*/
/*  2 new exports. The PIPE_COMPLETION callback fires with the pipe  */
/*  handle + a content handle wrapping the result:                   */
/*    void fn(uint64_t token, tpipe_handle_t pipe, tpipe_handle_t content) */
/*  The C side reads the result via TPipe_Content_getText. The      */
/*  content handle is released by the bridge when the callback       */
/*  returns — copy any data out first.                                */

int TPipe_Pipe_setPipeCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_executeWithPipeCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe VALIDATION bridge (Cycle 61) ==================*/
/*  2 new exports. The VALIDATION callback fires before pipe       */
/*  execution with a content handle wrapping the user prompt:      */
/*    int32_t fn(uint64_t token, tpipe_handle_t content)            */
/*  The C side returns 1 (valid) or 0 (invalid). 0 means           */
/*  TPIPE_ERR_VALIDATION_REJECTED (-204) is returned without        */
/*  running the pipe. If no validation token is registered, the    */
/*  bridge runs the pipe unconditionally.                            */

int TPipe_Pipe_setValidationCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_executeWithValidationCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe TRANSFORMATION bridge (Cycle 62) ==============*/
/*  2 new exports. The TRANSFORMATION callback fires before pipe */
/*  execution with a content handle wrapping the user prompt:    */
/*    tpipe_handle_t fn(uint64_t token, tpipe_handle_t content)   */
/*  The C side returns a NEW content handle (created via          */
/*  TPipe_Content_create + TPipe_Content_setText) with the        */
/*  transformed prompt. The bridge releases the returned handle  */
/*  after reading the text — the C side must NOT release it.      */
/*  If the C side returns 0 (null handle), the bridge returns    */
/*  -1 (UNKNOWN). If no transformation token is registered, the   */
/*  bridge runs the pipe with the original user prompt.           */

int TPipe_Pipe_setTransformationCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_executeWithTransformationCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe P2P_REQUEST bridge (Cycle 63) ==================*/
/*  2 new exports. The P2P_REQUEST callback fires with a        */
/*  request handle and returns a response handle:               */
/*    tpipe_handle_t fn(uint64_t token, tpipe_handle_t request) */
/*  Both handles are opaque — the C side is expected to read   */
/*  the request text (typically via TPipe_Content_getText),     */
/*  process it, and return a NEW content handle with the       */
/*  response text (via TPipe_Content_create +                  */
/*  TPipe_Content_setText).                                     */
/*                                                              */
/*  dispatchP2PRequestWithCallback returns the response handle  */
/*  (non-zero) on success, 0 on failure / no callback. The C   */
/*  side MUST release the request handle via the bridge's      */
/*  call (the bridge does it for you). The C side owns the     */
/*  response handle and must release it via                    */
/*  TPipe_Content_release.                                       */

tpipe_handle_t TPipe_Pipe_setP2PRequestCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
tpipe_handle_t TPipe_Pipe_dispatchP2PRequestWithCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t request_handle);

/*============================================= Pipe GENERIC bridge (Cycle 64) =====================*/
/*  2 new exports. The GENERIC callback fires with a raw        */
/*  byte payload:                                                */
/*    void fn(uint64_t token, const void* data, size_t len)      */
/*  The data is copied into a short-lived arena; the C side     */
/*  must read the bytes before returning. Useful for raw LLM    */
/*  tokens or any other opaque payload.                          */

int TPipe_Pipe_setGenericCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_fireGenericCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, const unsigned char* data, int data_len);

/*============================================= Pipeline suspend-callback bridge (Cycle 57) ========*/
/*  2 new exports. Mirrors the cycle 55 Pipe set but for Pipeline.      */

int TPipe_Pipeline_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_executeWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipeline PIPELINE_COMPLETION bridge (Cycle 60) =====*/
/*  2 new exports. The PIPELINE_COMPLETION callback fires with the   */
/*  pipeline handle + a content handle wrapping the result:          */
/*    void fn(uint64_t token, tpipe_handle_t pipeline, tpipe_handle_t content) */
/*  Mirrors cycle 60's PIPE_COMPLETION but for Pipeline.              */

int TPipe_Pipeline_setPipelineCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_executeWithPipelineCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Per-container callbacks (Cycle 59) ==============*/
/*  14 new exports: 2 per container (setCompletionCallbackToken +        */
/*  runWithCompletionCallback / executeWithCompletionCallback) for 7   */
/*  P2PInterface containers.                                              */

int TPipe_Manifold_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_runWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Junction_runWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Connector_executeWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_MultiConnector_executeWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Splitter_executeWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 161: 2 new TPipe_Splitter_setXxxCallback entry points closing
 *  the 2 deferred Splitter lambda fields:
 *  - TPipe_Splitter_setOnPipeLineFinishCallback
 *      onPipeLineFinish: (suspend (Splitter, Pipeline, MMC) -> Unit)?
 *      Reuses HANDLE_HANDLE_MMC_VOID_CALLBACK (kind 21). C signature:
 *        void fn(uint64_t token, long splitter_handle,
 *                long pipeline_handle, long mmc_handle)
 *  - TPipe_Splitter_setOnSplitterFinishCallback
 *      onSplitterFinish: (suspend (Splitter) -> Unit)?
 *      New HANDLE_VOID_CALLBACK (kind 24). C signature:
 *        void fn(uint64_t token, long splitter_handle)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. token = 0 clears the field. */

int TPipe_Splitter_setOnPipeLineFinishCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Splitter_setOnSplitterFinishCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 169: 2 new TPipe_Splitter_* entry points:
 *  - TPipe_Splitter_getTraceConfigHandle
 *      traceConfig: TraceConfig (private var) → TRACING_CONFIG
 *  - TPipe_Splitter_getSplitterId
 *      splitterId: String (private val, default = UUID)
 *      Returns the splitter's unique ID. */

tpipe_handle_t TPipe_Splitter_getTraceConfigHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getSplitterId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 162: 1 new TPipe_PumpStation_setOutputCaptureFunctionCallback
 *  entry point closing the deferred outputCaptureFunction lambda field
 *  on PumpStation's PathObject class.
 *
 *  outputCaptureFunction: (suspend (MultimodalContent) -> Unit)?
 *    Reuses existing VOID_MMC_CALLBACK (kind 12). C signature:
 *      void fn(uint64_t token, long mmc_handle)
 *
 *  The Kotlin side binds the callback to every PathObject in the
 *  PumpStation's pathList and reservePaths maps.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. token = 0 clears the field. */

int TPipe_PumpStation_setOutputCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 168: 1 new TPipe_PumpStation_setRevealWhenCallback entry
 *  point closing the deferred revealWhen field on PumpStation.
 *
 *  revealWhen: (taskState, externalContext) -> Boolean
 *    New INT_STRING_BOOL_CALLBACK (kind 25). C signature:
 *      int32_t fn(uint64_t token, int32_t task_state_ordinal,
 *                  const char* context_json, size_t context_len)
 *
 *  The MutableMap<String, Any> is serialized as a JSON string on
 *  the Kotlin side. The C side parses the JSON to read the context.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. token = 0 clears the field. */

int TPipe_PumpStation_setRevealWhenCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 163: 11 new TPipe_P2PHostedRegistryPolicySettings_* entry
 *  points covering all 7 fields of P2PHostedRegistryPolicySettings.
 *  The 2 lambda fields use existing CallbackKinds (8 BOOL_STRING,
 *  11 STRING_STRING) — no new CallbackKind needed.
 *
 *  Fields:
 *   - requireAuthForRead    (Boolean)        → bool get/set
 *   - requireAuthForWrite   (Boolean)        → bool get/set
 *   - allowAnonymousPublish (Boolean)        → bool get/set
 *   - operatorRefs          (MutableSet<String>)        → JSON get/set
 *   - allowedKinds          (MutableSet<P2PHostedListingKind>) → JSON get/set
 *   - authMechanism         (suspend (String) -> Boolean)  → Lambda FFI
 *   - principalResolver     (suspend (String) -> String)   → Lambda FFI
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when P2P feature
 *  is disabled. The bool/set JSON setters take a JSON-encoded value. */

tpipe_handle_t TPipe_P2PHostedRegistryPolicySettings_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryPolicySettings_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryPolicySettings_getRequireAuthForRead(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryPolicySettings_setRequireAuthForRead(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PHostedRegistryPolicySettings_getRequireAuthForWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryPolicySettings_setRequireAuthForWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PHostedRegistryPolicySettings_getAllowAnonymousPublish(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryPolicySettings_setAllowAnonymousPublish(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

int TPipe_P2PHostedRegistryPolicySettings_getOperatorRefsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryPolicySettings_setOperatorRefsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PHostedRegistryPolicySettings_getAllowedKindsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryPolicySettings_setAllowedKindsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

int TPipe_P2PHostedRegistryPolicySettings_setAuthMechanismCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_P2PHostedRegistryPolicySettings_setPrincipalResolverCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_runWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_runWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe ===============================================*/

tpipe_handle_t TPipe_Pipe_create(graal_isolatethread_t* thread);
int TPipe_Pipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_Pipe_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt);
int TPipe_Pipe_getSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt);
int TPipe_Pipe_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getResultText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Pipe TruncationSettings (Cycle 6) =====================*/

int TPipe_Pipe_getMultiplyWindowSizeBy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setMultiplyWindowSizeBy(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getNonWordSplitCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setNonWordSplitCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_isFavorWholeWords(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setFavorWholeWords(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_isSplitForNonWordChar(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setSplitForNonWordChar(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_isCountSubWordsInFirstWord(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setCountSubWordsInFirstWord(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_isCountOnlyFirstWordFound(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setCountOnlyFirstWordFound(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
/* Returns/sets the MultiPageBudgetStrategy ordinal. 0=EQUAL_SPLIT, 1=WEIGHTED_SPLIT, 2=PRIORITY_FILL, 3=DYNAMIC_FILL, 4=DYNAMIC_SIZE_FILL */
int TPipe_Pipe_getMultiPageBudgetStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setMultiPageBudgetStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/*============================================= Pipeline ===========================================*/

tpipe_handle_t TPipe_Pipeline_create(graal_isolatethread_t* thread);
int TPipe_Pipeline_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_Pipeline_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_add(graal_isolatethread_t* thread, tpipe_handle_t pipeline_handle, tpipe_handle_t pipe_handle);
int TPipe_Pipeline_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getResultText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Pipeline runtime state (Cycle 32) ===========================*/

int TPipe_Pipeline_getInputTokensSpent(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getOutputTokensSpent(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getDecisionPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getLastDecisionPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Pipeline_getLastFailedPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_hasLastError(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getPipeMetadataCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getUpdateGlobalContext(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= MemoryIntrospectionConfig (Cycle 13) ==========*/

tpipe_handle_t TPipe_MemoryIntrospectionConfig_create(graal_isolatethread_t* thread);
int TPipe_MemoryIntrospectionConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryIntrospectionConfig_addPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_MemoryIntrospectionConfig_removePageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_MemoryIntrospectionConfig_clearPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryIntrospectionConfig_getPageKeyCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryIntrospectionConfig_getAllowPageCreation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryIntrospectionConfig_setAllowPageCreation(graal_isolatethread_t* thread, tpipe_handle_t handle, int allowed);
int TPipe_MemoryIntrospectionConfig_getAllowRead(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryIntrospectionConfig_setAllowRead(graal_isolatethread_t* thread, tpipe_handle_t handle, int allowed);
int TPipe_MemoryIntrospectionConfig_getAllowWrite(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryIntrospectionConfig_setAllowWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, int allowed);

/*============================================= DistributionGrid (Cycle 12) =============================*/

tpipe_handle_t TPipe_DistributionGrid_create(graal_isolatethread_t* thread);
int TPipe_DistributionGrid_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* PeerDiscoveryMode ordinals: 0=STATIC, 1=MDNS, 2=BOOTSTRAP, 3=HYBRID */
int TPipe_DistributionGrid_setDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_DistributionGrid_getDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_removePeer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* peer_key);

/*============================================= Flow control (Cycle 11) =============================*/

/* Connector: a key-routed dispatch table. The C side stores Pipeline handles under string keys. */
tpipe_handle_t TPipe_Connector_create(graal_isolatethread_t* thread);
int TPipe_Connector_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_add(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, const char* key, tpipe_handle_t pipeline_handle);
tpipe_handle_t TPipe_Connector_get(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, const char* key);
int TPipe_Connector_setDefaultPath(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, const char* key);

/*============================================= Connector / Splitter / MultiConnector read-only (Cycle 31) ===*/

int TPipe_Connector_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Connector_getBranchCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_getBranchKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Connector_getLastConnection(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Connector_getTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Splitter_getContentCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getChildPipelinesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Splitter_getChildTraceIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MultiConnector_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MultiConnector_getConnectorCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_getConnectorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/* Splitter: fan-out executor. Add content under a key + add child pipelines, then flush() to clear results. */
tpipe_handle_t TPipe_Splitter_create(graal_isolatethread_t* thread);
int TPipe_Splitter_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_addContent(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, const char* key, tpipe_handle_t content_handle);
int TPipe_Splitter_addPipeline(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, const char* key, tpipe_handle_t pipeline_handle);
int TPipe_Splitter_flush(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle);

/* MultiConnector: orchestrator of multiple Connectors with a configurable execution mode. */
/* ExecutionMode: 0=SEQUENTIAL, 1=PARALLEL, 2=FALLBACK */
tpipe_handle_t TPipe_MultiConnector_create(graal_isolatethread_t* thread);
int TPipe_MultiConnector_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_add(graal_isolatethread_t* thread, tpipe_handle_t multi_handle, tpipe_handle_t connector_handle);
int TPipe_MultiConnector_setMode(graal_isolatethread_t* thread, tpipe_handle_t multi_handle, int ordinal);

/*============================================= P2P core types (Cycle 10) =============================*/

tpipe_handle_t TPipe_P2PDescriptor_create(graal_isolatethread_t* thread);
int TPipe_P2PDescriptor_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_getAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_P2PDescriptor_getAgentDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setAgentDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* desc);
int TPipe_P2PDescriptor_getContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int size);
int TPipe_P2PDescriptor_getInputPromptSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setInputPromptSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* schema);

/*============================================= P2PDescriptor.contextProtocolSchema (Cycle 73) ===*/
/*  2 new exports. The optional schema-of-schema field was missing  */
/*  from the cycle-43 P2PDescriptor per-field accessors.             */

int TPipe_P2PDescriptor_getContextProtocolSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setContextProtocolSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* schema);

tpipe_handle_t TPipe_P2PRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* Set the request prompt by copying the content at contentHandle. The C side retains ownership of contentHandle. */
int TPipe_P2PRequest_setPrompt(graal_isolatethread_t* thread, tpipe_handle_t request_handle, tpipe_handle_t content_handle);
/* Get the request prompt as a NEW content handle. The C side must release it. */
tpipe_handle_t TPipe_P2PRequest_getPrompt(graal_isolatethread_t* thread, tpipe_handle_t request_handle);
int TPipe_P2PRequest_getAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* auth);
int TPipe_P2PRequest_getContextExplanationMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setContextExplanationMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* msg);

tpipe_handle_t TPipe_P2PResponse_create(graal_isolatethread_t* thread);
int TPipe_P2PResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PResponse_setOutput(graal_isolatethread_t* thread, tpipe_handle_t response_handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_P2PResponse_getOutput(graal_isolatethread_t* thread, tpipe_handle_t response_handle);
int TPipe_Manifold_getManagerTokenBudget_userPromptSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getManagerTokenBudget_maxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getManagerTokenBudget_reasoningBudget(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getManagerTokenBudget_contextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= TokenBudgetSettings (Cycle 9) =============================*/

tpipe_handle_t TPipe_TokenBudgetSettings_create(graal_isolatethread_t* thread);
int TPipe_TokenBudgetSettings_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* The (value, has_value) signature: has_value=0 clears the field (sets to null), has_value=1 sets it. */
int TPipe_TokenBudgetSettings_setUserPromptSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_TokenBudgetSettings_getUserPromptSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setMaxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_TokenBudgetSettings_getMaxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setReasoningBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_TokenBudgetSettings_getReasoningBudget(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_TokenBudgetSettings_getContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_TokenBudgetSettings_getTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setMultiPageBudgetStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_TokenBudgetSettings_getMultiPageBudgetStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Junction (Cycle 8) =========================================*/

tpipe_handle_t TPipe_Junction_create(graal_isolatethread_t* thread);
int TPipe_Junction_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* DiscussionStrategy ordinals: 0=SIMULTANEOUS, 1=CONVERSATIONAL, 2=ROUND_ROBIN */
int TPipe_Junction_setStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Junction_simultaneous(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_conversational(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_roundRobin(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_setRounds(graal_isolatethread_t* thread, tpipe_handle_t handle, int rounds);
int TPipe_Junction_setMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, int depth);
int TPipe_Junction_setModeratorIntervention(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);

/*============================================= Junction strategy + moderator intervention getters (Cycle 78) ===*/
/*  2 new exports. Getters for the strategy and moderator-intervention */
/*  setters that the C ABI already has.                                  */

int TPipe_Junction_getStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_isModeratorInterventionEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_setVotingThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle, double threshold);
int TPipe_Junction_pause(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_resume(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_enableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_disableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_clearTrace(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Junction read-only bindings (Cycle 30) =====================*/

int TPipe_Junction_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Junction_getParentP2PInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getContainerObjectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getWorkflowRecipeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getIsPaused(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getModeratorInterventionEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getActiveBindingRolesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getParticipantNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= DistributionGrid read-only bindings (Cycle 30) =============*/

int TPipe_DistributionGrid_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_DistributionGrid_getParentP2PInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getContainerObjectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getMaxHops(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGrid_getRpcTimeoutMillis(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getMaxSessionDurationSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getRoutingPolicyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getMemoryPolicyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getRegistryMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= DistributionGridRegistryMetadata (Cycle 75) ==*/
/*  14 new exports: setRegistryMetadataJson, per-field setters/getters */
/*  for the 6 scalar fields, and a clear method.                     */

int TPipe_DistributionGrid_setRegistryMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_DistributionGrid_getRegistryMetadataRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_setRegistryMetadataRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGrid_getRegistryMetadataTrustDomainId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_setRegistryMetadataTrustDomainId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGrid_isRegistryMetadataBootstrapTrusted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_setRegistryMetadataBootstrapTrusted(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_DistributionGrid_isRegistryMetadataLeaseRequired(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_setRegistryMetadataLeaseRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_DistributionGrid_getRegistryMetadataDefaultLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_setRegistryMetadataDefaultLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_DistributionGrid_getRegistryMetadataMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_setRegistryMetadataMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_DistributionGrid_clearRegistryMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getTrustVerifierClassName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_hasRouterBinding(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_hasWorkerBinding(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getLocalPeerCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getExternalPeerCount(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Manifold (Cycle 7) =========================================*/

tpipe_handle_t TPipe_Manifold_create(graal_isolatethread_t* thread);
int TPipe_Manifold_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_Manifold_setMaxLoopIterations(graal_isolatethread_t* thread, tpipe_handle_t handle, int limit, int has_limit);
int TPipe_Manifold_getMaxLoopIterations(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_hasLoopLimit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int size);
int TPipe_Manifold_getContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Manifold_getTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setManagerTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t manifold_handle, tpipe_handle_t budget_handle);
int TPipe_Manifold_isManagerBudgetControlEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getInitialUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setInitialUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt);

/*============================================= Content (Cycle 3 + 4) =================================*/

/* BinaryContent variant ordinals (return value of TPipe_Content_getBinaryVariant) */
#define TPIPE_CONTENT_VARIANT_BYTES            0
#define TPIPE_CONTENT_VARIANT_BASE64           1
#define TPIPE_CONTENT_VARIANT_CLOUD_REFERENCE   2
#define TPIPE_CONTENT_VARIANT_TEXT_DOCUMENT     3

tpipe_handle_t TPipe_Content_create(graal_isolatethread_t* thread);
int TPipe_Content_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_setText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Content_getText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_addBinary(graal_isolatethread_t* thread, tpipe_handle_t handle, const unsigned char* bytes, int byte_count, const char* mime_type, const char* filename);
int TPipe_Content_getContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_setContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* context_json);
int TPipe_Content_getMiniBankContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_setMiniBankContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* mini_bank_json);
int TPipe_Content_getToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_setToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* tools_json);
int TPipe_Content_getBinaryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_getBinaryVariant(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_Content_getBinaryMime(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_Content_getBinaryFilename(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_Content_getBinaryByteSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_Content_getBinaryBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);

/*============================================= ContextWindow (Cycle 3 + 4) ===========================*/

tpipe_handle_t TPipe_Context_create(graal_isolatethread_t* thread);
int TPipe_Context_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_addElement(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Context_getElementCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_addLoreBook(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* value, int weight);
int TPipe_Context_getLoreBookValue(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_Context_getLoreBookWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_Context_getLoreBookKeyCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_getLoreBookKeyAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_Context_removeLoreBook(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);

/*============================================= LoreBook setters + new fields (Cycle 66) =======*/
/*  9 new exports. The original cycle-4 API had getters for value/  */
/*  weight but no setters, and the 3 newer fields (linkedKeys,       */
/*  aliasKeys, requiredKeys) were never exposed. This cycle adds    */
/*  setValue/setWeight, get/set for the 3 fields as JSON arrays,    */
/*  and combineValue.                                                */

int TPipe_Context_setLoreBookValue(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* value);
int TPipe_Context_setLoreBookWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, int weight);
int TPipe_Context_loreBookGetLinkedKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_Context_loreBookSetLinkedKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* json);
int TPipe_Context_loreBookGetAliasKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_Context_loreBookSetAliasKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* json);
int TPipe_Context_loreBookGetRequiredKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_Context_loreBookSetRequiredKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* json);
int TPipe_Context_loreBookCombineValue(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* other_key);
int TPipe_Context_getContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_canSelectLoreBookKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);

/*============================================= MiniBank (Cycle 5) =====================================*/

tpipe_handle_t TPipe_MiniBank_create(graal_isolatethread_t* thread);
int TPipe_MiniBank_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* Moves ownership of the context at contextHandle into the minibank under pageKey.
 * After this call, contextHandle is no longer valid in the handle registry. */
int TPipe_MiniBank_addPage(graal_isolatethread_t* thread, tpipe_handle_t minibank_handle, const char* page_key, tpipe_handle_t context_handle);
int TPipe_MiniBank_getPageCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MiniBank_getPageKeyAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
/* Returns a new contextHandle for the page at pageKey. The minibank retains
 * ownership; the C side must release the returned handle. Returns 0 on failure. */
tpipe_handle_t TPipe_MiniBank_getPage(graal_isolatethread_t* thread, tpipe_handle_t minibank_handle, const char* page_key);
int TPipe_MiniBank_removePage(graal_isolatethread_t* thread, tpipe_handle_t minibank_handle, const char* page_key);

/*============================================= ConverseHistory (Cycle 3) ==============================*/

tpipe_handle_t TPipe_ConverseHistory_create(graal_isolatethread_t* thread);
int TPipe_ConverseHistory_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* role: 0 = system, 1 = user, 2 = assistant, 3 = agent (matches ConverseRole ordinals) */
int TPipe_ConverseHistory_add(graal_isolatethread_t* thread, tpipe_handle_t handle, int role, const char* text);

/*============================================= PumpStation (Cycle 14) =====================================*/
/*  PumpStationPausePhase ordinals:                                                  */
/*    0=BeforeJudge, 1=AfterJudge, 2=BeforeDispatch, 3=AfterDispatch,                */
/*    4=BeforePathSafety, 5=BeforePathExecution, 6=AfterPathExecution,               */
/*    7=BeforeMemoryUpdate, 8=BeforeCompaction, 9=BeforeGoalValidation, 10=BeforeExit */
/*  PumpStationConcurrencyMode ordinals: 0=Async, 1=Blocking                        */
/*  PumpStationMemoryManagementMode ordinals: 0=Compaction, 1=Truncation, 2=Hybrid */
/*  PumpStationCompactionStrategy ordinals: 0=Whole, 1=Chunked, 2=Hybrid            */
/*  PumpStationJudgeRunMode ordinals: 0=Always, 1=FlagTriggered                     */
/*  PathExecutionShape ordinals: 0=SinglePath, 1=MultiPath                           */

tpipe_handle_t TPipe_PumpStation_create(graal_isolatethread_t* thread);
int TPipe_PumpStation_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_tripKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_requestJudgeNextTurn(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_pauseAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);

int TPipe_PumpStation_getMaxTurns(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMaxTurns(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getMaxTurnHistorySize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMaxTurnHistorySize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

int TPipe_PumpStation_getPersonality(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setPersonality(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getSystemTask(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setSystemTask(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getUserGuidelines(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setUserGuidelines(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getEntryUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setEntryUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getTurnSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_PumpStation_getConcurrencyMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setConcurrencyMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PumpStation_getMemoryManagementMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMemoryManagementMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PumpStation_getCompactionStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setCompactionStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
double TPipe_PumpStation_getCompactionThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setCompactionThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);

int TPipe_PumpStation_getJudgeRunMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setJudgeRunMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PumpStation_getSkipJudgeOnFirstTurn(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setSkipJudgeOnFirstTurn(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getPathExecutionShape(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPathExecutionShape(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/*============================================= PumpStation visible path descriptors (Cycle 67) ===*/
/*  1 new export. The visible path descriptors are the list of       */
/*  paths the dispatch phase injects into the system prompt.          */

int TPipe_PumpStation_getVisiblePathDescriptorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Per-path add/remove/check/JSON (Cycle 68) ======*/
/*  5 new exports. The C ABI had no way to add/remove paths    */
/*  before this cycle; only the station's settings were         */
/*  accessible. Now the C side can:                              */
/*    - add a path from a JSON descriptor                        */
/*    - remove a path by name                                    */
/*    - check if a path exists                                    */
/*    - read a path's full config as JSON                         */
/*    - count the registered paths                                */

int TPipe_PumpStation_addPathJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_PumpStation_removePath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_PumpStation_hasPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_PumpStation_getPathJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, char* buffer, int* buffer_size);
int TPipe_PumpStation_getPathCount(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= PathObject per-field accessors (Cycle 70) ====*/
/*  10 new exports. Per-field setters/getters for the most commonly */
/*  tweaked fields on a PathObject: description, schema,             */
/*  dispatchHint, riskLevel (enum), runsInBackground (bool).         */
/*  Returns -5 if the path is not found.                             */

int TPipe_PumpStation_setPathDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* description);
int TPipe_PumpStation_getPathDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, char* buffer, int* buffer_size);
int TPipe_PumpStation_setPathSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* schema);
int TPipe_PumpStation_getPathSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, char* buffer, int* buffer_size);
int TPipe_PumpStation_setPathDispatchHint(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* hint);
int TPipe_PumpStation_getPathDispatchHint(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, char* buffer, int* buffer_size);
int TPipe_PumpStation_setPathRiskLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, int ordinal);
int TPipe_PumpStation_getPathRiskLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_PumpStation_setPathRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, int value);
int TPipe_PumpStation_getPathRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);

/*============================================= PathObject internalAgent binding (Cycle 71) ===*/
/*  3 new exports. Bind a Pipe or Pipeline handle as the path's     */
/*  internal agent. When set, the agent builder function is skipped */
/*  at execution time.                                               */

int TPipe_PumpStation_setPathInternalAgent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, tpipe_handle_t agent_handle);
int TPipe_PumpStation_clearPathInternalAgent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_PumpStation_hasPathInternalAgent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);

int TPipe_PumpStation_getMaxConcurrentBackgroundAgents(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMaxConcurrentBackgroundAgents(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getMaxConcurrentForegroundAgents(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMaxConcurrentForegroundAgents(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getForegroundTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setForegroundTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getBackgroundTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setBackgroundTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

int TPipe_PumpStation_getStopHarnessOnInvalidPathRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setStopHarnessOnInvalidPathRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getRequirePathSelectionRationale(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setRequirePathSelectionRationale(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_isHarnessReady(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getSafePruneEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setSafePruneEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getSafePruneSizeThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setSafePruneSizeThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*============================================= TPipeConfig (Cycle 15) =====================================*/
/*  com.TTT.Config.TPipeConfig is a Kotlin singleton — no handle is taken.   */
/*  The setters accept UTF-8 strings; the getters use the standard            */
/*  (buffer, bufferSize) out-param convention (NULL = size query).            */

int TPipe_TPipeConfig_setConfigDir(graal_isolatethread_t* thread, const char* value);
int TPipe_TPipeConfig_getConfigDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_setInstanceID(graal_isolatethread_t* thread, const char* value);
int TPipe_TPipeConfig_getInstanceID(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_getTPipeConfigDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_getMemoryDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_getLorebookDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_getTodoListDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_getDebugDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_getTraceDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_getTodoDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_isRemoteMemoryEnabled(graal_isolatethread_t* thread);
int TPipe_TPipeConfig_setRemoteMemoryEnabled(graal_isolatethread_t* thread, int value);
int TPipe_TPipeConfig_getRemoteMemoryUrl(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_setRemoteMemoryUrl(graal_isolatethread_t* thread, const char* value);
int TPipe_TPipeConfig_getRemoteMemoryAuthToken(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TPipeConfig_setRemoteMemoryAuthToken(graal_isolatethread_t* thread, const char* value);
int TPipe_TPipeConfig_isUseRemoteMemoryGlobally(graal_isolatethread_t* thread);
int TPipe_TPipeConfig_setUseRemoteMemoryGlobally(graal_isolatethread_t* thread, int value);
int TPipe_TPipeConfig_isEnforceMemoryVersioning(graal_isolatethread_t* thread);
int TPipe_TPipeConfig_setEnforceMemoryVersioning(graal_isolatethread_t* thread, int value);
int TPipe_TPipeConfig_addRemoteAuth(graal_isolatethread_t* thread, const char* address, const char* token);

/*============================================= AuthRegistry (Cycle 74) ============*/
/*  5 new exports. Direct access to the AuthRegistry backing    */
/*  store for remote service auth tokens.                       */

int TPipe_AuthRegistry_registerToken(graal_isolatethread_t* thread, const char* address, const char* token);
int TPipe_AuthRegistry_getToken(graal_isolatethread_t* thread, const char* address, char* buffer, int* buffer_size);
int TPipe_AuthRegistry_removeToken(graal_isolatethread_t* thread, const char* address);
int TPipe_AuthRegistry_clear(graal_isolatethread_t* thread);
int TPipe_AuthRegistry_size(graal_isolatethread_t* thread);

/*============================================= StreamingCallbackManager (Cycle 15) =============================*/
/*  StreamingExecutionMode ordinals: 0=SEQUENTIAL, 1=CONCURRENT.               */
/*  The C ABI in cycle 15 exposes the inspectable state and the clear/reset    */
/*  methods. Wiring a C function pointer into the suspend callback slot is    */
/*  deferred to a later cycle.                                                 */

tpipe_handle_t TPipe_StreamingCallbackManager_create(graal_isolatethread_t* thread);
int TPipe_StreamingCallbackManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingCallbackManager_setExecutionMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_StreamingCallbackManager_getExecutionMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingCallbackManager_callbackCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingCallbackManager_completeCallbackCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingCallbackManager_hasCallbacks(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingCallbackManager_clearCallbacks(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingCallbackManager_clearCompleteCallbacks(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Obtain the StreamingCallbackManager attached to a Pipe. Returns a new
 * handle (which the C side must release). Returns 0 on failure. */
tpipe_handle_t TPipe_Pipe_obtainStreamingCallbackManager(graal_isolatethread_t* thread, tpipe_handle_t pipe_handle);

/*============================================= P2PRegistry (Cycle 16) =====================================*/
/*  com.TTT.P2P.P2PRegistry is a Kotlin singleton — no handle is taken.    */
/*  Complex types (P2PDescriptor, P2PRequest, P2PResponse, trusted-registry*/
/*  sources) are exchanged as JSON via com.TTT.Util.serialize/deserialize. */
/*  Suspend methods are bridged with runBlocking so the C side stays sync. */

int TPipe_P2PRegistry_listClientAgentCount(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_getClientAgentNameAt(graal_isolatethread_t* thread, int index, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_getClientAgentJson(graal_isolatethread_t* thread, const char* agent_name, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_loadAgentsJson(graal_isolatethread_t* thread, const char* agents_json);
int TPipe_P2PRegistry_removeClientAgent(graal_isolatethread_t* thread, const char* agent_name);
int TPipe_P2PRegistry_clearClientAgents(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_clearGlobalAuthMechanism(graal_isolatethread_t* thread);

/*============================================= P2PRegistry trusted-registry refresh (Cycle 76) ===*/
/*  3 new exports. Controls the background job that periodically  */
/*  pulls agent listings from trusted hosted registries.         */

int TPipe_P2PRegistry_startTrustedRegistryAutoRefresh(graal_isolatethread_t* thread, long interval_ms);
int TPipe_P2PRegistry_stopTrustedRegistryAutoRefresh(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_isTrustedRegistryAutoRefreshRunning(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_executeP2pRequestJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_getTrustedRegistrySourceCount(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_clearTrustedRegistryImportState(graal_isolatethread_t* thread);

/*============================================= P2PStdioHost (Cycle 16) =====================================*/

int TPipe_P2PStdioHost_runOnce(graal_isolatethread_t* thread);
int TPipe_P2PStdioHost_runLoop(graal_isolatethread_t* thread);

/*============================================= P2PHostedRegistry (Cycle 16) ==============================*/
/*  Cycle 16 ships the per-instance create/release + listing-inspection   */
/*  surface. The deeper CRUD (upsert/search/audit) lands in cycle 20.    */

tpipe_handle_t TPipe_P2PHostedRegistry_create(graal_isolatethread_t* thread, const char* registry_name, const char* transport_address);
int TPipe_P2PHostedRegistry_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistry_getListingCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistry_listListingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= PcpRegistry (Cycle 17) =======================================*/
/*  com.TTT.PipeContextProtocol.PcpRegistry singleton — JSON-based access  */
/*  for the global PcpContext and request/result payloads. Suspend methods */
/*  are bridged with runBlocking. Cycle 17 ships registry + thread pool;  */
/*  the executors (Kotlin, Python, JavaScript, Stdio) land later.         */

int TPipe_PcpRegistry_getGlobalContextJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_PcpRegistry_setGlobalContextJson(graal_isolatethread_t* thread, const char* context_json);
int TPipe_PcpRegistry_clearGlobalContext(graal_isolatethread_t* thread);
int TPipe_PcpRegistry_executeRequestJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_PcpRegistry_executeRequestsJson(graal_isolatethread_t* thread, const char* requests_json, char* buffer, int* buffer_size);

/*============================================= PcpContext option accessors (Cycle 69) ===========*/
/*  11 new exports. Adds per-list add / count / get / clear for   */
/*  the 3 option lists in the global PcpContext (stdioOptions,     */
/*  tpipeOptions, httpOptions). Lets the C side build up a context */
/*  incrementally without re-serializing the whole context.        */

int TPipe_PcpRegistry_addStdioOptionJson(graal_isolatethread_t* thread, const char* option_json);
int TPipe_PcpRegistry_addTPipeOptionJson(graal_isolatethread_t* thread, const char* option_json);
int TPipe_PcpRegistry_addHttpOptionJson(graal_isolatethread_t* thread, const char* option_json);
int TPipe_PcpRegistry_getStdioOptionCount(graal_isolatethread_t* thread);
int TPipe_PcpRegistry_getTPipeOptionCount(graal_isolatethread_t* thread);
int TPipe_PcpRegistry_getHttpOptionCount(graal_isolatethread_t* thread);
int TPipe_PcpRegistry_getStdioOptionJson(graal_isolatethread_t* thread, int index, char* buffer, int* buffer_size);
int TPipe_PcpRegistry_getTPipeOptionJson(graal_isolatethread_t* thread, int index, char* buffer, int* buffer_size);
int TPipe_PcpRegistry_getHttpOptionJson(graal_isolatethread_t* thread, int index, char* buffer, int* buffer_size);
int TPipe_PcpRegistry_clearStdioOptions(graal_isolatethread_t* thread);
int TPipe_PcpRegistry_clearTPipeOptions(graal_isolatethread_t* thread);
int TPipe_PcpRegistry_clearHttpOptions(graal_isolatethread_t* thread);

/*============================================= PcpThreadPool (Cycle 17) ==============================*/

tpipe_handle_t TPipe_PcpThreadPool_create(graal_isolatethread_t* thread);
int TPipe_PcpThreadPool_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpThreadPool_getMaxConcurrency(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= PipeTracer (Cycle 18) =======================================*/
/*  com.TTT.Debug.PipeTracer singleton — runtime trace state. Events are    */
/*  exchanged as JSON via com.TTT.Util.serialize (TraceEvent is serializable).*/

int TPipe_PipeTracer_enable(graal_isolatethread_t* thread);
int TPipe_PipeTracer_disable(graal_isolatethread_t* thread);
int TPipe_PipeTracer_isEnabled(graal_isolatethread_t* thread);
int TPipe_PipeTracer_setMaxHistory(graal_isolatethread_t* thread, int max);
int TPipe_PipeTracer_getMaxHistory(graal_isolatethread_t* thread);
int TPipe_PipeTracer_startTrace(graal_isolatethread_t* thread, const char* pipeline_id);
int TPipe_PipeTracer_clearTrace(graal_isolatethread_t* thread, const char* pipeline_id);
int TPipe_PipeTracer_clearAllTraces(graal_isolatethread_t* thread);
int TPipe_PipeTracer_getTraceEventCount(graal_isolatethread_t* thread, const char* pipeline_id);
int TPipe_PipeTracer_getTraceEventJson(graal_isolatethread_t* thread, const char* pipeline_id, int index, char* buffer, int* buffer_size);
int TPipe_PipeTracer_getAllTracesJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

/*============================================= PipeTracer addEvent + replaceTrace (Cycle 77) ===*/
/*  2 new exports. Lets the C side append a single trace event or */
/*  replace the whole event list for a pipeline.                   */

int TPipe_PipeTracer_addEventJson(graal_isolatethread_t* thread, const char* pipeline_id, const char* event_json);
int TPipe_PipeTracer_replaceTraceJson(graal_isolatethread_t* thread, const char* pipeline_id, const char* events_json);

/*============================================= RemoteTraceConfig (Cycle 18) ==============================*/
/*  com.TTT.Debug.RemoteTraceConfig singleton — remote-trace server URL +   */
/*  auth header + auto-dispatch flag.                                          */

int TPipe_RemoteTraceConfig_getRemoteServerUrl(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_RemoteTraceConfig_setRemoteServerUrl(graal_isolatethread_t* thread, const char* value);
int TPipe_RemoteTraceConfig_getAuthHeader(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_RemoteTraceConfig_setAuthHeader(graal_isolatethread_t* thread, const char* value);
int TPipe_RemoteTraceConfig_isDispatchAutomatically(graal_isolatethread_t* thread);
int TPipe_RemoteTraceConfig_setDispatchAutomatically(graal_isolatethread_t* thread, int value);

/*============================================= Stall detector (Cycle 19) ===================================*/
/*  Per-Pipe stall detector config. The detector itself + the stall-event    */
/*  callback require the suspend-callback bridge (deferred to a later cycle).*/

int TPipe_Pipe_getEnableStallDetector(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setEnableStallDetector(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getStallDetectorConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setStallDetectorConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);

/*============================================= Stall detector per-field (Cycle 72) ===========*/
/*  10 new exports. Per-field setters/getters for the 5 fields of   */
/*  StreamingStallConfig:                                            */

int TPipe_Pipe_getStallWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStallWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
double TPipe_Pipe_getStallStddevMultiplier(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStallStddevMultiplier(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
long TPipe_Pipe_getStallMinSilenceMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStallMinSilenceMs(graal_isolatethread_t* thread, tpipe_handle_t handle, long value);
int TPipe_Pipe_getStallMaxRetries(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStallMaxRetries(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getStallWarmupTokenCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStallWarmupTokenCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*============================================= Pipe getters (Cycle 21) =======================================*/
/*  Model name, provider enum ordinal, prompt middle/footer, context-window   */
/*  size, and the context-overflow-protection flag. The full Pipe surface     */
/*  (186 methods) is too large to ship in one cycle; cycle 21 ships the     */
/*  most-used configuration accessors.                                          */

int TPipe_Pipe_getModelName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setModelName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getProvider(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_hasContextOverflowProtectionConfigured(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getMiddlePrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setMiddlePrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getFooterPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setFooterPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= P2PInterface on Pipe (Cycle 22) =============================*/
/*  The three P2PInterface state fields (description, transport, requirements) */
/*  plus the lastError message accessor. All exchanged as JSON via the same   */
/*  com.TTT.Util.serialize / deserialize pattern. The fields are private on   */
/*  Pipe, so the bridge reflects on the base class to find them.               */

int TPipe_Pipe_getP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* description_json);
int TPipe_Pipe_getP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* transport_json);
int TPipe_Pipe_getP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* requirements_json);
int TPipe_Pipe_getLastErrorMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Per-handle P2PInterface (Cycle 25) =============================*/
/*  Same P2PInterface JSON round-trip as cycle 22, but on the three         */
/*  container types that also implement the interface. Same field-reflection  */
/*  pattern. Cycle 25 ships 18 symbols (6 per container × 3 containers).     */

int TPipe_Manifold_getP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* description_json);
int TPipe_Manifold_getP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* transport_json);
int TPipe_Manifold_getP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* requirements_json);

/*============================================= Manifold read-only bindings (Cycle 29) =====================*/

int TPipe_Manifold_workersHaveOverflowProtection(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getWorkersWithoutOverflowProtection(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getWorkerNames(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getPipelinesFromInterfaceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Manifold_getManagerPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getWorkerPipelineHandlesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getWorkerComponentHandlesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getContainerObjectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Manifold_getParentP2PInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getLoopIterationCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 183: 5 new TPipe_DistributionGrid_* entry points for
 *  DistributionGrid's private fields that were not previously
 *  exposed:
 *   - gridId: String → string getter
 *   - defaultMaxNestedDepth: Int → int getter
 *   - synthesizedPeerOrdinal: Int → int getter
 *   - entryPipeline: Pipeline? → PIPELINE cross-handle
 *   - judgePipeline: Pipeline? → PIPELINE cross-handle
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. The cross-handle getters return 0 for
 *  null pipelines. */

int TPipe_DistributionGrid_getGridId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getDefaultMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getSynthesizedPeerOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_DistributionGrid_getEntryPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_DistributionGrid_getJudgePipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 184: 3 new TPipe_Junction_getKillSwitch* entry points for
 *  Junction's private killSwitch accumulators:
 *   - killSwitchInputAccumulator: Int
 *   - killSwitchOutputAccumulator: Int
 *   - killSwitchExecutionStartTime: Long
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. The accumulators return their int value
 *  (0 by default). */

int TPipe_Junction_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Junction_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Manifold bindings mutate (Cycle 33) ===========================*/

int TPipe_Manifold_addWorkerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* agent_name, const char* descriptor_json, const char* requirements_json);
int TPipe_Manifold_addWorkerPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pipeline_handle);
int TPipe_Manifold_setManagerPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pipeline_handle);
int TPipe_Manifold_setSummaryPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pipeline_handle);
int TPipe_Manifold_addP2pAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_Manifold_setP2pAgentNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* names_json);

/*============================================= Junction bindings mutate (Cycle 35) ===========================*/

int TPipe_Junction_setModeratorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_Junction_addParticipantHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* role_name, tpipe_handle_t component_handle, double weight, const char* descriptor_json, const char* requirements_json);
int TPipe_Junction_setPlannerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_Junction_setActorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_Junction_setVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_Junction_setAdjusterHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_Junction_setOutputHandlerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);

/*============================================= DistributionGrid bindings mutate (Cycle 35) =================*/

int TPipe_DistributionGrid_addPeerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_DistributionGrid_addPeerDescriptorJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* descriptor_json);
int TPipe_DistributionGrid_removePeer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* peer_key);

int TPipe_Junction_getP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* description_json);
int TPipe_Junction_getP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* transport_json);
int TPipe_Junction_getP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* requirements_json);

int TPipe_DistributionGrid_getP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_setP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* description_json);
int TPipe_DistributionGrid_getP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_setP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* transport_json);
int TPipe_DistributionGrid_getP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_setP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* requirements_json);

/*============================================= PipeTimeoutManager (Cycle 26) ==============================*/
/*  com.TTT.Pipe.PipeTimeoutManager singleton — timeout + retry tracking. */

int TPipe_PipeTimeoutManager_startTracking(graal_isolatethread_t* thread, tpipe_handle_t handle, long timeout_ms);
int TPipe_PipeTimeoutManager_stopTracking(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_isTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_clearTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_getRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_incrementRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_clearRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_getStallRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_incrementStallRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_clearStallRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe killSwitch (Cycle 26) ==================================*/
/*  Pipe.killSwitch is a @Serializable KillSwitch data class. JSON-only    */
/*  round-trip; the onTripped function type is not constructible from C.  */

int TPipe_Pipe_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_Pipe_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe runtime state (Cycle 28) =================================*/
/*  Per-pipe runtime state and prompt settings. All read-only on the C side  */
/*  unless paired with a `set` companion. 33 symbols total.                   */

int TPipe_Pipe_getInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getTotalInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getTotalOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getChildPipeTokensJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getContentCopyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getCachedInput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getUsageBreakdown(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_calculateAvailableContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_isReasoningPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getContextWindowHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getMiniBankHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getParentPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getPipeRoleOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setPipeRoleOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
long TPipe_Pipe_getPipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setPipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, long value_ms);
int TPipe_Pipe_getEnablePipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setEnablePipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_Pipe_getApplyTimeoutRecursively(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setApplyTimeoutRecursively(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_Pipe_setStreamingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_Pipe_setDisabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int disabled);
int TPipe_Pipe_isDisabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setConverseRole(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Pipe_getConverseRole(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setPromptMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Pipe_getPromptMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_copySystemPromptToUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableSemanticCompression(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableSemanticDecompression(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_applySystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_addChildUsage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* pipe_name, int input_tokens, int output_tokens);
int TPipe_Pipe_recalculateTotals(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe prompt settings (Cycle 36) =================================*/

int TPipe_Pipe_getUserPromptSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setUserPromptSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getMaxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setMaxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getReasoningBudget(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setReasoningBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getSubtractReasoningFromInput(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setSubtractReasoningFromInput(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getAllowUserPromptTruncation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAllowUserPromptTruncation(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getPreserveJsonInUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setPreserveJsonInUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getCompressUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setCompressUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getTruncateContextWindowAsString(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTruncateContextWindowAsString(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getPreserveTextMatches(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setPreserveTextMatches(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getReserveEmptyPageBudget(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setReserveEmptyPageBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getTruncationMethodOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTruncationMethodOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Pipe_getPageWeightsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setPageWeightsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* weights_json);

/*============================================= Pipe scalar fields (Cycle 79) ================================*/
/*  timeoutStrategy / maxRetryAttempts / saveSnapshot / cacheInput /
 *  injectTodoList / currentPipelineId / todoPageKey / todoListInstructions /
 *  jsonInput / jsonOutput / forceCacheInput / forceSaveSnapshot /
 *  cacheInputNow / hasError / clearLastError / lastErrorJson /
 *  pipeMetadataJson. Direct `var` field accessors on Pipe. */

int TPipe_Pipe_getTimeoutStrategyOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTimeoutStrategyOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Pipe_getMaxRetryAttempts(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setMaxRetryAttempts(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getSaveSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setSaveSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getCacheInput(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setCacheInput(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getInjectTodoList(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setInjectTodoList(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getCurrentPipelineId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setCurrentPipelineId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getTodoPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setTodoPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getTodoListInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setTodoListInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getJsonInput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setJsonInput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getJsonOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setJsonOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_forceCacheInputJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* content_json);
int TPipe_Pipe_forceSaveSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_cacheInputNow(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_hasError(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearLastError(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getLastErrorJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getPipeMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Pipeline scalar fields (Cycle 80) ============================*/
/*  updateGlobalContext (bool) get (already had) / set,
 *  pipelineContainer (Any?) get/set via AtomicReference sentinel,
 *  pipeMetaData (MutableMap<Any,Any>) get (JSON) / clear.
 *  Mirrors cycle 79's Pipe scalar accessors for Pipeline. */

int TPipe_Pipeline_setUpdateGlobalContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipeline_getPipelineContainer(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setPipelineContainer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipeline_getPipeMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_clearPipeMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Manifold TaskProgress fields (Cycle 81) =====================*/
/*  Exposes the four scalar fields on the TaskProgress nested data class
 *  (taskDescription, nextTaskInstructions, taskProgressStatus, isTaskComplete)
 *  via get/set pairs. The Manifold's `currentTaskProgress` slot is private,
 *  so the bridge uses Java reflection. */

int TPipe_Manifold_getTaskDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setTaskDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Manifold_getNextTaskInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setNextTaskInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Manifold_getTaskProgressStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setTaskProgressStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Manifold_getIsTaskComplete(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setIsTaskComplete(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*============================================= Junction DiscussionState fields (Cycle 82) ====================*/
/*  Exposes the remaining scalar fields on DiscussionState: topic,
 *  currentRound, maxRounds (round-trip with setRounds),
 *  consensusThreshold (round-trip with setVotingThreshold),
 *  consensusReached, finalDecision, moderatorNotes. */

int TPipe_Junction_getTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Junction_getCurrentRound(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getRounds(graal_isolatethread_t* thread, tpipe_handle_t handle);
double TPipe_Junction_getConsensusThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getConsensusReached(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getFinalDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setFinalDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Junction_getModeratorNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setModeratorNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*============================================= Junction workflowState field getters (Cycle 98) ===========*/
/*  Read-only accessors for Junction's private workflowState data class.
 *  planText, voteText, actText, verifyText, adjustText, outputText are per-phase caches;
 *  currentCycle/maxCycles track the cycle counter; completed/handoffOnly/repeatRequested/
 *  verificationPassed are workflow-level booleans (int 0/1); roundLogJson is the
 *  roundLog list serialized as a JSON array of strings. */

int TPipe_Junction_getWorkflowStateCurrentCycle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getWorkflowStateMaxCycles(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getWorkflowStateCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getWorkflowStateHandoffOnly(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getWorkflowStateRepeatRequested(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getWorkflowStateVerificationPassed(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getWorkflowStatePlanText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStateVoteText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStateActText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStateVerifyText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStateAdjustText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStateOutputText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStateRoundLogJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Splitter + MultiConnector runtime state (Cycle 83) ===========*/
/*  Splitter: isExecuting (bool), totalPipelines (int),
 *  completedPipelines (int from AtomicInteger), splitterCompleted (bool).
 *  MultiConnector: getMode (ordinal, round-trip with setMode). */

int TPipe_Splitter_getIsExecuting(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getTotalPipelines(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getCompletedPipelines(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getSplitterCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_getMode(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= PumpStation missing scalar fields (Cycle 84) =================*/
/*  setMaxRawTurnHistorySize (round-trip with get, nullable via has_value),
 *  stopHarnessOnInvalidPathRequest (bool get/set),
 *  maxConsecutiveSamePath (int? get/set),
 *  maxTotalPathCallsPerPath (int? get/set),
 *  maxConsecutiveUnknownPaths (int? get/set),
 *  failurePolicy ordinal (round-trip),
 *  metaPageKeys (string get/set). */

int TPipe_PumpStation_setMaxRawTurnHistorySize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_getStopHarnessOnInvalidPathRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setStopHarnessOnInvalidPathRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getMaxConsecutiveSamePath(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMaxConsecutiveSamePath(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_getMaxTotalPathCallsPerPath(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMaxTotalPathCallsPerPath(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_getMaxConsecutiveUnknownPaths(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setMaxConsecutiveUnknownPaths(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_getFailurePolicyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setFailurePolicyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* policy_json);
int TPipe_PumpStation_getMetaPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setMetaPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*============================================= PumpStation custom system prompts (Cycle 85) ==============*/
/*  Six get/set pairs for the nullable custom system prompts on
 *  PumpStation (Judge/Dispatch/PathSafety/Health/Lorebook/Goal). The
 *  setters route through the public setXxxSystemPrompt methods so the
 *  applyCustomPromptToAgent side effect runs as expected. */

int TPipe_PumpStation_getJudgeSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setJudgeSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getDispatchSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setDispatchSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getPathSafetySystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setPathSafetySystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getHealthSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setHealthSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getLorebookSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setLorebookSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getGoalSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setGoalSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*============================================= SafePrune strategy / policy / dryRun (Cycle 86) ==============*/
/*  setSafePruneStrategies (comma-separated strategy names),
 *  setSafePruneStrategyPolicy (single strategy + JSON policy),
 *  setSafePruneStrategyPoliciesJson (full map as JSON),
 *  setSafePruneStrategyDryRun (single strategy + bool),
 *  setSafePruneStrategyDryRunAll (bool),
 *  getSafePruneEnabledStrategies / getSafePruneStrategyDryRunJson
 *  (comma-separated reads), getSafePruneStrategyPoliciesJson
 *  (read full map as JSON). */

int TPipe_PumpStation_getSafePruneEnabledStrategies(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setSafePruneStrategies(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_getSafePruneStrategyPoliciesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setSafePruneStrategyPolicy(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* strategy_name, const char* policy_json, int has_policy);
int TPipe_PumpStation_setSafePruneStrategyPoliciesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* policies_json);
int TPipe_PumpStation_getSafePruneStrategyDryRunJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setSafePruneStrategyDryRun(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* strategy_name, int dry_run);
int TPipe_PumpStation_setSafePruneStrategyDryRunAll(graal_isolatethread_t* thread, tpipe_handle_t handle, int dry_run);

/*============================================= Manifold summary getters (Cycle 87) =============================*/
/*  getSummaryModeOrdinal (round-trip with setSummaryMode),
 *  getSummaryMiniBankKey (round-trip with setSummaryMiniBankKey). */

int TPipe_Manifold_getSummaryModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getSummaryMiniBankKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= DistributionGrid bindings + collection getters (Cycle 88) ==*/
/*  getRouterBindingKey (nullable string), getWorkerBindingKey
 *  (nullable string), 6 collection getters returned as JSON
 *  string arrays (getLocalPeerKeysJson, getExternalPeerKeysJson,
 *  getBootstrapRegistryIdsJson, getBootstrapCatalogSourceIdsJson,
 *  getDiscoveredRegistryIdsJson, getDiscoveredNodeIdsJson,
 *  getActiveRegistryLeaseIdsJson). */

int TPipe_DistributionGrid_getRouterBindingKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getWorkerBindingKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getLocalPeerKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getExternalPeerKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getBootstrapRegistryIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getBootstrapCatalogSourceIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getDiscoveredRegistryIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getDiscoveredNodeIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getActiveRegistryLeaseIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Manifold injectSummaryIntoMiniBank getter (Cycle 91) =======*/
/*  Round-trip with the existing setInjectSummaryIntoMiniBank setter
 *  (cycle 50). The bridge uses Java reflection on the private Boolean
 *  field injectSummaryIntoMiniBank. */

int TPipe_Manifold_getInjectSummaryIntoMiniBank(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= DistributionGrid status arrays (Cycle 92) =====================*/
/*  getBootstrapCatalogSourceStatusesJson (array of status objects),
 *  getPublicListingAutoRenewIdsJson (array of strings),
 *  getPublicListingAutoRenewStatusesJson (array of status objects). */

int TPipe_DistributionGrid_getBootstrapCatalogSourceStatusesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getPublicListingAutoRenewIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getPublicListingAutoRenewStatusesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= PumpStation agent handle getters (Cycle 93) =====================*/
/*  8 read-only accessors that return 0L (NULL handle) when the
 *  agent is unset, or a valid tpipe_handle_t aliasing the
 *  underlying Pipe / P2PInterface when set. The handle is
 *  registered in HandleRegistry so the C side can call
 *  TPipe_Pipeline_* / TPipe_Pipe_* / TPipe_P2PDescriptor_*
 *  accessors on it. */

tpipe_handle_t TPipe_PumpStation_getInterventionAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getHealthAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getLorebookAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getGoalAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getPostGoalAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getPreInitAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getPathSafetyAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 180: 4 new TPipe_Splitter_* entry points for Splitter's
 *  private killSwitch accumulators and parent interface:
 *   - killSwitchInputAccumulator: Int
 *   - killSwitchOutputAccumulator: Int
 *   - killSwitchExecutionStartTime: Long
 *   - parentInterface: P2PInterface? → PUMP_STATION
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. The accumulators return their int value
 *  (0 by default). */

int TPipe_Splitter_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Splitter_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Splitter_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 181: 5 new TPipe_Manifold_* entry points for Manifold's
 *  private fields that were not previously exposed:
 *   - agentPipeNames: MutableList<String> → JSON get/set
 *   - autoTruncateContext: Boolean → bool get/set
 *   - truncationMethod: enum → int ordinal get/set
 *   - managerTokenBudget: TokenBudgetSettings? → cross-handle
 *   - managerContextWindowOverride: Int? → int get/set
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on type
 *  mismatch, -7 when PIPELINE feature is disabled. The bool setter
 *  takes int (0/1). The truncationMethod setter takes int ordinal.
 *  The managerContextWindowOverride setter takes 0 to clear (null)
 *  or positive to set. */

int TPipe_Manifold_getAgentPipeNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setAgentPipeNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Manifold_getAutoTruncateContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setAutoTruncateContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Manifold_getTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
tpipe_handle_t TPipe_Manifold_getManagerTokenBudgetHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getManagerContextWindowOverride(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setManagerContextWindowOverride(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*============================================= Junction binding handle getters (Cycle 94) =====================*/
/*  5 read-only accessors that return 0L (NULL handle) when the
 *  binding slot is unset, or a valid tpipe_handle_t aliasing the
 *  binding's component P2PInterface when set. Mirrors the
 *  set*Handle setters (cycle 49).
 *
 *  Cycle 99 added getOutputHandle — the 6th and final binding slot
 *  that was missed in cycle 94. */

tpipe_handle_t TPipe_Junction_getModeratorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Junction_getPlannerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Junction_getActorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Junction_getVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Junction_getAdjusterHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Junction_getOutputHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Junction binding introspection (cycle 101) ===============*/
/*  Per-slot accessors for the private JunctionBinding data class fields.
 *  Slot mapping: 0=moderator, 1=planner, 2=actor, 3=verifier, 4=adjuster, 5=output.
 *  JunctionBindingKind ordinals: 0=MODERATOR, 1=PARTICIPANT, 2=PLANNER,
 *  3=ACTOR, 4=VERIFIER, 5=ADJUSTER, 6=OUTPUT.
 *  Returns -5 (INVALID_ARGUMENT) for out-of-range slot, -1 if the binding is unset. */

int TPipe_Junction_getBindingKind(graal_isolatethread_t* thread, tpipe_handle_t handle, int slot);
int TPipe_Junction_getBindingRoleName(graal_isolatethread_t* thread, tpipe_handle_t handle, int slot, char* buffer, int* buffer_size);
double TPipe_Junction_getBindingWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, int slot);

/*============================================= Junction workflow state phase data (cycle 101) ===========*/
/*  Serializes the workflow's phaseOrder, phaseResults, and discussionDecision
 *  as JSON. The C side then parses the JSON to read the structured data.
 *  JunctionWorkflowPhase ordinals: 0=PLAN, 1=VOTE, 2=ACT, 3=VERIFY, 4=ADJUST, 5=OUTPUT. */

int TPipe_Junction_getWorkflowStatePhaseOrderJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStatePhaseResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getWorkflowStateDiscussionDecisionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Asymmetric set/get pair getters (Cycle 95) =====================*/
/*  2 read-only accessors that complete the round-trip with existing
 *  setters. Both return 0L (NULL handle) when the underlying field is
 *  unset. */

tpipe_handle_t TPipe_Manifold_getSummaryPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getPathInternalAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);

/*============================================= Junction voting threshold getter (Cycle 96) =====================*/
/*  Round-trip with the existing setVotingThreshold (cycle 8). The
 *  threshold is stored in the private
 *  [com.TTT.Pipeline.DiscussionState.consensusThreshold] field. */

double TPipe_Junction_getVotingThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= AuthRegistry list views (Cycle 97) ==============================*/
/*  2 read-only accessors that expose the full contents of the
 *  private tokenMap. Useful for the C side to inspect all stored
 *  credentials in one call without round-tripping per-address
 *  probes. */

int TPipe_AuthRegistry_getAllAddressesJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_AuthRegistry_getAllTokensJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

/*============================================= P2P recursive methods (Cycle 37) ============================*/
/*  enablePipeTimeoutRecursive drills through every leaf pipe in the container and
 *  calls Pipe.enablePipeTimeout on each. setConverseRoleRecursive on Pipeline
 *  drills the converse role through every leaf pipe in that pipeline. */

int TPipe_Pipe_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_Pipeline_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_Manifold_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_Junction_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_DistributionGrid_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_Connector_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_MultiConnector_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_Splitter_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_PumpStation_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, long duration_ms, int auto_retry, int retry_limit);
int TPipe_Pipeline_setConverseRoleRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/*============================================= ContextLock extras (Cycle 38) ================================*/
/*  Per-bundle state surface of ContextLock. getKeyBundleJson returns a JSON
 *  object describing the bundle (keys, pages, isGlobal, isLocked, isPageKey,
 *  hasPassthrough). lockKeyBundle / unlockKeyBundle flip the isLocked flag.
 *  getLockKeysJson returns a JSON array of all registered lock keys. */

int TPipe_ContextLock_getKeyBundleJson(graal_isolatethread_t* thread, const char* key, char* buffer, int* buffer_size);
int TPipe_ContextLock_lockKeyBundle(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextLock_unlockKeyBundle(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextLock_getLockKeysJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

/*============================================= Pipeline P2PInterface (Cycle 39) ================================*/
/*  Read/write surface of Pipeline's p2pDescriptor, p2pTransport, p2pRequirements.
 *  Setting p2pDescriptor.agentName before adding a pipeline to a Junction or
 *  DistributionGrid is what enables multi-role bindings. */

int TPipe_Pipeline_setP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* description_json);
int TPipe_Pipeline_getP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* transport_json);
int TPipe_Pipeline_getP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* requirements_json);
int TPipe_Pipeline_getP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= TruncationSettings handle (Cycle 41) =======================*/
/*  Per-field accessors for every property on com.TTT.Pipe.TruncationSettings.
 *  Construct with TPipe_TruncationSettings_create, mutate via the get/set
 *  pairs below, then apply to a Pipe via TPipe_Pipe_setTruncationSettings.
 *  The binaryEncoder field (BpeEncoder interface) is intentionally not
 *  exposed — see REVIEW-abi-cycle-41.md. */

tpipe_handle_t TPipe_TruncationSettings_create(graal_isolatethread_t* thread);
int TPipe_TruncationSettings_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_TruncationSettings_getMultiplyWindowSizeBy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setMultiplyWindowSizeBy(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getCountSubWordsInFirstWord(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setCountSubWordsInFirstWord(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getFavorWholeWords(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setFavorWholeWords(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getCountOnlyFirstWordFound(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setCountOnlyFirstWordFound(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getSplitForNonWordChar(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setSplitForNonWordChar(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getAlwaysSplitIfWholeWordExists(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setAlwaysSplitIfWholeWordExists(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getCountSubWordsIfSplit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setCountSubWordsIfSplit(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getNonWordSplitCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setNonWordSplitCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

double TPipe_TruncationSettings_getTokenCountingBias(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setTokenCountingBias(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);

int TPipe_TruncationSettings_getFillMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setFillMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TruncationSettings_getFillAndSplitMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setFillAndSplitMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

int TPipe_TruncationSettings_getMultiPageBudgetStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setMultiPageBudgetStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_TruncationSettings_getBinaryTokenEstimation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setBinaryTokenEstimation(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

int TPipe_TruncationSettings_getDictionaryLocale(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationSettings_setDictionaryLocale(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TruncationSettings_getDictionaryPath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationSettings_setDictionaryPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

int TPipe_TruncationSettings_getBinaryEncoderThresholdBytes(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setBinaryEncoderThresholdBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
double TPipe_TruncationSettings_getBinaryFudgeFactor(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setBinaryFudgeFactor(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_TruncationSettings_getBinaryChunkSizeBytes(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setBinaryChunkSizeBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

int TPipe_TruncationSettings_getPageWeightsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationSettings_setPageWeightsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* weights_json);
int TPipe_TruncationSettings_getBinaryMimeOverrideJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationSettings_setBinaryMimeOverrideJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* override_json);

int TPipe_Pipe_setTruncationSettings(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t ts_handle);

/*============================================= TokenBudgetSettings handle extras (Cycle 42) ===============*/
/*  7 boolean fields + pageWeights JSON on the TokenBudgetSettings handle.  */
/*  See REVIEW-abi-cycle-42.md. */

int TPipe_TokenBudgetSettings_getSubtractReasoningFromInput(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setSubtractReasoningFromInput(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TokenBudgetSettings_getAllowUserPromptTruncation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setAllowUserPromptTruncation(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TokenBudgetSettings_getPreserveJsonInUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setPreserveJsonInUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TokenBudgetSettings_getCompressUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setCompressUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TokenBudgetSettings_getTruncateContextWindowAsString(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setTruncateContextWindowAsString(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TokenBudgetSettings_getPreserveTextMatches(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setPreserveTextMatches(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TokenBudgetSettings_getReserveEmptyPageBudget(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TokenBudgetSettings_setReserveEmptyPageBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TokenBudgetSettings_getPageWeightsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenBudgetSettings_setPageWeightsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* weights_json);

/*============================================= MultimodalContent flag accessors (Cycle 42) =================*/
/*  Boolean runtime flags + modelReasoning string on a Content handle.     */

int TPipe_Content_IsTerminatePipeline(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_SetTerminatePipeline(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Content_IsUseSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_SetUseSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Content_IsRepeatPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_SetRepeatPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Content_IsPassPipeline(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_SetPassPipeline(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Content_IsInteruptPipeline(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_SetInteruptPipeline(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Content_IsSkipReasoningPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_SetSkipReasoningPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Content_getModelReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_setModelReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*============================================= P2PDescriptor per-field accessors (Cycle 43) ===============*/
/*  9 boolean get/set pairs (requiresAuth, usesConverse, allowsAgentDuplication,
 *  allowsCustomContext, allowsCustomAgentJson, recordsInteractionContext,
 *  recordsPromptContent, allowsExternalContext) + contextProtocol enum
 *  get/set + JSON get/set. Create/release + the 4 string fields (agentName,
 *  agentDescription, contextWindowSize, inputPromptSchema) are from cycle 10.
 *  See REVIEW-abi-cycle-43.md. */

int TPipe_P2PDescriptor_getRequiresAuth(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setRequiresAuth(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getUsesConverse(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setUsesConverse(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getAllowsAgentDuplication(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setAllowsAgentDuplication(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getAllowsCustomContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setAllowsCustomContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getAllowsCustomAgentJson(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setAllowsCustomAgentJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getRecordsInteractionContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setRecordsInteractionContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getRecordsPromptContent(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setRecordsPromptContent(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getAllowsExternalContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setAllowsExternalContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PDescriptor_getContextProtocol(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setContextProtocol(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/*============================================= P2PDescriptor.transport (Cycle 100) =========================*/
/*  Per-field accessors for the embedded P2PDescriptor.transport
 *  (P2PTransport data class). transportMethod is the
 *  com.TTT.PipeContextProtocol.Transport enum ordinal
 *  (Auto, Stdio, Tpipe, Http, Python, Kotlin, JavaScript, Unknown).
 *  transportAddress and transportAuthBody are plain strings. */

int TPipe_P2PDescriptor_getTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_P2PDescriptor_getTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PDescriptor_getTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

int TPipe_P2PDescriptor_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setFromJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*============================================= P2PDescriptor complex JSON fields (Cycle 44) =================*/
/*  6 JSON getter/setter pairs for the remaining complex-typed fields on  */
/*  P2PDescriptor: supportedContentTypes, agentSkills, pcpDescriptor,     */
/*  allowedModels, requestTemplate, distributionGridMetadata.             */

int TPipe_P2PDescriptor_getSupportedContentTypesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setSupportedContentTypesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PDescriptor_getAgentSkillsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setAgentSkillsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PDescriptor_getPcpDescriptorJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setPcpDescriptorJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PDescriptor_getAllowedModelsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setAllowedModelsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PDescriptor_getRequestTemplateJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setRequestTemplateJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PDescriptor_getDistributionGridMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PDescriptor_setDistributionGridMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*============================================= P2PRequest + P2PResponse missing fields (Cycle 45) ======*/
/*  7 JSON getter/setter pairs for the missing fields on P2PRequest    */
/*  (transport, returnAddress, context, customContextDescriptions,     */
/*  pcpRequest, inputSchema, outputSchema) and 1 pair for               */
/*  P2PResponse.rejection.                                                */

int TPipe_P2PRequest_getTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PRequest_getReturnAddressJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setReturnAddressJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PRequest_getContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PRequest_getCustomContextDescriptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setCustomContextDescriptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PRequest_getPcpRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setPcpRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PRequest_getInputSchemaJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setInputSchemaJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PRequest_getOutputSchemaJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRequest_setOutputSchemaJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_P2PResponse_getRejectionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PResponse_setRejectionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*============================================= DistributionGrid setters (Cycle 46) ======================*/
/*  5 setters for fields whose getters were already in the C ABI (cycle 30).  */
/*  setRoutingPolicy/setMemoryPolicy take a JSON-encoded policy object.        */

int TPipe_DistributionGrid_setMaxHops(graal_isolatethread_t* thread, tpipe_handle_t handle, int max);
int TPipe_DistributionGrid_setRpcTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, long millis);
int TPipe_DistributionGrid_setMaxSessionDuration(graal_isolatethread_t* thread, tpipe_handle_t handle, int seconds);
int TPipe_DistributionGrid_setRoutingPolicyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* routing_policy_json);
int TPipe_DistributionGrid_setMemoryPolicyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* memory_policy_json);

/*============================================= TraceReport/FailureAnalysis/TraceId (Cycle 47) ============*/
/*  19 new exports covering 7 container types: Pipeline, Manifold, Junction,    */
/*  Connector, MultiConnector, Splitter, DistributionGrid.                       */
/*  - getTraceReport(formatOrdinal):  7 symbols (one per container).            */
/*    formatOrdinal: 0=JSON, 1=HTML, 2=MARKDOWN, 3=CONSOLE.                     */
/*  - getFailureAnalysis (nullable):   5 symbols (Pipeline, Manifold, Junction,  */
/*    Splitter, DistributionGrid). Connector and MultiConnector do not have it. */
/*  - getTraceId (always non-null):    7 symbols (one per container).           */

int TPipe_Pipeline_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFailureAnalysis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Manifold_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_Manifold_getFailureAnalysis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Junction_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_Junction_getFailureAnalysis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Connector_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_Connector_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_MultiConnector_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_MultiConnector_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Splitter_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_Splitter_getFailureAnalysis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Splitter_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_DistributionGrid_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getFailureAnalysis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_getTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= Junction/Manifold workflow+summary setters (Cycle 48) ===*/
/*  5 new exports. The basic setters (setStrategy, setRounds, setVotingThreshold,  */
/*  setMaxNestedDepth, setModeratorIntervention on Junction; setMaxLoopIterations,    */
/*  setContextWindowSize, setTruncationMethod on Manifold) were already in the C ABI  */
/*  from cycles 29-30. setSummaryAgent on Junction takes a P2PInterface handle and    */
/*  lands in a follow-up cycle.                                                       */

int TPipe_Junction_setMemoryPolicyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* memory_policy_json);
int TPipe_Junction_setWorkflowRecipe(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

int TPipe_Manifold_setSummaryMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Manifold_setSummaryMiniBankKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_Manifold_setInjectSummaryIntoMiniBank(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);

/*============================================= ContextBank cache + extras (Cycle 49) ======================*/
/*  9 new exports closing the non-suspend ContextBank surface area.                  */
/*  configureCachePolicy / getCacheStatistics use hand-rolled JSON since             */
/*  CacheConfig/CacheStatistics are not @Serializable.                              */
/*  getBankedContextWindow / getContextFromBank return JSON-encoded ContextWindow.   */
/*  emplaceTodoList takes a JSON-encoded TodoList (@Serializable).                   */

int TPipe_ContextBank_configureCachePolicyJson(graal_isolatethread_t* thread, const char* cache_policy_json);
int TPipe_ContextBank_getCacheStatisticsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ContextBank_deletePersistingBankKey(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextBank_evictTodoListFromMemory(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_evictAllTodoListsFromMemory(graal_isolatethread_t* thread);
int TPipe_ContextBank_emplaceTodoListJson(graal_isolatethread_t* thread, const char* key, const char* todo_list_json, int allow_updates_only, int allow_completions_only, int persist_to_disk, int skip_remote);
int TPipe_ContextBank_getBankedContextWindowJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ContextBank_getContextFromBankJson(graal_isolatethread_t* thread, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_swapBank(graal_isolatethread_t* thread, const char* key, int copy);

/*============================================= PumpStation setters + ConverseHistory/Junction (Cycle 50) */
/*  25 new exports: 22 PumpStation simple setters (Int / Long / Double /     */
/*  Boolean), 2 ConverseHistory basics (getSize, clear), and 1 Junction    */
/*  setSummaryAgentHandle. The setters that take richer types (enum + bool, */
/*  suspend function, JSON object) are deferred.                            */

int TPipe_PumpStation_setMaxCompactionAttempts(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setChunkTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setMaxChunks(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setMaxParallelChunks(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setMaxCompactionBackups(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setHybridWholeHeadroom(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_PumpStation_setMaxHarnessTurns(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setMaxGoalFailAttempts(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setBlowoutThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_PumpStation_setMemoryUpdateTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, long value);
int TPipe_PumpStation_setMaxBlowoutRecoveries(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setMaxRepairPromptTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setSafePruneProtectRecentN(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setSafePruneHashWindow(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setSafePruneMaxToolArgLength(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setAsyncPathsAppendToTurnHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setAsyncAgentsAppendToTurnHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setAsyncJobsScopedToStation(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setJudgeJsonContractEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_setPathSafetyJsonContractEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*============================================= PumpStation getters (Cycle 54) ===========================*/
/*  21 new exports: per-field getters for the same fields that cycle 50    */
/*  shipped setters for, plus a few extras. The setters were shipped first */
/*  because writing values is more common than reading them at runtime,    */
/*  but the getters complete the read/write pair for the most-frequently-  */
/*  tweaked PumpStation knobs.                                              */

int TPipe_PumpStation_getMaxCompactionAttempts(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getChunkTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxChunks(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxParallelChunks(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxCompactionBackups(graal_isolatethread_t* thread, tpipe_handle_t handle);
double TPipe_PumpStation_getHybridWholeHeadroom(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxHarnessTurns(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxGoalFailAttempts(graal_isolatethread_t* thread, tpipe_handle_t handle);
double TPipe_PumpStation_getBlowoutThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_PumpStation_getMemoryUpdateTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxBlowoutRecoveries(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxRepairPromptTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxRawTurnHistorySize(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= PumpStation scalar batch 3 (cycle 102) ====================*/
/*  11 more accessors for private PumpStation fields. Most are simple
 *  get-only scalars; the 3 nullable types use the hasValue flag pattern
 *  (hasValue=0 means null, 1 means value is set). The Double is
 *  returned as two int halves (high, low) of its raw bit pattern. */

int TPipe_PumpStation_getAccumulatedInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getAccumulatedOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getLastHealthCheckTurn(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getLastSelectedPathName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getConsecutivePathCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_isHarnessIsReady(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PumpStation_getAsyncJobGracePeriodMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_PumpStation_setAsyncJobGracePeriodMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_getHealthAgentTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_PumpStation_getHealthAgentErrorRatioThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_bits_high, int* out_bits_low, int* out_has_value);

/*============================================= PumpStation scalars batch 4 (cycle 105) ================*/
/*  8 more read-only accessors for private PumpStation fields. Most are
 *  handle getters (returning a handle alias of an embedded P2PInterface
 *  or TokenBudgetSettings); the rest are enum ordinals and JSON lists.
 *  PumpStationConcurrencyMode ordinals: 0=Sync, 1=Async, 2=Concurrent. */

tpipe_handle_t TPipe_PumpStation_getDispatcherPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PumpStation_getHealthAgentConcurrencyMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setHealthAgentConcurrencyMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

int TPipe_PumpStation_getPausePhasesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getAdditionalHarnessAgentSlotsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_PumpStation_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getInternalAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getParentTokenBudgetSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PumpStation_getSafePruneProtectRecentN(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getSafePruneHashWindow(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getSafePruneMaxToolArgLength(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getJudgeJsonContractEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getPathSafetyJsonContractEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getAsyncPathsAppendToTurnHistory(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getAsyncAgentsAppendToTurnHistory(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getAsyncJobsScopedToStation(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_ConverseHistory_getSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ConverseHistory_clear(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ConverseHistory_getAtJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_ConverseHistory_removeAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_ConverseHistory_getHistoryJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Junction_setSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);

/*============================================= KillSwitch on 8 containers (Cycle 51) ====================*/
/*  24 new exports: getKillSwitchJson / setKillSwitchJson / clearKillSwitch   */
/*  on 8 container types (Pipeline, Manifold, Junction, Connector,           */
/*  MultiConnector, Splitter, PumpStation, DistributionGrid). Pipe already    */
/*  had its 3 from cycle 24.                                                   */

int TPipe_Pipeline_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_Pipeline_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_Manifold_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_Manifold_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_Junction_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_Junction_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_Connector_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Connector_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_Connector_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_MultiConnector_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MultiConnector_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_MultiConnector_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_Splitter_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Splitter_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_Splitter_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PumpStation_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_PumpStation_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGrid_getKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_setKillSwitchJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* kill_switch_json);
int TPipe_DistributionGrid_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= ContextLock (Cycle 20) =====================================*/
/*  com.TTT.Context.ContextLock singleton — lorebook + page-key locking. */

int TPipe_ContextLock_addLock(graal_isolatethread_t* thread, const char* key, const char* page_keys, int is_page_key);
int TPipe_ContextLock_removeLock(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextLock_isKeyLocked(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextLock_isPageLocked(graal_isolatethread_t* thread, const char* page_key);
int TPipe_ContextLock_getLockKeyCount(graal_isolatethread_t* thread);
int TPipe_ContextLock_getLockKeyAt(graal_isolatethread_t* thread, int index, char* buffer, int* buffer_size);
int TPipe_ContextLock_clearAllLocks(graal_isolatethread_t* thread);
int TPipe_ContextLock_enableRemoteLocking(graal_isolatethread_t* thread, int enabled);
int TPipe_ContextLock_isRemoteLockingEnabled(graal_isolatethread_t* thread);

/*============================================= ContextBank (Cycle 20) =====================================*/
/*  Memory management subset. Full surface (64 methods) lands in a later   */
/*  cycle. Cycle 20 ships evict + clearCache.                                */

int TPipe_ContextBank_evictFromMemory(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_evictAllFromMemory(graal_isolatethread_t* thread);
int TPipe_ContextBank_clearCache(graal_isolatethread_t* thread);

/*============================================= ContextBank CRUD (Cycle 34) =====================================*/

int TPipe_ContextBank_emplaceJson(graal_isolatethread_t* thread, const char* key, const char* context_json, int persist_to_disk, int skip_remote);
int TPipe_ContextBank_deleteKey(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextBank_getContextJson(graal_isolatethread_t* thread, const char* key, char* buffer, int* buffer_size);
int TPipe_ContextBank_contextWindowExists(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_getPageKeysJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ContextBank_getTodoListKeysJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ContextBank_setStorageMode(graal_isolatethread_t* thread, const char* key, int ordinal);
int TPipe_ContextBank_getStorageMode(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_clearBankedContext(graal_isolatethread_t* thread);
int TPipe_ContextBank_updateBankedContext(graal_isolatethread_t* thread, const char* context_json);
int TPipe_ContextBank_getBankedContextJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

/*============================================= P2PRequirements (cycle 103) ===================================*/
/*  Per-field accessors for the 11 simple P2PRequirements fields. The
 *  authMechanism field is a function-typed setter and is deferred to
 *  the Kotlin lambda FFI work. */

tpipe_handle_t TPipe_P2PRequirements_create(graal_isolatethread_t* thread);
int TPipe_P2PRequirements_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PRequirements_setRequireConverseInput(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getRequireConverseInput(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_setAllowAgentDuplication(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getAllowAgentDuplication(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_setAllowCustomContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getAllowCustomContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_setAllowCustomJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getAllowCustomJson(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_setAllowExternalConnections(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getAllowExternalConnections(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_setAllowMultiPageContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getAllowMultiPageContext(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PRequirements_setMaxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getMaxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_setMaxBinarySize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_P2PRequirements_getMaxBinarySize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_getAcceptedContentJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= KillSwitch (cycle 104) ===========================================*/
/*  Per-field accessors for the KillSwitch data class. The onTripped
 *  callback is a function-typed field and is deferred to the Kotlin
 *  lambda FFI work. The two token limit fields are nullable Int,
 *  encoded as outValue + outHasValue (1 = set, 0 = null = no limit). */

tpipe_handle_t TPipe_KillSwitch_create(graal_isolatethread_t* thread);
int TPipe_KillSwitch_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_KillSwitch_getInputTokenLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_KillSwitch_setInputTokenLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_KillSwitch_getOutputTokenLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_KillSwitch_setOutputTokenLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);


/*  Per-instance accessors for the PcpContext data class. 54 new
 *  exports covering the full public surface:
 *    - 2 lifecycle (create / release)
 *    - 8 scalar (transport, enableSessionAccessControl, enableBufferAccessControl, currentUserId × get/set)
 *    - 6 object (pythonOptions, kotlinOptions, javascriptOptions × getJson/setJson)
 *    - 18 complex-option list (stdioOptions, tpipeOptions, httpOptions × count/getJson/getAllJson/addJson/setJson/clear)
 *    - 20 string list (allowedDirectoryPaths, forbiddenDirectoryPaths, allowedFiles, forbiddenFiles × count/getString/getAllJson/addString/setJson/clear)
 *  The 3 add*OptionJson symbols are the C-side wrappers for the public
 *  addStdioOption / addTPipeOption / addHttpOption methods.
 *  Companion to the cycle 17/69 pcpRegistry* family that operates on
 *  the global PcpRegistry context. */

tpipe_handle_t TPipe_PcpContext_create(graal_isolatethread_t* thread);
int TPipe_PcpContext_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpContext_getTransport(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_setTransport(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

int TPipe_PcpContext_getEnableSessionAccessControl(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_setEnableSessionAccessControl(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PcpContext_getEnableBufferAccessControl(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_setEnableBufferAccessControl(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

int TPipe_PcpContext_getCurrentUserId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_setCurrentUserId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

int TPipe_PcpContext_getPythonOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_setPythonOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpContext_getKotlinOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_setKotlinOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpContext_getJavascriptOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_setJavascriptOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

int TPipe_PcpContext_getStdioOptionCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getStdioOptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_PcpContext_getStdioOptionsAllJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_addStdioOptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* option_json);
int TPipe_PcpContext_setStdioOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* list_json);
int TPipe_PcpContext_clearStdioOptions(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpContext_getTPipeOptionCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getTPipeOptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_PcpContext_getTPipeOptionsAllJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_addTPipeOptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* option_json);
int TPipe_PcpContext_setTPipeOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* list_json);
int TPipe_PcpContext_clearTPipeOptions(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpContext_getHttpOptionCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getHttpOptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_PcpContext_getHttpOptionsAllJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_addHttpOptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* option_json);
int TPipe_PcpContext_setHttpOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* list_json);
int TPipe_PcpContext_clearHttpOptions(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpContext_getAllowedDirectoryPathsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getAllowedDirectoryPathString(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_PcpContext_getAllowedDirectoryPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_addAllowedDirectoryPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpContext_setAllowedDirectoryPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* list_json);
int TPipe_PcpContext_clearAllowedDirectoryPaths(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpContext_getForbiddenDirectoryPathsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getForbiddenDirectoryPathString(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_PcpContext_getForbiddenDirectoryPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_addForbiddenDirectoryPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpContext_setForbiddenDirectoryPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* list_json);
int TPipe_PcpContext_clearForbiddenDirectoryPaths(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpContext_getAllowedFilesCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getAllowedFileString(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_PcpContext_getAllowedFilesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_addAllowedFile(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpContext_setAllowedFilesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* list_json);
int TPipe_PcpContext_clearAllowedFiles(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpContext_getForbiddenFilesCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getForbiddenFileString(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_PcpContext_getForbiddenFilesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpContext_addForbiddenFile(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpContext_setForbiddenFilesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* list_json);
int TPipe_PcpContext_clearForbiddenFiles(graal_isolatethread_t* thread, tpipe_handle_t handle);


/*  Standalone per-field handles for the 3 Pcp option data classes
 *  (StdioContextOptions, TPipeContextOptions, HttpContextOptions).
 *  Companion to the cycle 107 TPipe_PcpContext_* family that operates
 *  on the option lists. Pattern: 2 lifecycle + 2 ops per field
 *  (getJson / setJson). 64 new exports. */

tpipe_handle_t TPipe_StdioContextOptions_create(graal_isolatethread_t* thread);
int TPipe_StdioContextOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_StdioContextOptions_getCommand(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setCommand(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getArgs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setArgs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getExecutionMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setExecutionMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getBufferId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setBufferId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getKeepSessionAlive(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setKeepSessionAlive(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getBufferPersistence(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setBufferPersistence(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getMaxBufferSize(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setMaxBufferSize(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TPipeContextOptions_create(graal_isolatethread_t* thread);
int TPipe_TPipeContextOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_TPipeContextOptions_getFunctionName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TPipeContextOptions_setFunctionName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TPipeContextOptions_getDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TPipeContextOptions_setDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TPipeContextOptions_getParams(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TPipeContextOptions_setParams(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_HttpContextOptions_create(graal_isolatethread_t* thread);
int TPipe_HttpContextOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_HttpContextOptions_getBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getEndpoint(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setEndpoint(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getRequestBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setRequestBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getAllowedMethods(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setAllowedMethods(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getHeaders(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setHeaders(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getAuthType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setAuthType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getAuthCredentials(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setAuthCredentials(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getAllowedHosts(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setAllowedHosts(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getFollowRedirects(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setFollowRedirects(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HttpContextOptions_getDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpContextOptions_setDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  Standalone per-field handles for the PcP request DTOs
 *  (PcPRequest, PcPRequestList). These are the DTOs that
 *  PcpRegistry.executeRequest* consumes. 22 new exports. */

tpipe_handle_t TPipe_PcpRequest_create(graal_isolatethread_t* thread);
int TPipe_PcpRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpRequest_getStdioContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setStdioContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpRequest_getTPipeContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setTPipeContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpRequest_getHttpContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setHttpContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpRequest_getPythonContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setPythonContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpRequest_getKotlinContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setKotlinContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpRequest_getJavascriptContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setJavascriptContextOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpRequest_getArgumentsOrFunctionParams(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setArgumentsOrFunctionParams(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PcpRequest_getCallParams(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PcpRequest_setCallParams(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_PcpRequestList_create(graal_isolatethread_t* thread);
int TPipe_PcpRequestList_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_PcpRequestList_getRequests(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);


/*  Standalone per-field handles for 3 Pipe data classes:
 *  TokenUsage (var fields, get+set), TruncationPreview (val fields,
 *  get only), BudgetAllocations (val fields, get only). 30 new exports. */

tpipe_handle_t TPipe_TokenUsage_create(graal_isolatethread_t* thread);
int TPipe_TokenUsage_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_TokenUsage_getInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TokenUsage_getOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TokenUsage_getChildPipeTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setChildPipeTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TokenUsage_getTotalInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setTotalInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TokenUsage_getTotalOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setTotalOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TruncationPreview_create(graal_isolatethread_t* thread);
int TPipe_TruncationPreview_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_TruncationPreview_getWouldTruncate(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationPreview_getTotalTokensBefore(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationPreview_getTotalTokensAfter(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationPreview_getTokensSaved(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationPreview_getWorkingContextWindowSpace(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationPreview_getAllocations(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationPreview_getPerPagePreviews(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_BudgetAllocations_create(graal_isolatethread_t* thread);
int TPipe_BudgetAllocations_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_BudgetAllocations_getContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BudgetAllocations_getSystemPromptTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BudgetAllocations_getMaxOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BudgetAllocations_getReasoningBudgetTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BudgetAllocations_getUserPromptTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BudgetAllocations_getBinaryTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BudgetAllocations_getAvailableForContext(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);


/*  Standalone per-field handles for 5 P2P data classes:
 *  AgentRequest (5 var), CustomJsonSchema (1 var), P2PRejection
 *  (2 var), P2PTrustedRegistryAdmissionPolicy (4 var),
 *  P2PTrustedRegistryImportCollision (5 var). 44 new exports. */

tpipe_handle_t TPipe_AgentRequest_create(graal_isolatethread_t* thread);
int TPipe_AgentRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_AgentRequest_getAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentRequest_setAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentRequest_getPromptSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentRequest_setPromptSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentRequest_getPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentRequest_setPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentRequest_getContent(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentRequest_setContent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentRequest_getPcpRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentRequest_setPcpRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_CustomJsonSchema_create(graal_isolatethread_t* thread);
int TPipe_CustomJsonSchema_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_CustomJsonSchema_getSchemaContainer(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CustomJsonSchema_setSchemaContainer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PRejection_create(graal_isolatethread_t* thread);
int TPipe_P2PRejection_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PRejection_getErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRejection_setErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PRejection_getReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PRejection_setReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PTrustedRegistryAdmissionPolicy_create(graal_isolatethread_t* thread);
int TPipe_P2PTrustedRegistryAdmissionPolicy_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PTrustedRegistryAdmissionPolicy_getRequireVerificationEvidence(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryAdmissionPolicy_setRequireVerificationEvidence(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistryAdmissionPolicy_getMinimumRemainingLeaseMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryAdmissionPolicy_setMinimumRemainingLeaseMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistryAdmissionPolicy_getRequireActiveModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryAdmissionPolicy_setRequireActiveModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistryAdmissionPolicy_getSourceLabel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryAdmissionPolicy_setSourceLabel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PTrustedRegistryImportCollision_create(graal_isolatethread_t* thread);
int TPipe_P2PTrustedRegistryImportCollision_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PTrustedRegistryImportCollision_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryImportCollision_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistryImportCollision_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryImportCollision_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistryImportCollision_getAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryImportCollision_setAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistryImportCollision_getReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryImportCollision_setReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistryImportCollision_getRecordedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistryImportCollision_setRecordedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  Standalone per-field handles for 3 P2P hosted registry data
 *  classes: P2PHostedRegistryListingStats (7 Int), P2PHostedListingLease
 *  (3 String + 1 Long + 1 Bool), P2PHostedListingMetadata (2 String +
 *  2 List<String> + 1 enum + 2 Long). 40 new exports. */

tpipe_handle_t TPipe_P2PHostedRegistryListingStats_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryListingStats_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryListingStats_getTotalCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListingStats_setTotalCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListingStats_getActiveCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListingStats_setActiveCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListingStats_getPendingCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListingStats_setPendingCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListingStats_getHiddenCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListingStats_setHiddenCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListingStats_getAgentCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListingStats_setAgentCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListingStats_getGridNodeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListingStats_setGridNodeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListingStats_getGridRegistryCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListingStats_setGridRegistryCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedListingLease_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedListingLease_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedListingLease_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingLease_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingLease_getLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingLease_setLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingLease_getOwnerRef(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingLease_setOwnerRef(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingLease_getExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingLease_setExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingLease_getRenewalRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingLease_setRenewalRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedListingMetadata_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedListingMetadata_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedListingMetadata_getTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingMetadata_getSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingMetadata_getCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingMetadata_getTags(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setTags(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingMetadata_getVisibility(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setVisibility(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingMetadata_getSearchableText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setSearchableText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingMetadata_getCreatedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setCreatedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedListingMetadata_getUpdatedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedListingMetadata_setUpdatedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  Standalone per-field handles for 3 P2P hosted registry models:
 *  P2PHostedRegistryStatus (5 of 6 simple fields, skip nested stats),
 *  P2PHostedRegistryInfo (10 of 11 fields, skip nested protocolVersion),
 *  P2PHostedRegistryMutationResult (2 of 4 simple fields, skip nullable
 *  nested). 40 new exports. */

tpipe_handle_t TPipe_P2PHostedRegistryStatus_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryStatus_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryStatus_getRegistryName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryStatus_setRegistryName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryStatus_getDurableStoreKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryStatus_setDurableStoreKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryStatus_getAuditEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryStatus_setAuditEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryStatus_getOperatorManaged(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryStatus_setOperatorManaged(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryStatus_getLastExpirySweepEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryStatus_setLastExpirySweepEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryInfo_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryInfo_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryInfo_getRegistryName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setRegistryName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getSupportedListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setSupportedListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getRequireAuthForRead(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setRequireAuthForRead(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getRequireAuthForWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setRequireAuthForWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getAllowAnonymousPublish(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setAllowAnonymousPublish(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getListingCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setListingCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getActiveListingCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setActiveListingCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getDurableStoreKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setDurableStoreKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getAuditEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setAuditEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryInfo_getOperatorManaged(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryInfo_setOperatorManaged(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryMutationResult_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryMutationResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryMutationResult_getAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryMutationResult_setAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryMutationResult_getRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryMutationResult_setRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  Nested handle-aliasing for data class fields. 14 new exports:
 *  8 for DistributionGridProtocolVersion (3 Int + 2 lifecycle) and
 *  6 nested-field handle pairs (3 fields × 2 symbols each).
 *  get returns a handle aliasing the parent's nested object (or 0
 *  if the field is null). set replaces the parent's nested field
 *  with the child handle's target object. */

tpipe_handle_t TPipe_DistributionGridProtocolVersion_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridProtocolVersion_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridProtocolVersion_getMajor(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridProtocolVersion_setMajor(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridProtocolVersion_getMinor(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridProtocolVersion_setMinor(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridProtocolVersion_getPatch(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridProtocolVersion_setPatch(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryStatus_getStatsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryStatus_setStatsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PHostedRegistryInfo_getProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryInfo_setProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PHostedRegistryMutationResult_getLeaseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryMutationResult_setLeaseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);


/*  P2PTransport + 3 more nested handle pairs on P2PDescriptor.
 *  14 new exports: 8 for P2PTransport (3 fields + 2 lifecycle) and
 *  6 for 3 nested-field handle pairs (pcpDescriptor, requestTemplate,
 *  transport). Uses the cycle 114 findOrAllocate pattern. */

tpipe_handle_t TPipe_P2PTransport_create(graal_isolatethread_t* thread);
int TPipe_P2PTransport_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PTransport_getTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTransport_setTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTransport_getTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTransport_setTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTransport_getTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTransport_setTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PDescriptor_getPcpDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setPcpDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PDescriptor_getRequestTemplateHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setRequestTemplateHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PDescriptor_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PDescriptor_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);


/*  Per-field handles for 6 P2P hosted registry request envelopes.
 *  40 new exports. The `listing` nested field on Publish and Update
 *  requests is skipped (deferred to a follow-up cycle). */

tpipe_handle_t TPipe_P2PHostedRegistryPublishRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryPublishRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryPublishRequest_getRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryPublishRequest_setRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryPublishRequest_getReplaceExisting(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryPublishRequest_setReplaceExisting(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryUpdateRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryUpdateRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryUpdateRequest_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryUpdateRequest_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryUpdateRequest_getLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryUpdateRequest_setLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryUpdateRequest_getRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryUpdateRequest_setRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryRenewRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryRenewRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryRenewRequest_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRenewRequest_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryRenewRequest_getLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRenewRequest_setLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryRenewRequest_getRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRenewRequest_setRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryRemoveRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryRemoveRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryRemoveRequest_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRemoveRequest_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryRemoveRequest_getLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRemoveRequest_setLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryGetRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryGetRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryGetRequest_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryGetRequest_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryModerateRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryModerateRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryModerateRequest_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryModerateRequest_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryModerateRequest_getModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryModerateRequest_setModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryModerateRequest_getReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryModerateRequest_setReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  P2PHostedRegistryListing per-field handles + 3 nested handle
 *  pairs. 16 new exports. The 2 grid advertisement fields are
 *  skipped (deferred — their types need to be exposed first). */

tpipe_handle_t TPipe_P2PHostedRegistryListing_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryListing_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PHostedRegistryListing_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListing_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListing_getKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListing_setKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListing_getModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListing_setModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryListing_getAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryListing_setAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryListing_getMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryListing_setMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PHostedRegistryListing_getPublicDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryListing_setPublicDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PHostedRegistryListing_getLeaseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryListing_setLeaseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);


/*  Closes the 3 deferred `listing` fields from cycles 113 and 116.
 *  Uses the cycle 117 P2PHostedRegistryListing HandleKind + the
 *  cycle 114 handle-aliasing pattern. 6 new exports. */

tpipe_handle_t TPipe_P2PHostedRegistryMutationResult_getListingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryMutationResult_setListingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PHostedRegistryPublishRequest_getListingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryPublishRequest_setListingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PHostedRegistryUpdateRequest_getListingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryUpdateRequest_setListingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);


/*  Exposes the 2 grid advertisement data classes
 *  (DistributionGridNodeAdvertisement, DistributionGridRegistryAdvertisement)
 *  and uses them to close the 2 cycle 117 deferred grid advertisement
 *  fields on P2PHostedRegistryListing. 22 new exports. The nested
 *  fields within the grid types are still skipped (deferred). */

tpipe_handle_t TPipe_DistributionGridNodeAdvertisement_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridNodeAdvertisement_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridNodeAdvertisement_getRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeAdvertisement_setRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeAdvertisement_getAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeAdvertisement_setAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeAdvertisement_getDiscoveredAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeAdvertisement_setDiscoveredAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeAdvertisement_getExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeAdvertisement_setExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridRegistryAdvertisement_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRegistryAdvertisement_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridRegistryAdvertisement_getAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryAdvertisement_setAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryAdvertisement_getDiscoveredAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryAdvertisement_setDiscoveredAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryAdvertisement_getExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryAdvertisement_setExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryListing_getGridNodeAdvertisementHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryListing_setGridNodeAdvertisementHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PHostedRegistryListing_getGridRegistryAdvertisementHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryListing_setGridRegistryAdvertisementHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);


/*  Exposes 3 grid metadata data classes
 *  (DistributionGridNodeMetadata, DistributionGridRegistrationLease,
 *  DistributionGridRegistryMetadata) and uses them to close the
 *  5 cycle 119 deferred nested fields on the grid advertisement
 *  types. 44 new exports. List<X> fields and inner data classes
 *  (TracePolicy, RoutingPolicy) are still skipped. */

tpipe_handle_t TPipe_DistributionGridRegistrationLease_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRegistrationLease_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridRegistrationLease_getLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationLease_setLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationLease_getNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationLease_setNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationLease_getRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationLease_setRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationLease_getGrantedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationLease_setGrantedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationLease_getExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationLease_setExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationLease_getRenewalRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationLease_setRenewalRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridRegistryMetadata_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRegistryMetadata_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridRegistryMetadata_getRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryMetadata_setRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryMetadata_getTrustDomainId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryMetadata_setTrustDomainId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryMetadata_getBootstrapTrusted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryMetadata_setBootstrapTrusted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryMetadata_getLeaseRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryMetadata_setLeaseRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryMetadata_getDefaultLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryMetadata_setDefaultLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryMetadata_getMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryMetadata_setMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridNodeMetadata_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridNodeMetadata_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridNodeMetadata_getNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeMetadata_setNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeMetadata_getRequiresHandshake(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeMetadata_setRequiresHandshake(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeMetadata_getActsAsRegistry(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeMetadata_setActsAsRegistry(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridNodeAdvertisement_getDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNodeAdvertisement_setDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridNodeAdvertisement_getMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNodeAdvertisement_setMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridNodeAdvertisement_getLeaseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNodeAdvertisement_setLeaseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridRegistryAdvertisement_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRegistryAdvertisement_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridRegistryAdvertisement_getMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRegistryAdvertisement_setMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);


/*  Exposes 2 inner data classes (DistributionGridTracePolicy,
 *  DistributionGridRoutingPolicy) and uses them to close the 2 cycle
 *  120 deferred defaultTracePolicy and defaultRoutingPolicy fields
 *  on DistributionGridNodeMetadata. 38 new exports. List<String>
 *  fields on DistributionGridTracePolicy are still skipped. */

tpipe_handle_t TPipe_DistributionGridTracePolicy_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridTracePolicy_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridTracePolicy_getAllowTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridTracePolicy_setAllowTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridTracePolicy_getAllowTracePersistence(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridTracePolicy_setAllowTracePersistence(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridTracePolicy_getRequireRedaction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridTracePolicy_setRequireRedaction(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridTracePolicy_getRejectNonCompliantNodes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridTracePolicy_setRejectNonCompliantNodes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridRoutingPolicy_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRoutingPolicy_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_DistributionGridRoutingPolicy_getCompletionReturnMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setCompletionReturnMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRoutingPolicy_getFailureReturnMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setFailureReturnMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRoutingPolicy_getReturnAfterFirstLocalWork(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setReturnAfterFirstLocalWork(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRoutingPolicy_getAllowRetrySamePeer(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setAllowRetrySamePeer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRoutingPolicy_getMaxRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setMaxRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRoutingPolicy_getAllowAlternatePeers(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setAllowAlternatePeers(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRoutingPolicy_getMaxHopCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setMaxHopCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRoutingPolicy_getAllowRemotePcpForwarding(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRoutingPolicy_setAllowRemotePcpForwarding(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_DistributionGridRoutingPolicy_getExplicitReturnTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRoutingPolicy_setExplicitReturnTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_DistributionGridNodeMetadata_getDefaultTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNodeMetadata_setDefaultTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridNodeMetadata_getDefaultRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNodeMetadata_setDefaultRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);


/*  Adds per-field accessors for the 7 MutableList<X> fields that
 *  were deferred in cycles 119/120/121. The List dispatch in
 *  optionFieldSetJson got 2 new cases this cycle (List<Transport>
 *  via hand-parse, List<DistributionGridProtocolVersion> via
 *  Util.deserialize inline static call site). 14 new exports. */

int TPipe_DistributionGridNodeMetadata_getSupportedProtocolVersions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeMetadata_setSupportedProtocolVersions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeMetadata_getRoleCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeMetadata_setRoleCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeMetadata_getRegistryMemberships(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeMetadata_setRegistryMemberships(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridNodeMetadata_getSupportedTransports(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNodeMetadata_setSupportedTransports(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

int TPipe_DistributionGridRegistryMetadata_getSupportedProtocolVersions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryMetadata_setSupportedProtocolVersions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

int TPipe_DistributionGridTracePolicy_getAllowedStorageClasses(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridTracePolicy_setAllowedStorageClasses(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridTracePolicy_getDisallowedStorageClasses(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridTracePolicy_setDisallowedStorageClasses(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  Adds 3 new HandleKinds for the P2P hosted registry facet types:
 *  P2PHostedRegistryFacetRequest (lifecycle only; query field deferred),
 *  P2PHostedRegistryFacetBucket (lifecycle + 2 simple fields), and
 *  P2PHostedRegistryFacetResult (lifecycle + 2 scalars + 7 List<FacetBucket>
 *  fields). The 7 List fields share a single new dispatch case in
 *  optionFieldSetJson for List<P2PHostedRegistryFacetBucket>. 28 new
 *  exports total. */

tpipe_handle_t TPipe_P2PHostedRegistryFacetRequest_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryFacetRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

tpipe_handle_t TPipe_P2PHostedRegistryFacetBucket_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryFacetBucket_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryFacetBucket_getValue(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetBucket_setValue(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetBucket_getCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetBucket_setCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryFacetResult_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryFacetResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryFacetResult_getAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getTags(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setTags(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getTransportMethods(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setTransportMethods(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getAuthRequirements(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setAuthRequirements(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getTrustDomains(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setTrustDomains(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryFacetResult_getModerationStates(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryFacetResult_setModerationStates(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  Adds 3 new HandleKinds for the P2P hosted registry audit types:
 *  P2PHostedRegistryAuditRecord (8 simple fields including a nullable
 *  enum), P2PHostedRegistryAuditQuery (6 simple + 2 List<enum>), and
 *  P2PHostedRegistryAuditQueryResult (3 simple + 1 List<AuditRecord>).
 *  The auditRecord get path is hand-built JSON due to AOT-stripped
 *  serializer (cycle 123 FacetBucket pattern). 46 new exports total. */

tpipe_handle_t TPipe_P2PHostedRegistryAuditRecord_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryAuditRecord_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryAuditRecord_getRecordId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setRecordId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditRecord_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditRecord_getListingKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setListingKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditRecord_getAction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setAction(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditRecord_getPrincipalRef(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setPrincipalRef(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditRecord_getReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditRecord_getModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setModerationState(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditRecord_getOccurredAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditRecord_setOccurredAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryAuditQuery_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryAuditQuery_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryAuditQuery_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQuery_getActions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setActions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQuery_getPrincipalRef(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setPrincipalRef(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQuery_getListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQuery_getOccurredAfterEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setOccurredAfterEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQuery_getOccurredBeforeEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setOccurredBeforeEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQuery_getOffset(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setOffset(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQuery_getLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQuery_setLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryAuditQueryResult_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryAuditQueryResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryAuditQueryResult_getAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQueryResult_setAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQueryResult_getRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQueryResult_setRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQueryResult_getTotalCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQueryResult_setTotalCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryAuditQueryResult_getResults(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryAuditQueryResult_setResults(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


/*  Adds 3 new HandleKinds: P2PHostedRegistryInfo (already wired in an
 *  earlier cycle; this cycle adds the kind to make those 24 symbols
 *  functional), P2PHostedRegistryQuery (24 fields), and
 *  P2PHostedRegistryQueryResult (4 simple fields; results deferred).
 *  Closes the cycle 123 deferred FacetRequest.query field with a
 *  nested handle pair (now that P2PHostedRegistryQuery is a
 *  HandleKind). 62 new exports total. */

tpipe_handle_t TPipe_P2PHostedRegistryQuery_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryQuery_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryQuery_getTextQuery(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setTextQuery(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getExactTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setExactTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getTitlePrefix(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setTitlePrefix(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setListingKinds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getTags(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setTags(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getTransportMethods(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setTransportMethods(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getRequiresAuth(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setRequiresAuth(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getContextProtocols(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setContextProtocols(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getSupportedContentTypes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setSupportedContentTypes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getSkillOrCapabilityFilters(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setSkillOrCapabilityFilters(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getTrustDomainIds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setTrustDomainIds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getRegistryIds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setRegistryIds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getActsAsRegistry(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setActsAsRegistry(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getModerationStates(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setModerationStates(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getVerifiedOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setVerifiedOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getHealthyOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setHealthyOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getCreatedAfterEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setCreatedAfterEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getCreatedBeforeEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setCreatedBeforeEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getUpdatedAfterEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setUpdatedAfterEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getUpdatedBeforeEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setUpdatedBeforeEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getOffset(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setOffset(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQuery_getSortMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQuery_setSortMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryQueryResult_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryQueryResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryQueryResult_getAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQueryResult_setAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQueryResult_getRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQueryResult_setRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQueryResult_getTotalCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQueryResult_setTotalCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQueryResult_getHasMore(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQueryResult_setHasMore(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryQueryResult_getResults(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryQueryResult_setResults(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PHostedRegistryFacetRequest_getQueryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryFacetRequest_setQueryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_P2PHostedRegistryRpcMessage_create(graal_isolatethread_t* thread);
int TPipe_P2PHostedRegistryRpcMessage_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryRpcMessage_getMessageType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRpcMessage_setMessageType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryRpcMessage_getPayloadType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRpcMessage_setPayloadType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PHostedRegistryRpcMessage_getPayloadJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryRpcMessage_setPayloadJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_P2PHostedRegistryRpcMessage_getProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryRpcMessage_setProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_P2PAgentListing_create(graal_isolatethread_t* thread);
int TPipe_P2PAgentListing_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PAgentListing_getConcurrencyMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PAgentListing_setConcurrencyMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_P2PAgentListing_getDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PAgentListing_setDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PAgentListing_getRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PAgentListing_setRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_P2PTrustedRegistrySource_create(graal_isolatethread_t* thread);
int TPipe_P2PTrustedRegistrySource_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PTrustedRegistrySource_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySource_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Adds 1 new HandleKind: P2PHostedRegistryRpcMessage (3 simple + 1
 *  enum + 1 nested). 12 new exports total. P2PHostedRegistryListingStats
 *  (16) and P2PHostedRegistryStatus (12) were already wired up in
 *  earlier cycles — their existing 28 symbols become functional now
 *  that the AOT entry is in place. */
int TPipe_P2PTrustedRegistrySource_getAutoPullOnRegister(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySource_setAutoPullOnRegister(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySource_getIncludeInAutoRefresh(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySource_setIncludeInAutoRefresh(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySource_getAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySource_setAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySource_getTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySource_setTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_P2PTrustedRegistrySource_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PTrustedRegistrySource_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PTrustedRegistrySource_getQueryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PTrustedRegistrySource_setQueryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_P2PTrustedRegistrySource_getAdmissionPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PTrustedRegistrySource_setAdmissionPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_P2PTrustedImportedAgentInfo_create(graal_isolatethread_t* thread);
int TPipe_P2PTrustedImportedAgentInfo_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PTrustedImportedAgentInfo_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedImportedAgentInfo_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedImportedAgentInfo_getAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedImportedAgentInfo_setAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedImportedAgentInfo_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedImportedAgentInfo_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedImportedAgentInfo_getImportedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedImportedAgentInfo_setImportedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedImportedAgentInfo_getAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedImportedAgentInfo_setAttestationRef(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedImportedAgentInfo_getSourceLabel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedImportedAgentInfo_setSourceLabel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_P2PTrustedRegistrySourceStatus_create(graal_isolatethread_t* thread);
int TPipe_P2PTrustedRegistrySourceStatus_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PTrustedRegistrySourceStatus_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySourceStatus_getLastPullAttemptEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySourceStatus_getLastSuccessfulPullEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySourceStatus_getLastFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySourceStatus_getImportedAgentCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySourceStatus_getCollisionCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PTrustedRegistrySourceStatus_setLastFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySourceStatus_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySourceStatus_setLastPullAttemptEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySourceStatus_setLastSuccessfulPullEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySourceStatus_setLastFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySourceStatus_setImportedAgentCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PTrustedRegistrySourceStatus_setCollisionCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
/*  Adds 2 new HandleKinds:
 *  DistributionGridHandshakeRequest (8 fields: 4 simple + 2 List +
 *  4 nested HandleKinds) and DistributionGridHandshakeResponse
 *  (5 fields: 2 simple + 3 NESTED NULLABLE — uses
 *  setNullableNestedHandle from cycle 129). 34 new exports. */

tpipe_handle_t TPipe_DistributionGridHandshakeRequest_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridHandshakeRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeRequest_getRequesterNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHandshakeRequest_setRequesterNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHandshakeRequest_getRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHandshakeRequest_setRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHandshakeRequest_getSupportedProtocolVersions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHandshakeRequest_setSupportedProtocolVersions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHandshakeRequest_getAcceptedTransports(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHandshakeRequest_setAcceptedTransports(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHandshakeRequest_getRequestedSessionDurationSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHandshakeRequest_setRequestedSessionDurationSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridHandshakeRequest_getRequesterMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeRequest_setRequesterMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridHandshakeRequest_getTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeRequest_setTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridHandshakeRequest_getCredentialPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeRequest_setCredentialPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridHandshakeRequest_getAcceptedRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeRequest_setAcceptedRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_DistributionGridHandshakeResponse_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridHandshakeResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeResponse_getAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHandshakeResponse_setAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHandshakeResponse_getRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHandshakeResponse_setRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridHandshakeResponse_getNegotiatedProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeResponse_setNegotiatedProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridHandshakeResponse_getNegotiatedPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeResponse_setNegotiatedPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridHandshakeResponse_getSessionRecordHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHandshakeResponse_setSessionRecordHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
/*  Adds 2 new HandleKinds:
 *  DistributionGridRegistryQueryResult (4 fields: 3 simple + 1
 *  List<DistributionGridNodeAdvertisement> — AOT-stripped
 *  serializer, hand-built in get path) and
 *  DistributionGridRpcMessage (7 fields: 5 simple + 1 enum + 1
 *  nested HandleKind + 1 NESTED NULLABLE). 30 new exports. */

tpipe_handle_t TPipe_DistributionGridRegistryQueryResult_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRegistryQueryResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRegistryQueryResult_getRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQueryResult_setRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQueryResult_getAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQueryResult_setAccepted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQueryResult_getRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQueryResult_setRejectionReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQueryResult_getCandidates(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQueryResult_setCandidates(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridRpcMessage_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRpcMessage_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRpcMessage_getMessageType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRpcMessage_setMessageType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRpcMessage_getSenderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRpcMessage_setSenderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRpcMessage_getTargetId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRpcMessage_setTargetId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRpcMessage_getPayloadType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRpcMessage_setPayloadType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRpcMessage_getPayloadJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRpcMessage_setPayloadJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridRpcMessage_getProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRpcMessage_setProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridRpcMessage_getSessionRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRpcMessage_setSessionRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
/*  Adds 1 new HandleKind: DistributionGridMemoryPolicy (12 fields:
 *  11 simple + 1 nested HandleKind for truncationSettings). 26 new
 *  exports total. The 3 @Transient fields (summarizer lambda, summaryAgent
 *  P2PInterface, truncationSettings) are partially exposed — only
 *  truncationSettings is exposable as a nested handle pair. */

tpipe_handle_t TPipe_DistributionGridMemoryPolicy_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridMemoryPolicy_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridMemoryPolicy_getOutboundTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setOutboundTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getSafetyReserveTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setSafetyReserveTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getMinimumCriticalBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setMinimumCriticalBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getMinimumRecentBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setMinimumRecentBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getMaxExecutionNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setMaxExecutionNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getMaxHopRecords(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setMaxHopRecords(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getEnableSummarization(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setEnableSummarization(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getMaxSummaryCharacters(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setMaxSummaryCharacters(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getRedactContentSections(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setRedactContentSections(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryPolicy_getRedactTraceMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryPolicy_setRedactTraceMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridMemoryPolicy_getTruncationSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridMemoryPolicy_setTruncationSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*  Adds 2 new HandleKinds:
 *  DistributionGridRegistryQuery (7 fields: 5 simple + 2 List types)
 *  and DistributionGridSessionRecord (8 fields: 6 simple + 2
 *  nested HandleKinds). 34 new exports total. */

tpipe_handle_t TPipe_DistributionGridRegistryQuery_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRegistryQuery_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRegistryQuery_getRequiredCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQuery_setRequiredCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQuery_getAcceptedTransports(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQuery_setAcceptedTransports(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQuery_getRegistryIds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQuery_setRegistryIds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQuery_getTrustDomainIds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQuery_setTrustDomainIds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQuery_getRequireHealthy(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQuery_setRequireHealthy(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQuery_getFreshnessWindowSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQuery_setFreshnessWindowSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistryQuery_getPolicyCompatibilityNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistryQuery_setPolicyCompatibilityNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridSessionRecord_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridSessionRecord_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridSessionRecord_getSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRecord_setSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRecord_getRequesterNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRecord_setRequesterNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRecord_getResponderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRecord_setResponderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRecord_getRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRecord_setRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRecord_getExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRecord_setExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRecord_getInvalidated(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRecord_setInvalidated(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRecord_getInvalidationReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRecord_setInvalidationReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridSessionRecord_getNegotiatedProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridSessionRecord_setNegotiatedProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridSessionRecord_getNegotiatedPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridSessionRecord_setNegotiatedPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
/*  Adds 5 new HandleKinds for the remaining grid protocol types:
 *  DistributionGridCredentialPolicy (5 simple fields incl. 1 map),
 *  DistributionGridNegotiatedPolicy (1 list + 4 nested HandleKinds),
 *  DistributionGridSessionRef (5 simple), DistributionGridPublicListingOptions
 *  (5 simple incl. 2 lists), and DistributionGridBootstrapCatalogSource
 *  (4 simple + 2 nested HandleKinds). 74 new exports total. */

tpipe_handle_t TPipe_DistributionGridCredentialPolicy_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridCredentialPolicy_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridCredentialPolicy_getForwardSecrets(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridCredentialPolicy_setForwardSecrets(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridCredentialPolicy_getCredentialRefs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridCredentialPolicy_setCredentialRefs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridCredentialPolicy_getPerHopCredentialRefs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridCredentialPolicy_setPerHopCredentialRefs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridCredentialPolicy_getAllowCredentialTransforms(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridCredentialPolicy_setAllowCredentialTransforms(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridCredentialPolicy_getDenySecretPropagation(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridCredentialPolicy_setDenySecretPropagation(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridNegotiatedPolicy_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridNegotiatedPolicy_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNegotiatedPolicy_getStorageClasses(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridNegotiatedPolicy_setStorageClasses(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridSessionRef_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridSessionRef_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridSessionRef_getSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRef_setSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRef_getRequesterNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRef_setRequesterNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRef_getResponderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRef_setResponderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRef_getRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRef_setRegistryId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSessionRef_getExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSessionRef_setExpiresAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridPublicListingOptions_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridPublicListingOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridPublicListingOptions_getTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingOptions_setTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingOptions_getSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingOptions_setSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingOptions_getCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingOptions_setCategories(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingOptions_getTags(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingOptions_setTags(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingOptions_getRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingOptions_setRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridBootstrapCatalogSource_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridBootstrapCatalogSource_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBootstrapCatalogSource_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSource_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSource_getAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSource_setAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSource_getTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSource_setTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSource_getAutoPullOnInit(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSource_setAutoPullOnInit(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridNegotiatedPolicy_getProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNegotiatedPolicy_setProtocolVersionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridNegotiatedPolicy_getTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNegotiatedPolicy_setTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridNegotiatedPolicy_getCredentialPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNegotiatedPolicy_setCredentialPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridNegotiatedPolicy_getRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridNegotiatedPolicy_setRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_DistributionGridBootstrapCatalogSource_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBootstrapCatalogSource_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridBootstrapCatalogSource_getQueryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBootstrapCatalogSource_setQueryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*  Adds 3 new HandleKinds: DistributionGridRegistrationRequest (6 fields:
 *  4 simple + 1 nested + 1 NESTED NULLABLE),
 *  DistributionGridPublicListingAutoRenewStatus (9 fields: 8 simple + 1
 *  enum), and DistributionGridBootstrapCatalogSourceStatus (6 fields: all
 *  simple). 46 new exports total. */

tpipe_handle_t TPipe_DistributionGridRegistrationRequest_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRegistrationRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRegistrationRequest_getLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationRequest_setLeaseId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationRequest_getRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationRequest_setRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationRequest_getHealthSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationRequest_setHealthSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridRegistrationRequest_getRestateCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridRegistrationRequest_setRestateCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_DistributionGridRegistrationRequest_getMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRegistrationRequest_setMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridRegistrationRequest_getDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRegistrationRequest_setDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_DistributionGridPublicListingAutoRenewStatus_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridPublicListingAutoRenewStatus_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getRenewalId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setRenewalId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setListingId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getListingKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setListingKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getRenewEveryMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setRenewEveryMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getActive(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setActive(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getLastRenewAttemptEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setLastRenewAttemptEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getLastRenewSuccessEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setLastRenewSuccessEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridPublicListingAutoRenewStatus_getLastFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridPublicListingAutoRenewStatus_setLastFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridBootstrapCatalogSourceStatus_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_getLastPullAttemptEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_setLastPullAttemptEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_getLastSuccessfulPullEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_setLastSuccessfulPullEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_getLastFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_setLastFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_getAcceptedRegistryCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_setAcceptedRegistryCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_getTrustRejectedCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalogSourceStatus_setTrustRejectedCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 146: 1 new TPipe_* export. Binds a C function pointer
 *  (registered via TPipe_RegisterLambda) to a function-typed field on a
 *  Kotlin object. The C function fires through the existing
 *  CallbackRegistry + NativeCallbackDispatcher FFM machinery.
 *  token=0 clears the field (sets it to null).
 *  P2PRegistry is a singleton (no handle).
 *  P2PHostedRegistry.authMechanism is deferred: the field is on the
 *  nested P2PHostedRegistryPolicySettings, not on P2PHostedRegistry
 *  directly, so a different API design is needed. */

int TPipe_P2PRegistry_setGlobalAuthMechanismCallback(graal_isolatethread_t* thread, tpipe_callback_token_t token);

/*  Cycle 189: 1 new TPipe_* export. Binds a C function pointer
 *  to the `factory: (suspend () -> P2PInterface)?` field on the
 *  P2PRegistry singleton. The C function (HANDLE_NOARGS_CALLBACK
 *  kind 10) takes no args and returns a tpipe_handle_t pointing
 *  to a registered P2PInterface. token = 0 clears the field.
 *
 *  The P2PRegistry is a Kotlin object singleton, so this entry
 *  point does not take a handle. */

int TPipe_P2PRegistry_setFactoryCallback(graal_isolatethread_t* thread, tpipe_callback_token_t token);

/*  Cycle 190: 10 new TPipe_DistributionGrid_* entry points for
 *  DistributionGrid's private fields that were not previously
 *  exposed:
 *   - p2pDescriptor: P2PDescriptor? → cross-handle
 *   - p2PRequirements: P2PRequirements? → cross-handle
 *   - killSwitch: KillSwitch? → cross-handle
 *   - routingPolicy: DistributionGridRoutingPolicy? → cross-handle
 *   - memoryPolicy: DistributionGridMemoryPolicy? → cross-handle
 *   - registryMetadata: DistributionGridRegistryMetadata? → cross-handle
 *   - tracingEnabled: Boolean → bool getter
 *   - gridPauseRequested: Boolean → bool getter
 *   - initialized: Boolean → bool getter
 *   - pausedTaskIds: Set<String> → JSON get
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_DistributionGrid_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGrid_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGrid_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGrid_getRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGrid_getMemoryPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGrid_getRegistryMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getGridPauseRequested(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getInitialized(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_getPausedTaskIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 191: 14 new TPipe_* entry points for JunctionBinding.
 *  JunctionBinding was made public in cycle 191 (was previously
 *  `private data class` inside Junction.kt).
 *
 *  6 Junction cross-handle getters for the binding slots:
 *   - TPipe_Junction_getModeratorBindingHandle
 *   - TPipe_Junction_getPlannerBindingHandle
 *   - TPipe_Junction_getActorBindingHandle
 *   - TPipe_Junction_getVerifierBindingHandle
 *   - TPipe_Junction_getAdjusterBindingHandle
 *   - TPipe_Junction_getOutputBindingHandle
 *
 *  7 per-field accessors for JunctionBinding (HandleKind.JUNCTION_BINDING):
 *   - TPipe_JunctionBinding_getRoleNameJson (String)
 *   - TPipe_JunctionBinding_getComponentHandle (P2PInterface, PUMP_STATION stand-in)
 *   - TPipe_JunctionBinding_getKindOrdinal (int)
 *   - TPipe_JunctionBinding_getWeight (double)
 *   - TPipe_JunctionBinding_getDescriptorHandle (P2PDescriptor)
 *   - TPipe_JunctionBinding_getTransportHandle (P2PTransport)
 *   - TPipe_JunctionBinding_getRequirementsHandle (P2PRequirements)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_Junction_getModeratorBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Junction_getPlannerBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Junction_getActorBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Junction_getVerifierBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Junction_getAdjusterBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Junction_getOutputBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionBinding_getRoleNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
long TPipe_JunctionBinding_getComponentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionBinding_getKindOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
double TPipe_JunctionBinding_getWeight(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_JunctionBinding_getDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_JunctionBinding_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_JunctionBinding_getRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 192: 7 new TPipe_DistributionGrid_setHook* entry points
 *  for the 7 simple DistributionGrid hook lambdas (Envelope → Envelope).
 *  The 8th — outcomeTransformationHook (MMC, Envelope) → MMC — is
 *  deferred to cycle 193.
 *
 *  All 7 reuse existing STRING_STRING_CALLBACK (kind 11). The
 *  envelope is serialized to JSON before invoking the C function.
 *  C function signature:
 *    const char* fn(uint64_t token, const char* envelope_json, size_t json_len)
 *  The C side must return a malloc'd C string (or NULL to keep the
 *  envelope unchanged). token = 0 clears the field.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. */

int TPipe_DistributionGrid_setBeforeRouteHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_setBeforeLocalWorkerHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_setAfterLocalWorkerHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_setBeforePeerDispatchHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_setAfterPeerResponseHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_setOutboundMemoryHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_setFailureHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 193: 1 new TPipe_DistributionGrid_setOutcomeTransformationHookCallback
 *  entry point. The hook signature is
 *    (suspend (MultimodalContent, DistributionGridEnvelope) -> MultimodalContent)?
 *
 *  Approach: pack both args into a single JSON object of the form
 *    {"content": <MMC JSON>, "envelope": <Envelope JSON>}
 *  and reuse STRING_STRING_CALLBACK (kind 11). The C function
 *  returns a JSON string for the new MultimodalContent.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. */

int TPipe_DistributionGrid_setOutcomeTransformationHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 194: 14 new TPipe_PumpStation_* entry points for
 *  PumpStation's private fields that were not previously
 *  exposed. All are read-only accessors.
 *
 *   - TPipe_PumpStation_getTruncationSettingsHandle (TruncationSettings cross-handle)
 *   - TPipe_PumpStation_getRunsInBackground (bool)
 *   - TPipe_PumpStation_getSuppressHistoryEmit (bool)
 *   - TPipe_PumpStation_getMaxConcurrentBackgroundAgents (int)
 *   - TPipe_PumpStation_getMaxConcurrentForegroundAgents (int)
 *   - TPipe_PumpStation_getForegroundTurnInterval (int)
 *   - TPipe_PumpStation_getBackgroundTurnInterval (int)
 *   - TPipe_PumpStation_getStopHarnessOnInvalidPathRequest (bool)
 *   - TPipe_PumpStation_getRequirePathSelectionRationale (bool)
 *   - TPipe_PumpStation_getHarnessIsReady (bool)
 *   - TPipe_PumpStation_getRunStartElapsedMs (long)
 *   - TPipe_PumpStation_getAccumulatedInputTokens (int)
 *   - TPipe_PumpStation_getAccumulatedOutputTokens (int)
 *   - TPipe_PumpStation_getCompactionThreshold (double)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_PumpStation_getTruncationSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 208: 1 new TPipe_PumpStation_set*Handle entry point
 *  closing the cross-handle pair for PumpStation.truncationSettings.
 *  The setter takes a TRUNCATION_SETTINGS handle and replaces
 *  the PumpStation's private `truncationSettings` field via
 *  reflection. Pass child_handle = 0 to clear the field.
 *
 *  Returns 0 on success, -2 on invalid handle, -3 on null
 *  handle, -7 when PIPELINE feature is disabled. */

int TPipe_PumpStation_setTruncationSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_PumpStation_getRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getSuppressHistoryEmit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxConcurrentBackgroundAgents(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getMaxConcurrentForegroundAgents(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getForegroundTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getBackgroundTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getStopHarnessOnInvalidPathRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getRequirePathSelectionRationale(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getHarnessIsReady(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_PumpStation_getRunStartElapsedMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getAccumulatedInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getAccumulatedOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
double TPipe_PumpStation_getCompactionThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 195: 2 new TPipe_Splitter_* entry points for the
 *  private activatorKeys map (MutableMap<Any, ActivatorValue>):
 *   - TPipe_Splitter_getActivatorKeyCount (int)
 *   - TPipe_Splitter_getActivatorKeysJson (JSON array of keys)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_Splitter_getActivatorKeyCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getActivatorKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 196: 2 new TPipe_PumpStation_set*Callback entry points
 *  for the PumpStation's private lambda FFI fields:
 *   - TPipe_PumpStation_setAgentBuilderFunctionCallback:
 *     (suspend (MutableList<Any>?) -> P2PInterface)? — C returns
 *     a stringified handle (P2PInterface).
 *   - TPipe_PumpStation_setExecutionFunctionCallback:
 *     (suspend (MMC, PumpStation, ConverseHistory?, String) -> MMC)?
 *     C returns JSON for the new MultimodalContent.
 *
 *  Both use STRING_STRING_CALLBACK (kind 11). C signature:
 *    const char* fn(uint64_t token, const char* arg_json, size_t arg_len)
 *  token = 0 clears the field.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_PumpStation_setAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_setExecutionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 197: 2 new TPipe_DistributionGrid_* cross-handle entry
 *  points for the remaining private fields that were not
 *  previously exposed:
 *   - TPipe_DistributionGrid_getDurableStoreHandle
 *     (DISTRIBUTION_GRID_DURABLE_STORE)
 *   - TPipe_DistributionGrid_getTrustVerifierHandle
 *     (DISTRIBUTION_GRID_TRUST_VERIFIER)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_DistributionGrid_getDurableStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGrid_getTrustVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 198: 2 new TPipe_Junction_* entry points for the
 *  list/map participant bindings deferred from cycle 191:
 *   - TPipe_Junction_getParticipantBindingsJson (JSON array of handle IDs)
 *   - TPipe_Junction_getParticipantBindingsByNameJson (JSON object name → handle ID)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_Junction_getParticipantBindingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getParticipantBindingsByNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 203: 2 new TPipe_Junction_setParticipantBindings* entry
 *  points for the list/map fields exposed in cycle 198.
 *
 *  The setters accept a JSON array of handle IDs (for the list)
 *  or a JSON object mapping name → handle ID (for the map).
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on bad
 *  JSON, -7 when PIPELINE feature is disabled. */

int TPipe_Junction_setParticipantBindingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, size_t value_len);
int TPipe_Junction_setParticipantBindingsByNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, size_t value_len);

/*  Cycle 204: 12 new entry points for the 6 fields of
 *  com.TTT.Debug.FailureAnalysis, exposed on both Pipeline
 *  and Manifold handles.
 *
 *   - TPipe_Pipeline_getFailureAnalysisLastSuccessfulPipe (String?)
 *   - TPipe_Pipeline_getFailureAnalysisFailurePoint (TraceEvent?)
 *   - TPipe_Pipeline_getFailureAnalysisFailureReason (String)
 *   - TPipe_Pipeline_getFailureAnalysisContextAtFailure (ContextWindow?)
 *   - TPipe_Pipeline_getFailureAnalysisSuggestedFixes (List<String>)
 *   - TPipe_Pipeline_getFailureAnalysisExecutionPath (List<String>)
 *   - TPipe_Manifold_getFailureAnalysisLastSuccessfulPipe
 *   - TPipe_Manifold_getFailureAnalysisFailurePoint
 *   - TPipe_Manifold_getFailureAnalysisFailureReason
 *   - TPipe_Manifold_getFailureAnalysisContextAtFailure
 *   - TPipe_Manifold_getFailureAnalysisSuggestedFixes
 *   - TPipe_Manifold_getFailureAnalysisExecutionPath
 *
 *  Returns 0 on success (with JSON in buffer), -2 on
 *  invalid handle, -5 on missing FailureAnalysis, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_Pipeline_getFailureAnalysisLastSuccessfulPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFailureAnalysisFailurePoint(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFailureAnalysisFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFailureAnalysisContextAtFailure(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFailureAnalysisSuggestedFixes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFailureAnalysisExecutionPath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getFailureAnalysisLastSuccessfulPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getFailureAnalysisFailurePoint(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getFailureAnalysisFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getFailureAnalysisContextAtFailure(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getFailureAnalysisSuggestedFixes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getFailureAnalysisExecutionPath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 205: 3 new TPipe_PumpStation_* entry points for the
 *  3 remaining PumpStation private fields that were not
 *  previously exposed:
 *   - TPipe_PumpStation_getCompactionBackupsCount (int)
 *   - TPipe_PumpStation_getPipeSettingsJson (JSON or "null")
 *   - TPipe_PumpStation_getExtraPrePruneTransformsCount (int)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_PumpStation_getCompactionBackupsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getPipeSettingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getExtraPrePruneTransformsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 206: 5 new TPipe_Pipe_* entry points for the 5 fields of
 *  com.TTT.Pipe.PipeError (excluding `exception` and `message`):
 *   - TPipe_Pipe_getLastErrorEventTypeOrdinal (int)
 *   - TPipe_Pipe_getLastErrorPhaseOrdinal (int)
 *   - TPipe_Pipe_getLastErrorPipeNameJson (JSON)
 *   - TPipe_Pipe_getLastErrorPipeIdJson (JSON)
 *   - TPipe_Pipe_getLastErrorTimestamp (long)
 *
 *  Returns 0 on success, -2 on invalid handle / no lastError,
 *  -5 on missing field, -7 when PIPE feature is disabled. */

int TPipe_Pipe_getLastErrorEventTypeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getLastErrorPhaseOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getLastErrorPipeNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getLastErrorPipeIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
long TPipe_Pipe_getLastErrorTimestamp(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 199: 2 new TPipe_Manifold_* entry points for the
 *  remaining Manifold private fields:
 *   - TPipe_Manifold_getWorkerComponentsByAgentNameJson (JSON object name → handle)
 *   - TPipe_Manifold_getWorkingContentObjectJson (JSON for MultimodalContent)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_Manifold_getWorkerComponentsByAgentNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getWorkingContentObjectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 200: 4 new TPipe_PumpStation_set*BuilderFunctionCallback
 *  entry points for the 4 PumpStation private agent-builder
 *  lambda FFI fields:
 *   - interventionAgentBuilderFunction
 *   - healthAgentBuilderFunction
 *   - lorebookAgentBuilderFunction
 *   - summaryAgentBuilderFunction
 *
 *  All have signature (suspend (PumpStation) -> P2PInterface)?
 *  and reuse STRING_STRING_CALLBACK (kind 11). The C function
 *  receives a JSON object containing the PumpStation's handle
 *  ID and returns a stringified P2PInterface handle ID.
 *  token = 0 clears the field.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_PumpStation_setInterventionAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_setHealthAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_setLorebookAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_setSummaryAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 201: 2 new TPipe_PumpStation_* entry points for the
 *  2 remaining PumpStation private fields that were not
 *  previously exposed:
 *   - TPipe_PumpStation_getStashJson (JSON object key → ConverseData)
 *   - TPipe_PumpStation_getPathDescriptorsJson (JSON for PathDescriptionList)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_PumpStation_getStashJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getPathDescriptorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 207: 2 new TPipe_PumpStation_set*Callback entry points for
 *  the 2 remaining PumpStation private lambda FFI fields:
 *   - prePruneTransform: (suspend (List<ConverseData>, PumpStation) -> List<ConverseData>)?
 *   - compactionRolledBackFunction: (suspend (CompactionBackup, String, PumpStation) -> CompactionBackup?)?
 *
 *  Both reuse STRING_STRING_CALLBACK (kind 11). The C function
 *  receives a JSON-packed multi-arg object and returns a JSON
 *  for the result. token = 0 clears the field.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_PumpStation_setPrePruneTransformCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_setCompactionRolledBackFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 147: 1 new TPipe_* export. Binds a C function pointer to the
 *  summarizer field on DistributionGridMemoryPolicy (String -> String).
 *  C function signature: const char* fn(uint64_t token, const char* arg, size_t arg_len)
 *  The C side must return a malloc'd C string; the Kotlin side copies the
 *  result to a String and calls free() on the original. */

int TPipe_DistributionGridMemoryPolicy_setSummarizerCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 148: 60 new TPipe_Pipe_* exports. Closes the next batch of Pipe
 *  member fields that were not exposed in cycles 1-79. These are mostly
 *  `protected` properties on Pipe; the bridge uses reflection to read
 *  and write them. Grouped by type:
 *
 *    - String fields: get/set for model, user, rawSystemPrompt,
 *      contextInstructions, middlePromptInstructions, jsonInputInstructions,
 *      jsonOutputInstructions; read-only for mergedPcpJsonInstructions,
 *      metaPageKeys, p2pAgentRequestsDescription, pcpDescription.
 *    - Double fields: get/set for temperature, topP, repetitionPenalty,
 *      tokenCountingBias.
 *    - Int fields: get/set for topK.
 *    - Boolean fields: get/set (returns 0/1, sets 0/1) for 20 flags
 *      including supportsNativeJson, stripNonJson,
 *      semanticDecompressionEnabled, autoInjectContext, autoTruncateContext,
 *      appendLoreBook, allowEmptyContentObject, allowEmptyUserPrompt,
 *      allowMaxTokenOverflow, copySystemToUserPrompt, emplaceLorebook,
 *      emplaceConverseHistory, emplaceConverseHistoryOnlyIfNull,
 *      pullFromBankedContext, readFromGlobalContext,
 *      readFromParentPipeContext, readFromPipelineContext,
 *      readFromPumpStationContext, useEntireContextForLoreSelection,
 *      useModelReasoning, wrapContentWithConverseHistory,
 *      updatePipelineContextOnExit, truncateContextAsString,
 *      streamModelReasoning. */

int TPipe_Pipe_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getUser(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_setUser(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getRawSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_setRawSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getContextInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_setContextInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getMiddlePromptInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_setMiddlePromptInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getJsonInputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_setJsonInputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getJsonOutputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_setJsonOutputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getMergedPcpJsonInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_getMetaPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_getP2pAgentRequestsDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
int TPipe_Pipe_getPcpDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer, int* buffer_size);
double TPipe_Pipe_getTemperature(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTemperature(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
double TPipe_Pipe_getTopP(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTopP(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
double TPipe_Pipe_getRepetitionPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setRepetitionPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
double TPipe_Pipe_getTokenCountingBias(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTokenCountingBias(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_Pipe_getTopK(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTopK(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getSupportsNativeJson(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setSupportsNativeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getStripNonJson(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStripNonJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getSemanticDecompressionEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setSemanticDecompressionEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getAutoInjectContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAutoInjectContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getAutoTruncateContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAutoTruncateContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getAppendLoreBook(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAppendLoreBook(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getAllowEmptyContentObject(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAllowEmptyContentObject(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getAllowEmptyUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAllowEmptyUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getAllowMaxTokenOverflow(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAllowMaxTokenOverflow(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getCopySystemToUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setCopySystemToUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getEmplaceLorebook(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setEmplaceLorebook(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getEmplaceConverseHistory(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setEmplaceConverseHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getEmplaceConverseHistoryOnlyIfNull(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setEmplaceConverseHistoryOnlyIfNull(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getPullFromBankedContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setPullFromBankedContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getReadFromGlobalContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setReadFromGlobalContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getReadFromParentPipeContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setReadFromParentPipeContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getReadFromPipelineContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setReadFromPipelineContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getReadFromPumpStationContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setReadFromPumpStationContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getUseEntireContextForLoreSelection(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setUseEntireContextForLoreSelection(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getUseModelReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setUseModelReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getWrapContentWithConverseHistory(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setWrapContentWithConverseHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getUpdatePipelineContextOnExit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setUpdatePipelineContextOnExit(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getTruncateContextAsString(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTruncateContextAsString(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getStreamModelReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStreamModelReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Adds 4 new HandleKinds (closes the audit follow-up):
 *  KeyBundle (5 var; passthroughFunction deferred),
 *  StorageMetadata (5 val + 1 var version),
 *  TodoListTask (4 var), TodoTaskArray (1 var: tasks: List).
 *  Plus 2 retro for TodoList.tasks (cycle 143 deferred).
 *  37 new exports total. CLOSES the entire Context value-type family. */

tpipe_handle_t TPipe_KeyBundle_create(graal_isolatethread_t* thread);
int TPipe_KeyBundle_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_KeyBundle_getKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KeyBundle_setKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KeyBundle_getPages(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KeyBundle_setPages(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KeyBundle_getIsGlobal(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KeyBundle_setIsGlobal(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KeyBundle_getIsLocked(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KeyBundle_setIsLocked(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KeyBundle_getIsPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KeyBundle_setIsPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_StorageMetadata_create(graal_isolatethread_t* thread);
int TPipe_StorageMetadata_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StorageMetadata_getKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getStorageMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getLastAccessed(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getAccessCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getSizeBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_setVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TodoListTask_create(graal_isolatethread_t* thread);
int TPipe_TodoListTask_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TodoListTask_getTaskNumber(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoListTask_setTaskNumber(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TodoListTask_getTask(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoListTask_setTask(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TodoListTask_getCompletionRequirements(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoListTask_setCompletionRequirements(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TodoListTask_getIsComplete(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoListTask_setIsComplete(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TodoTaskArray_create(graal_isolatethread_t* thread);
int TPipe_TodoTaskArray_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TodoTaskArray_getTasks(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoTaskArray_setTasks(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TodoList_getTasksHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TodoList_setTasksHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*  Adds 4 new HandleKinds (all with var fields): LoreBook (4 var),
 *  ConverseData (2 var: role enum + content nested),
 *  MemoryErrorResponse (2 var: errorType enum + message),
 *  TodoList (3 var: workHistory nested, version, tasks deferred).
 *  Plus 2 retro for LoreBookQueryResult.entry (cycle 142 deferred).
 *  30 new exports total. */

tpipe_handle_t TPipe_LoreBook_create(graal_isolatethread_t* thread);
int TPipe_LoreBook_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LoreBook_getKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LoreBook_setKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_LoreBook_getValue(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LoreBook_setValue(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_LoreBook_getWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LoreBook_setWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_LoreBook_getLinkedKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LoreBook_setLinkedKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_LoreBook_getAliasKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LoreBook_setAliasKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_LoreBook_getRequiredKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LoreBook_setRequiredKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_LoreBookQueryResult_getEntryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LoreBookQueryResult_setEntryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_ConverseData_create(graal_isolatethread_t* thread);
int TPipe_ConverseData_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ConverseData_getRole(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ConverseData_setRole(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_ConverseData_getContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ConverseData_setContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_MemoryErrorResponse_create(graal_isolatethread_t* thread);
int TPipe_MemoryErrorResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryErrorResponse_getErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MemoryErrorResponse_setErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MemoryErrorResponse_getMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MemoryErrorResponse_setMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TodoList_create(graal_isolatethread_t* thread);
int TPipe_TodoList_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TodoList_getWorkHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TodoList_setWorkHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_TodoList_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoList_setVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_LoreBookQueryResult_getEntryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LoreBookQueryResult_setEntryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*  Adds 6 new HandleKinds from com.TTT.Context (all val-only,
 *  get only): CacheConfig (3), CacheStatistics (4),
 *  ContextElementSearchResult (2), LockRequest (4),
 *  LoreBookQueryResult (1 exposed; entry: LoreBook deferred),
 *  MemorySearchResult (2 Lists; AOT-stripped serializer
 *  hand-built in get path). 28 new exports total. */

tpipe_handle_t TPipe_CacheConfig_create(graal_isolatethread_t* thread);
int TPipe_CacheConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CacheConfig_getMaxMemoryBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheConfig_getMaxEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheConfig_getEvictionPolicy(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_CacheStatistics_create(graal_isolatethread_t* thread);
int TPipe_CacheStatistics_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CacheStatistics_getMemoryEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheStatistics_getDiskOnlyEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheStatistics_getTotalMemoryBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheStatistics_getCacheHitRate(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_ContextElementSearchResult_create(graal_isolatethread_t* thread);
int TPipe_ContextElementSearchResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ContextElementSearchResult_getElement(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ContextElementSearchResult_getExtraction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_LockRequest_create(graal_isolatethread_t* thread);
int TPipe_LockRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LockRequest_getKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LockRequest_getPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LockRequest_getIsPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LockRequest_getLockState(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_LoreBookQueryResult_create(graal_isolatethread_t* thread);
int TPipe_LoreBookQueryResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LoreBookQueryResult_getExtraction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_MemorySearchResult_create(graal_isolatethread_t* thread);
int TPipe_MemorySearchResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemorySearchResult_getLorebookMatches(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MemorySearchResult_getElementMatches(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Adds 5 new HandleKinds from com.TTT.Pipe: PagePreview (5 val,
 *  get only), PipeError (5 val + 1 @Transient var exception,
 *  get only on val), StallEvent (9 val, get only),
 *  StreamingStallConfig (5 val, get only), TimeoutBundle (2 var
 *  fields: contentCopy: MultimodalContent and isPipeRunning: Boolean).
 *  38 new exports total. */

tpipe_handle_t TPipe_PagePreview_create(graal_isolatethread_t* thread);
int TPipe_PagePreview_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PagePreview_getPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PagePreview_getOriginalTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PagePreview_getAllocatedBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PagePreview_getWouldBeTruncated(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PagePreview_getActualTokensAfter(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_PipeError_create(graal_isolatethread_t* thread);
int TPipe_PipeError_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeError_getEventType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PipeError_getPhase(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PipeError_getPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PipeError_getPipeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PipeError_getTimestamp(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_StallEvent_create(graal_isolatethread_t* thread);
int TPipe_StallEvent_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StallEvent_getPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getElapsedMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getTokensSeen(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getLastTokenTimestamp(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getSilenceMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getExpectedIntervalMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getActualIntervalMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getStddevMultiplier(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StallEvent_getRetryAttempt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_StreamingStallConfig_create(graal_isolatethread_t* thread);
int TPipe_StreamingStallConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingStallConfig_getWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StreamingStallConfig_getStddevMultiplier(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StreamingStallConfig_getStallMinSilenceMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StreamingStallConfig_getMaxStallRetries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StreamingStallConfig_getWarmupTokenCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_TimeoutBundle_create(graal_isolatethread_t* thread);
int TPipe_TimeoutBundle_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TimeoutBundle_getContentCopyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TimeoutBundle_setContentCopyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_TimeoutBundle_getIsPipeRunning(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TimeoutBundle_setIsPipeRunning(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Adds 5 new val-setters for DistributionGridSummarizerContext.
 *  Closes the cycle 137 val-only gap. Uses the cycle 140
 *  optionFieldSetValJson reflection-based helper to write to
 *  final fields. 5 new exports total. */

int TPipe_DistributionGridSummarizerContext_setTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSummarizerContext_setCurrentNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSummarizerContext_setTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSummarizerContext_setSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridSummarizerContext_setSummarySeed(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Adds 1 new HandleKind: DistributionGridDurableState (8 fields:
 *  6 simple + 1 nested non-nullable envelope: DistributionGridEnvelope
 *  + 1 NESTED NULLABLE sessionRef: DistributionGridSessionRef).
 *  18 new exports total. CLOSES the entire DistributionGrid
 *  value-type family (all 9 types now exposed via ABI). */

tpipe_handle_t TPipe_DistributionGridDurableState_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridDurableState_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDurableState_getTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDurableState_setTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDurableState_getStateVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDurableState_setStateVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDurableState_getCheckpointReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDurableState_setCheckpointReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDurableState_getCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDurableState_setCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDurableState_getUpdatedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDurableState_setUpdatedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDurableState_getArchived(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDurableState_setArchived(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_DistributionGridDurableState_getEnvelopeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDurableState_setEnvelopeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridDurableState_getSessionRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDurableState_setSessionRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*  Adds 1 new HandleKind: DistributionGridEnvelope (21 fields:
 *  7 simple strings + 1 Boolean + 3 nested non-nullable P2PTransport
 *  + 1 nested non-nullable MultimodalContent + 3 nested non-nullable
 *  policy HandleKinds + 1 List<String> executionNotes + 1 List<HopRecord>
 *  hopHistory + 3 NESTED NULLABLE HandleKinds + 1 Map<String, String>
 *  attributes + 1 simple String durableStateKey). 44 new exports total. */

tpipe_handle_t TPipe_DistributionGridEnvelope_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridEnvelope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_getTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getOriginNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setOriginNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getSenderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setSenderNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getCurrentNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setCurrentNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getTaskIntent(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setTaskIntent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getCurrentObjective(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setCurrentObjective(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getDurableStateKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setDurableStateKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_DistributionGridEnvelope_getOriginTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setOriginTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getSenderTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setSenderTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getCurrentTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setCurrentTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setTracePolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getCredentialPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setCredentialPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getLatestOutcomeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setLatestOutcomeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getLatestFailureHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setLatestFailureHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridEnvelope_getSessionRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridEnvelope_setSessionRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_DistributionGridEnvelope_getExecutionNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setExecutionNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getHopHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setHopHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridEnvelope_getAttributes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridEnvelope_setAttributes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Adds 2 new HandleKinds: DistributionGridMemoryEnvelope (13 fields:
 *  10 simple + 1 List<DistributionGridMemorySection> + 2 nested
 *  HandleKinds contextWindow: ContextWindow, miniBank: MiniBank),
 *  and DistributionGridSummarizerContext (5 val-only fields, get only).
 *  35 new exports total. */

tpipe_handle_t TPipe_DistributionGridMemoryEnvelope_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridMemoryEnvelope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridMemoryEnvelope_getTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getResolvedBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setResolvedBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getAvailableBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setAvailableBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getSafetyReserveTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setSafetyReserveTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getCriticalBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setCriticalBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getRecentBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setRecentBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getSummarizationUsed(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setSummarizationUsed(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getCompacted(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setCompacted(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemoryEnvelope_getSections(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemoryEnvelope_setSections(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_DistributionGridMemoryEnvelope_getContextWindowHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridMemoryEnvelope_setContextWindowHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_DistributionGridMemoryEnvelope_getMiniBankHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridMemoryEnvelope_setMiniBankHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_DistributionGridSummarizerContext_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridSummarizerContext_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridSummarizerContext_getTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSummarizerContext_getCurrentNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSummarizerContext_getTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSummarizerContext_getSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridSummarizerContext_getSummarySeed(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Adds 2 new HandleKinds: DistributionGridMemorySection (5 simple
 *  fields) and DistributionGridHopRecord (9 fields: 5 simple + 2
 *  enums transportMethod/routerAction + 2 Long timestamps).
 *  32 new exports total. */

tpipe_handle_t TPipe_DistributionGridMemorySection_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridMemorySection_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridMemorySection_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemorySection_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemorySection_getTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemorySection_setTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemorySection_getText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemorySection_setText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemorySection_getTruncated(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemorySection_setTruncated(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridMemorySection_getTokenCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridMemorySection_setTokenCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridHopRecord_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridHopRecord_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridHopRecord_getSourceNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setSourceNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getDestinationNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setDestinationNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getRouterAction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setRouterAction(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getPrivacyDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setPrivacyDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getResultSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setResultSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getStartedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setStartedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridHopRecord_getCompletedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridHopRecord_setCompletedAtEpochMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Adds 3 new HandleKinds: DistributionGridFailure (8 fields, 1 enum),
 *  DistributionGridOutcome (8 fields, 2 enums + 1 NESTED NULLABLE
 *  terminalFailure), and DistributionGridDirective (7 fields, 1 enum +
 *  1 NESTED NULLABLE targetTransport + 1 List<String> alternatePeerIds).
 *  50 new exports total. */


tpipe_handle_t TPipe_DistributionGridFailure_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridFailure_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridFailure_getKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridFailure_getSourceNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setSourceNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridFailure_getTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridFailure_getTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setTransportMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridFailure_getTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setTransportAddress(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridFailure_getReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridFailure_getPolicyCause(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setPolicyCause(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridFailure_getRetryable(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridFailure_setRetryable(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_DistributionGridOutcome_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridOutcome_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridOutcome_getStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridOutcome_setStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridOutcome_getReturnMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridOutcome_setReturnMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridOutcome_getTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridOutcome_setTaskId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridOutcome_getCompletionNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridOutcome_setCompletionNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridOutcome_getHopCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridOutcome_setHopCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridOutcome_getFinalNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridOutcome_setFinalNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_DistributionGridOutcome_getTerminalFailureHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridOutcome_setTerminalFailureHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_DistributionGridDirective_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridDirective_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDirective_getKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDirective_setKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDirective_getTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDirective_setTargetNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDirective_getTargetPeerId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDirective_setTargetPeerId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDirective_getNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDirective_setNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDirective_getAlternatePeerIds(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDirective_setAlternatePeerIds(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridDirective_getRejectReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDirective_setRejectReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_DistributionGridDirective_getTargetTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDirective_setTargetTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*  Cycle 149: 32 new TPipe_Pipe_* exports. Closes the cross-handle
 *  fields (12 getters returning another HandleKind), 4 list/map JSON
 *  getters, and 6 simple scalar/bool getter+setter pairs. */

tpipe_handle_t TPipe_Pipe_getValidatorPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getTransformationPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getBranchPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getReasoningPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getContainerPtrHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getPipelineRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getParentPipeRefHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getStreamingCallbackManagerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getPcpContextHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getMiniContextBankHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getTokenBudgetSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getP2pAgentDescriptorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getLogitBiasJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getStopSequencesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getPageKeyListJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getAutoInjectPathDataFromPumpStation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setAutoInjectPathDataFromPumpStation(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getLoreBookFillMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setLoreBookFillMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getLoreBookFillAndSplitMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setLoreBookFillAndSplitMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getComprehensiveTokenTracking(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setComprehensiveTokenTracking(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getModelReasoningSettingsV2(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setModelReasoningSettingsV2(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getModelReasoningSettingsV3(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setModelReasoningSettingsV3(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getN(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setN(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Pipe_getPipeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 150: 6 new TPipe_Pipe_setXxxCallback entry points. The C
 *  function is registered via TPipe_RegisterLambda; the C function
 *  receives (uint64_t token, long mmc_handle) where mmc_handle is
 *  a tpipe_handle_t of HandleKind.CONTENT, valid only for the
 *  duration of the call. */

int TPipe_Pipe_setPreInitFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPostGenerateFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setFinalCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPreInvokeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setValidatorFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 151: 6 new TPipe_Pipe_setXxxCallback entry points for the
 *  multi-arg lambda fields on Pipe. The C function signatures:
 *
 *    - setOnFailureCallback                  (MMC, MMC) -> MMC
 *      C: long fn(uint64_t token, long orig_mmc, long proc_mmc)
 *    - setReasoningCaptureFunctionCallback  (MMC, String) -> Unit
 *      C: void fn(uint64_t token, long mmc, const char* text, size_t len)
 *    - setOnContextTruncatedCallback         (Boolean, Int) -> Unit
 *      C: void fn(uint64_t token, int was_truncated, int remaining)
 *    - setPreValidationFunctionCallback      (CW, MMC?) -> CW
 *      C: long fn(uint64_t token, long cw_in, long mmc)
 *    - setPreValidationMiniBankFunctionCallback (MB, MMC?) -> MB
 *      C: long fn(uint64_t token, long mb_in, long mmc)
 *    - setPipeRetryFunctionCallback          (Pipe, MMC) -> Boolean
 *      C: int fn(uint64_t token, long pipe_in, long mmc)
 *
 *  The exceptionFunction field (MMC, Throwable) -> Unit is deferred
 *  because Throwable serialization is non-trivial. */

int TPipe_Pipe_setOnFailureCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setReasoningCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setOnContextTruncatedCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPreValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPreValidationMiniBankFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPipeRetryFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 160: 2 new TPipe_Pipe_* entry points closing the 2 remaining
 *  deferred Pipe fields:
 *  - TPipe_Pipe_setExceptionFunctionCallback
 *      exceptionFunction: (suspend (MMC, Throwable) -> Unit)?
 *      Uses existing MMC_STRING_VOID_CALLBACK (kind 16). Throwable is
 *      converted to a string (class + message + first stack frame) on
 *      the Kotlin side.
 *  - TPipe_Pipe_getMultimodalInputHandle
 *      multimodalInput: MultimodalContent (protected)
 *      Returns a CONTENT handle. The C side can then read/write via
 *      the existing TPipe_Content_* entry points (cycle 3).
 *
 *  Returns 0 on success, -2 on invalid handle, -5 if the field does
 *  not exist, -7 when PIPE feature is disabled. The getter returns 0
 *  on null field (consistent with cycle 115 nested-handle pattern). */

int TPipe_Pipe_setExceptionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
tpipe_handle_t TPipe_Pipe_getMultimodalInputHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 152: 14 new TPipe_Pipeline_* exports. Closes 14 missing fields
 *  on com.TTT.Pipeline.Pipeline. */

int TPipe_Pipeline_getPipelineName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setPipelineName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_Pipeline_getContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getContextHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getMiniBankHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getLastFailedPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getPipeMetaDataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setConditionalPauseFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPauseCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setResumeCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPipeCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPipelineCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPreValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 153: 23 new TPipe_Manifold_* exports. Closes 23 of the missing
 *  fields on com.TTT.Pipeline.Manifold. */

tpipe_handle_t TPipe_Manifold_getManagerPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getSummaryPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getManagerTokenBudgetHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getWorkingContentObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getSummaryModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setSummaryModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Manifold_getRunningSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setRunningSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Manifold_getSummaryMiniBankKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setSummaryMiniBankKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Manifold_getManagerContextWindowOverride(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setManagerContextWindowOverride(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 182: 4 new TPipe_Manifold_* entry points for Manifold's
 *  private fields that were not previously exposed:
 *   - managerPipeline: Pipeline → PIPELINE cross-handle
 *   - workingContentObject: MultimodalContent → CONTENT cross-handle
 *   - workerComponents: MutableList<P2PInterface> → JSON
 *   - containerObject: Any? → JSON
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. The JSON getters return a null/empty
 *  string when the field is null/empty. */

tpipe_handle_t TPipe_Manifold_getManagerPipelineHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getWorkingContentObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getWorkerComponentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getContainerObjectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Manifold_getAutoTruncateContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setAutoTruncateContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Manifold_getInjectSummaryIntoMiniBank(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setInjectSummaryIntoMiniBank(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Manifold_getIsPaused(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setIsPaused(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Manifold_getTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Manifold_getMaxLoopIterations(graal_isolatethread_t* thread, tpipe_handle_t handle);
// (TPipe_Manifold_setMaxLoopIterations already defined as 4-arg version - removed duplicate)
// (TPipe_Manifold_getLoopIterationCount already defined - removed duplicate)
int TPipe_Manifold_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Manifold_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getWorkerComponentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_getAgentPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 154: 5 new TPipe_Manifold_setXxxCallback entry points for the
 *  function-typed callback fields on com.TTT.Pipeline.Manifold. The
 *  C function signatures vary by field:
 *
 *    - setManifoldInitFunctionRefCallback    (MMC, Manifold?) -> Bool
 *      C: int fn(uint64_t token, long mmc, long manifold)
 *    - setContextTruncationFunctionCallback  (MMC) -> Unit
 *      C: void fn(uint64_t token, long mmc)
 *    - setWorkerValidatorFunctionCallback    (MMC, P2PIface, Manifold) -> Bool
 *      C: int fn(uint64_t token, long mmc, long agent, long manifold)
 *    - setFailureFunctionCallback            (MMC, P2PIface, Manifold) -> Bool
 *      C: int fn(uint64_t token, long mmc, long agent, long manifold)
 *    - setTransformationFunctionCallback     (MMC) -> MMC
 *      C: long fn(uint64_t token, long mmc)
 */

int TPipe_Manifold_setManifoldInitFunctionRefCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setContextTruncationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setWorkerValidatorFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setFailureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 155: 5 new TPipe_Junction_* exports. The other ~8
 *  fields (workflowRecipe, tracingEnabled, isPaused,
 *  moderatorInterventionEnabled) were already covered by earlier
 *  cycles. Cycle 155 adds the 4 read-only/int fields below. */

int TPipe_Junction_setDefaultMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_getDefaultMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Junction_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 185: 3 new TPipe_Connector_getKillSwitch* entry points for
 *  Connector's private killSwitch accumulators. Same pattern as
 *  cycle 180 Splitter, cycle 183 DistributionGrid, cycle 184 Junction.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. */

int TPipe_Connector_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Connector_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 186: 2 new TPipe_Junction_* entry points for Junction's
 *  private fields that were not previously exposed:
 *   - killSwitch: KillSwitch? → cross-handle
 *   - junctionId: String → JSON get (val)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_Junction_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_getJunctionIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 186: 8 new TPipe_MultiConnector_* entry points for
 *  MultiConnector's private fields that were not previously
 *  exposed:
 *   - p2pDescriptor: P2PDescriptor? → cross-handle
 *   - p2pTransport: P2PTransport? → cross-handle
 *   - p2PRequirements: P2PRequirements? → cross-handle
 *   - containerObject: Any? → cross-handle (PUMP_STATION stand-in)
 *   - parentInterface: P2PInterface? → cross-handle (PUMP_STATION stand-in)
 *   - killSwitchInputAccumulator: Int → int getter
 *   - killSwitchOutputAccumulator: Int → int getter
 *   - killSwitchExecutionStartTime: Long → long getter
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_MultiConnector_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_MultiConnector_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_MultiConnector_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_MultiConnector_getContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_MultiConnector_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_MultiConnector_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 187: 5 new TPipe_Connector_* entry points for Connector's
 *  private fields that were not previously exposed:
 *   - p2pDescriptor: P2PDescriptor? → cross-handle
 *   - p2pTransport: P2PTransport? → cross-handle
 *   - p2PRequirements: P2PRequirements? → cross-handle
 *   - parentInterface: P2PInterface? → cross-handle (PUMP_STATION stand-in)
 *   - killSwitch: KillSwitch? → cross-handle
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_Connector_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Connector_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Connector_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Connector_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Connector_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 188: 8 new TPipe_Pipe_* entry points for Pipe's private
 *  fields that were not previously exposed:
 *   - p2pDescriptor: P2PDescriptor? → cross-handle
 *   - p2pTransport: P2PTransport? → cross-handle
 *   - p2PRequirements: P2PRequirements? → cross-handle
 *   - containerObject: Any? → cross-handle (PUMP_STATION stand-in)
 *   - parentInterface: P2PInterface? → cross-handle (PUMP_STATION stand-in)
 *   - originalContextWindowSize: Int → int getter
 *   - isExecutingAsReasoningPipe: Boolean → bool getter
 *   - reasoningContentAlreadyTraced: Boolean → bool getter
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

long TPipe_Pipe_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Pipe_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Pipe_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Pipe_getContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_Pipe_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getOriginalContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getIsExecutingAsReasoningPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getReasoningContentAlreadyTraced(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 156: 4 new HandleKinds (DISCUSSION_STATE, JUNCTION_WORKFLOW_STATE,
 *  JUNCTION_MEMORY_POLICY, TRACING_CONFIG) and 4 new entry points:
 *  - TPipe_Junction_getDiscussionStateHandle
 *  - TPipe_Junction_getWorkflowStateHandle
 *  - TPipe_Junction_getJunctionMemoryPolicyHandle
 *  - TPipe_Manifold_getTraceConfigHandle */

tpipe_handle_t TPipe_Junction_getDiscussionStateHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Junction_getWorkflowStateHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Junction_getJunctionMemoryPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getTraceConfigHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 164: 1 new TPipe_Manifold_getCurrentTaskProgressHandle entry
 *  point closing the deferred currentTaskProgress field on Manifold.
 *
 *  currentTaskProgress: TaskProgress (private, non-null) → MANIFOLD_TASK_PROGRESS
 *
 *  Returns 0 if the field is null, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. The handle can be used for identity
 *  tracking; field-level access (taskDescription, nextTaskInstructions,
 *  taskProgressStatus, isTaskComplete) can be added in a future cycle. */

tpipe_handle_t TPipe_Manifold_getCurrentTaskProgressHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 165: 6 new TPipe_TaskProgress_* entry points exposing all 4
 *  fields of com.TTT.Pipeline.TaskProgress:
 *   - 3 string get/set pairs (taskDescription, nextTaskInstructions,
 *     taskProgressStatus)
 *   - 1 bool get/set pair (isTaskComplete)
 *
 *  The setters take JSON-encoded values (e.g. "My task" or "true").
 *  Returns 0 on success, -2 on invalid handle, -5 on type mismatch. */

int TPipe_TaskProgress_getTaskDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TaskProgress_setTaskDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TaskProgress_getNextTaskInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TaskProgress_setNextTaskInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TaskProgress_getTaskProgressStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TaskProgress_setTaskProgressStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TaskProgress_getIsTaskComplete(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TaskProgress_setIsTaskComplete(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*  Cycle 166: 18 new TPipe_TraceConfig_* entry points exposing all 9
 *  fields of com.TTT.Debug.TraceConfig:
 *   - 5 bool get/set pairs (enabled, autoExport, includeContext,
 *     includeMetadata, mergeSplitterTraces)
 *   - 1 int get/set pair (maxHistory)
 *   - 2 enum get/set pairs (outputFormat, detailLevel) — JSON-encoded
 *   - 1 string get/set pair (exportPath)
 *
 *  The setters take JSON-encoded values. The int setter takes a
 *  JSON int (e.g. "1500"). The bool setters take "true" / "false".
 *  The enum setters take the enum's name as a JSON string
 *  (e.g. "\"JSON\"" or "\"NORMAL\""). */

int TPipe_TraceConfig_getEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getAutoExport(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setAutoExport(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getIncludeContext(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setIncludeContext(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getIncludeMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setIncludeMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getMergeSplitterTraces(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setMergeSplitterTraces(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getMaxHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setMaxHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getOutputFormat(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setOutputFormat(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getDetailLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setDetailLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_TraceConfig_getExportPath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceConfig_setExportPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*  Cycle 170: 19 new TPipe_JunctionMemoryPolicy_* entry points
 *  exposing all 9 int + 1 bool + 1 cross-handle fields of
 *  com.TTT.Pipeline.JunctionMemoryPolicy.
 *
 *  Fields:
 *   - 9 int get/set pairs (outboundTokenBudget, safetyReserveTokens,
 *     minimumCriticalBudget, minimumRecentBudget, recentDiscussionEntries,
 *     recentOpinionCount, recentPhaseResultCount, summaryBudget,
 *     maxSummaryCharacters)
 *   - 1 bool get/set pair (enableSummarization)
 *   - 1 cross-handle getter (summaryAgent: P2PInterface? → PUMP_STATION)
 *
 *  The summarizer field is a function-typed (String) -> String? —
 *  deferred to a future cycle (would need a STRING_STRING setter).
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on type mismatch.
 *  The setters take JSON-encoded values. */

int TPipe_JunctionMemoryPolicy_getOutboundTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setOutboundTokenBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getSafetyReserveTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setSafetyReserveTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getMinimumCriticalBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setMinimumCriticalBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getMinimumRecentBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setMinimumRecentBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getRecentDiscussionEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setRecentDiscussionEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getRecentOpinionCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setRecentOpinionCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getRecentPhaseResultCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setRecentPhaseResultCount(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setSummaryBudget(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getMaxSummaryCharacters(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setMaxSummaryCharacters(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_JunctionMemoryPolicy_getEnableSummarization(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionMemoryPolicy_setEnableSummarization(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
tpipe_handle_t TPipe_JunctionMemoryPolicy_getSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 171: 1 new TPipe_JunctionMemoryPolicy_setSummarizerCallback
 *  entry point closing the deferred summarizer field.
 *
 *  summarizer: ((String) -> String)?
 *    Reuses existing STRING_STRING_CALLBACK (kind 11). C signature:
 *      const char* fn(uint64_t token, const char* text, size_t text_len)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. token = 0 clears the field. */

int TPipe_JunctionMemoryPolicy_setSummarizerCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 172: 10 new TPipe_Junction_* entry points closing 5 remaining
 *  DiscussionState fields deferred from cycle 82:
 *   - 1 int get/set pair (maxNestedDepth — DiscussionState's own)
 *   - 4 list/map JSON get/set pairs (selectedParticipants,
 *     participantOpinions, voteResults, roundLog)
 *
 *  The setters take JSON-encoded values. The getters return JSON.
 *  Returns 0 on success, -2 on invalid handle, -5 on type mismatch. */

int TPipe_Junction_getDiscussionStateMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionStateMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_getDiscussionStateSelectedParticipantsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionStateSelectedParticipantsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_getDiscussionStateParticipantOpinionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionStateParticipantOpinionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_getDiscussionStateVoteResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionStateVoteResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_getDiscussionStateRoundLogJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionStateRoundLogJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*  Cycle 173: 10 new TPipe_Junction_setWorkflowState* entry points
 *  for the JunctionWorkflowState fields. Cycle 101 exposed all 17
 *  fields as getters; cycle 173 adds setters for the 10 most
 *  important ones (6 simple + 4 JSON list setters).
 *
 *  Simple setters (6):
 *    recipe (int enum ordinal), currentCycle, maxCycles,
 *    completed, handoffOnly, repeatRequested, verificationPassed
 *  JSON list setters (4):
 *    phaseOrder, phaseResults, roundLog
 *
 *  The 6 text fields (planText, voteText, actText, verifyText,
 *  adjustText, outputText) and the discussionDecision nested field
 *  are deferred to a future cycle.
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on type
 *  mismatch. The bool setters take int (0/1) for ABI consistency. */

int TPipe_Junction_setWorkflowStateRecipe(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Junction_setWorkflowStateCurrentCycle(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_setWorkflowStateMaxCycles(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_setWorkflowStateCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_setWorkflowStateHandoffOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_setWorkflowStateRepeatRequested(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_setWorkflowStateVerificationPassed(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_setWorkflowStatePhaseOrderJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_setWorkflowStatePhaseResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_setWorkflowStateRoundLogJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*  Cycle 174: 1 new TPipe_P2PAgentListing_setFactoryCallback entry
 *  point closing the deferred factory field on P2PAgentListing.
 *
 *  factory: (suspend () -> P2PInterface)?
 *    Reuses existing HANDLE_NOARGS_CALLBACK (kind 10). C signature:
 *      tpipe_handle_t fn(uint64_t) — for () -> Handle lambdas
 *
 *  The C function returns a handle. The bridge looks up the
 *  handle in HandleRegistry to get the actual P2PInterface.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when P2P
 *  feature is disabled. token = 0 clears the field. */

int TPipe_P2PAgentListing_setFactoryCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 175: 7 new TPipe_Junction_setWorkflowState* entry points
 *  closing the 6 text fields and the discussionDecision nested
 *  field deferred from cycle 173:
 *  - 6 string setters (planText, voteText, actText, verifyText,
 *    adjustText, outputText)
 *  - 1 JSON setter for discussionDecision
 *
 *  The string setters take UTF-8 bytes. The JSON setter takes a
 *  JSON-encoded DiscussionDecision object.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. */

int TPipe_Junction_setWorkflowStatePlanText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_setWorkflowStateVoteText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_setWorkflowStateActText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_setWorkflowStateVerifyText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_setWorkflowStateAdjustText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_setWorkflowStateOutputText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_setWorkflowStateDiscussionDecisionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*  Cycle 176: 16 new TPipe_Junction_(get|set)DiscussionDecision*
 *  entry points exposing all 8 fields of
 *  com.TTT.Pipeline.DiscussionDecision.
 *
 *  Fields:
 *   - 3 string get/set pairs (topic, decision, moderatorNotes)
 *   - 1 bool get/set pair (consensusReached)
 *   - 1 int get/set pair (roundsExecuted)
 *   - 1 strategy get/set pair (string / int ordinal)
 *   - 1 map JSON get/set pair (participantOpinions)
 *   - 1 list JSON get/set pair (voteResults)
 *
 *  All setters mutate the existing workflowState.discussionDecision
 *  field on the Junction. No new HandleKind is needed because
 *  DiscussionDecision is not a separately addressable object —
 *  it's always a child of JunctionWorkflowState.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. The bool setters take int (0/1). The
 *  strategy setter takes an int ordinal of the DiscussionStrategy enum. */

int TPipe_Junction_getDiscussionDecisionTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionDecisionTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_getDiscussionDecisionDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionDecisionDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_getDiscussionDecisionConsensusReached(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_setDiscussionDecisionConsensusReached(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_getDiscussionDecisionRoundsExecuted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_setDiscussionDecisionRoundsExecuted(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_getDiscussionDecisionStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionDecisionStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Junction_getDiscussionDecisionModeratorNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionDecisionModeratorNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Junction_getDiscussionDecisionParticipantOpinionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionDecisionParticipantOpinionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_getDiscussionDecisionVoteResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_setDiscussionDecisionVoteResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

/*  Cycle 177: 7 new TPipe_Junction_setParticipantOpinion* entry
 *  points for the 7 fields of com.TTT.Pipeline.ParticipantOpinion.
 *  Each setter takes the participant name and a new value, then
 *  updates the corresponding field on the existing
 *  DiscussionDecision.participantOpinions[participantName] entry.
 *
 *  If the participant does not exist in the map, returns -5.
 *  The C side must first create the entry via
 *  TPipe_Junction_setDiscussionDecisionParticipantOpinionsJson.
 *
 *  Fields (7):
 *   - 5 string setters (participantName, opinion, vote, reasoning,
 *     rawOutput)
 *   - 1 int setter (roundNumber)
 *   - 1 double setter (confidence)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 if participant
 *  not found, -7 when PIPELINE feature is disabled. */

int TPipe_Junction_setParticipantOpinionParticipantName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participant_name, const char* value);
int TPipe_Junction_setParticipantOpinionRoundNumber(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participant_name, int value);
int TPipe_Junction_setParticipantOpinionOpinion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participant_name, const char* value);
int TPipe_Junction_setParticipantOpinionVote(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participant_name, const char* value);
int TPipe_Junction_setParticipantOpinionConfidence(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participant_name, double value);
int TPipe_Junction_setParticipantOpinionReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participant_name, const char* value);
int TPipe_Junction_setParticipantOpinionRawOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participant_name, const char* value);

/*  Cycle 178: 5 new TPipe_Junction_setVotingResult* entry points
 *  for the 5 fields of com.TTT.Pipeline.VotingResult. The C side
 *  provides an int index (into the voteResults list) and a
 *  new value.
 *
 *  If the index is out of range, returns -5. The C side must
 *  first create entries via
 *  TPipe_Junction_setDiscussionDecisionVoteResultsJson.
 *
 *  Fields (5):
 *   - 1 string setter (option)
 *   - 2 double setters (weight, percentage)
 *   - 1 bool setter (thresholdMet)
 *   - 1 list JSON setter (supporters: MutableList<String>)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on out-of-range
 *  index, -7 when PIPELINE feature is disabled. */

int TPipe_Junction_setVotingResultOption(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, const char* value);
int TPipe_Junction_setVotingResultWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, double value);
int TPipe_Junction_setVotingResultPercentage(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, double value);
int TPipe_Junction_setVotingResultSupportersJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, const char* json);
int TPipe_Junction_setVotingResultThresholdMet(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, int value);

/*  Cycle 179: 4 new TPipe_PumpStation_getXxxAgentHandle entry points
 *  for the 4 P2PInterface-typed agents on PumpStation:
 *   - interventionAgent
 *   - healthAgent
 *   - lorebookAgent
 *   - summaryAgent
 *
 *  All use the PUMP_STATION stand-in HandleKind (cycle 153 pattern).
 *  Returns 0 if the field is null, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

tpipe_handle_t TPipe_PumpStation_getInterventionAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getHealthAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getLorebookAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 157: 7 new TPipe_*_get*Handle cross-handle getters for P2P
 *  fields whose type is already a HandleKind but was not previously
 *  exposed as a C-callable handle getter. Complement the existing
 *  *Json getter/setter pairs (cycle 44) and the handle:Long-style
 *  nested-handle getters on P2PDescriptor (cycle 115). The fields:
 *  - P2PRequest.context          (ContextWindow?)          → CONTEXT_WINDOW
 *  - P2PRequest.pcpRequest       (PcPRequest?)             → PCP_REQUEST
 *  - P2PRequest.inputSchema      (CustomJsonSchema?)       → CUSTOM_JSON_SCHEMA
 *  - P2PRequest.outputSchema     (CustomJsonSchema?)       → CUSTOM_JSON_SCHEMA
 *  - P2PRequest.returnAddress    (P2PTransport)            → P2P_TRANSPORT
 *  - P2PResponse.rejection       (P2PRejection?)           → P2P_REJECTION
 *  - P2PDescriptor.distributionGridMetadata
 *                               (DistributionGridNodeMetadata?) → DG_NODE_METADATA
 *
 *  Returns 0 when the field is null (matches the cycle 115 pattern).
 *  Returns FEATURE_DISABLED (-7) when P2P feature is disabled. */

tpipe_handle_t TPipe_P2PRequest_getContextHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PRequest_getPcpRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PRequest_getInputSchemaHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PRequest_getOutputSchemaHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PRequest_getReturnAddressHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PResponse_getRejectionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PDescriptor_getDistributionGridMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 158: 3 new TPipe_* entry points closing the 3 remaining fields
 *  on P2PRequirements:
 *  - TPipe_P2PRequirements_getTokenCountingSettingsHandle
 *      tokenCountingSettings: TruncationSettings?   → TRUNCATION_SETTINGS
 *  - TPipe_P2PRequirements_getMultiPageBudgetSettingsHandle
 *      multiPageBudgetSettings: TokenBudgetSettings? → TOKEN_BUDGET
 *  - TPipe_P2PRequirements_setAuthMechanismCallback
 *      authMechanism: (suspend (String) -> Boolean)?
 *      Uses existing BOOL_STRING_CALLBACK CallbackKind (8). The C side
 *      calls TPipe_RegisterLambda to obtain the function token, then
 *      passes it to this setter. The wrapper Kotlin lambda dispatches
 *      the authBody string to the C function via fireBoolString.
 *
 *  Returns 0 on null field for the getters, -2 on invalid handle,
 *  -7 when P2P feature is disabled. The setter returns 0 on success,
 *  -3 on null token, -5 if the field does not exist. */

tpipe_handle_t TPipe_P2PRequirements_getTokenCountingSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PRequirements_getMultiPageBudgetSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRequirements_setAuthMechanismCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 159: 4 new TPipe_Junction_getBinding*Handle entry points closing
 *  the 4 cross-handle fields on each JunctionBinding slot:
 *  - TPipe_Junction_getBindingComponentHandle
 *      component: P2PInterface → PUMP_STATION (stand-in; see cycle 153)
 *  - TPipe_Junction_getBindingDescriptorHandle
 *      descriptor: P2PDescriptor → P2P_DESCRIPTOR
 *  - TPipe_Junction_getBindingTransportHandle
 *      transport: P2PTransport → P2P_TRANSPORT
 *  - TPipe_Junction_getBindingRequirementsHandle
 *      requirements: P2PRequirements → P2P_REQUIREMENTS
 *
 *  Slot convention matches cycle 101 (0=moderator..5=output).
 *  Returns 0 if the binding is unset, -2 on invalid handle, -5 on
 *  out-of-range slot, -7 when PIPELINE feature is disabled. */

tpipe_handle_t TPipe_Junction_getBindingComponentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, int slot);
tpipe_handle_t TPipe_Junction_getBindingDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, int slot);
tpipe_handle_t TPipe_Junction_getBindingTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, int slot);
tpipe_handle_t TPipe_Junction_getBindingRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, int slot);

/*  Cycle 167: 12 new TPipe_Junction_set/getBinding*Json entry points
 *  for the 6 named binding slots (moderator, planner, actor,
 *  verifier, adjuster, output). Each setter takes a JSON-encoded
 *  JunctionBinding (the 7 fields: roleName, component, kind,
 *  weight, descriptor, transport, requirements) and replaces the
 *  existing binding on the Junction at the given slot. Each getter
 *  returns the full binding as a JSON object.
 *
 *  The setters use kotlinx.serialization via Util.deserialize<Any>.
 *  Slot convention matches cycle 101 (0=moderator..5=output).
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on out-of-range
 *  slot or type mismatch, -7 when PIPELINE feature is disabled. */

int TPipe_Junction_setModeratorBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_setPlannerBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_setActorBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_setVerifierBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_setAdjusterBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_Junction_setOutputBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

int TPipe_Junction_getModeratorBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getPlannerBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getActorBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getVerifierBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getAdjusterBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Junction_getOutputBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 209: 14 new TPipe_Bedrock* entry points for the
 *  TPipe-Bedrock provider module. BedrockPipe is a Pipe subclass
 *  that targets AWS Bedrock. BedrockCallMetadata is the per-call
 *  data class harvested from the most recent Bedrock response.
 *
 *  - 1 factory:    TPipe_BedrockPipe_create
 *  - 1 lifecycle:  TPipe_BedrockPipe_release
 *  - 2 region:     TPipe_BedrockPipe_getRegion, TPipe_BedrockPipe_setRegion
 *  - 2 timeout:    TPipe_BedrockPipe_getReadTimeoutSeconds, TPipe_BedrockPipe_setReadTimeoutSeconds
 *  - 2 metadata:   TPipe_BedrockPipe_getLastCallMetadataHandle, TPipe_BedrockPipe_clearLastCallMetadata
 *  - 1 metadata release: TPipe_BedrockCallMetadata_release
 *  - 5 metadata per-field accessors for BedrockCallMetadata:
 *      TPipe_BedrockCallMetadata_getLatencyMs (long)
 *      TPipe_BedrockCallMetadata_getCacheReadInputTokens (long)
 *      TPipe_BedrockCallMetadata_getCacheWriteInputTokens (long)
 *      TPipe_BedrockCallMetadata_getStopReasonJson (nullable string)
 *      TPipe_BedrockCallMetadata_getServiceTierOrdinal (enum ordinal; -2 if null)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPE
 *  feature is disabled. The factory returns 0L on failure. */

tpipe_handle_t TPipe_BedrockPipe_create(graal_isolatethread_t* thread);
int TPipe_BedrockPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_getRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_BedrockPipe_getReadTimeoutSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_setReadTimeoutSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, long value);
tpipe_handle_t TPipe_BedrockPipe_getLastCallMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_clearLastCallMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockCallMetadata_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_BedrockCallMetadata_getLatencyMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_BedrockCallMetadata_getCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_BedrockCallMetadata_getCacheWriteInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockCallMetadata_getStopReasonJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_getServiceTierOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 210: 18 new TPipe_Ollama* entry points for the
 *  TPipe-Ollama provider module. OllamaPipe is a Pipe
 *  subclass that targets a local Ollama server.
 *
 *  - 1 factory:    TPipe_OllamaPipe_create
 *  - 1 release:    TPipe_OllamaPipe_release
 *  - 2 ip/port:    TPipe_OllamaPipe_getIP/setIP, getPort/setPort
 *  - 2 chat:       TPipe_OllamaPipe_getUseChatApi/setUseChatApi
 *  - 2 keepAlive:  TPipe_OllamaPipe_getKeepAlive/setKeepAlive
 *  - 2 think:      TPipe_OllamaPipe_getThink/setThink
 *  - 2 numKeep:    TPipe_OllamaPipe_getNumKeep (nullable), setNumKeep
 *  - 2 minP:       TPipe_OllamaPipe_getMinP (nullable Float), setMinP
 *  - 2 typicalP:   TPipe_OllamaPipe_getTypicalP (nullable Float), setTypicalP
 *  - 2 numCtx:     TPipe_OllamaPipe_getNumCtx (nullable), setNumCtx
 *  - 2 numGpu:     TPipe_OllamaPipe_getNumGpu (nullable), setNumGpu
 *  - 2 numThread:  TPipe_OllamaPipe_getNumThread (nullable), setNumThread
 *
 *  Nullable fields use the (outValue, outHasValue) pattern:
 *  has_value=0 means null. Returns 0 on success, -2 on
 *  invalid handle, -7 when PIPE feature is disabled. */

tpipe_handle_t TPipe_OllamaPipe_create(graal_isolatethread_t* thread);
int TPipe_OllamaPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_getIP(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaPipe_setIP(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaPipe_getPort(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_setPort(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_getUseChatApi(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_setUseChatApi(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_getKeepAlive(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaPipe_setKeepAlive(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaPipe_getThink(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_setThink(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_getNumKeep(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setNumKeep(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, float* out_value, int* out_has_value);
int TPipe_OllamaPipe_setMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, float value, int has_value);
int TPipe_OllamaPipe_getTypicalP(graal_isolatethread_t* thread, tpipe_handle_t handle, float* out_value, int* out_has_value);
int TPipe_OllamaPipe_setTypicalP(graal_isolatethread_t* thread, tpipe_handle_t handle, float value, int has_value);
int TPipe_OllamaPipe_getNumCtx(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setNumCtx(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getNumGpu(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setNumGpu(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getNumThread(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setNumThread(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/*  Cycle 211: 18 new TPipe_OpenRouter* entry points for the
 *  TPipe-OpenRouter provider module. OpenRouterPipe is a
 *  Pipe subclass that targets the OpenRouter.ai API.
 *
 *  - 1 factory:    TPipe_OpenRouterPipe_create
 *  - 1 release:    TPipe_OpenRouterPipe_release
 *  - 2 apiKey:     TPipe_OpenRouterPipe_getAPIKey/setAPIKey
 *  - 2 baseUrl:    TPipe_OpenRouterPipe_getBaseUrl/setBaseUrl
 *  - 2 httpRef:    TPipe_OpenRouterPipe_getHttpReferer/setHttpReferer
 *  - 2 title:      TPipe_OpenRouterPipe_getOpenRouterTitle/setOpenRouterTitle
 *  - 2 serviceTier: TPipe_OpenRouterPipe_getServiceTier (nullable) / setServiceTier
 *  - 2 sessionId:  TPipe_OpenRouterPipe_getSessionId (nullable) / setSessionId
 *  - 2 topLogprobs: TPipe_OpenRouterPipe_getTopLogprobs (nullable) / setTopLogprobs
 *  - 2 minP:       TPipe_OpenRouterPipe_getMinP (nullable Double) / setMinP
 *  - 2 topA:       TPipe_OpenRouterPipe_getTopA (nullable Double) / setTopA
 *  - 2 topK:       TPipe_OpenRouterPipe_getOpenRouterTopK (nullable) / setOpenRouterTopK
 *
 *  Nullable String fields use the (buffer, hasValue) pattern.
 *  Nullable Double fields use the (outValue, outHasValue) pattern.
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPE
 *  feature is disabled. */

tpipe_handle_t TPipe_OpenRouterPipe_create(graal_isolatethread_t* thread);
int TPipe_OpenRouterPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterPipe_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterPipe_getAPIKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setAPIKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_getBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_getHttpReferer(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setHttpReferer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_getOpenRouterTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setOpenRouterTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_getServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterPipe_getMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_OpenRouterPipe_getTopA(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setTopA(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_OpenRouterPipe_getOpenRouterTopK(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setOpenRouterTopK(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/*  Cycle 212: 20 new TPipe_GenericOpenAI* entry points for
 *  the TPipe-GenericOpenAI provider module.
 *  GenericOpenAIPipe targets OpenAI Chat Completions /
 *  Responses / Anthropic Messages APIs.
 *
 *  - 1 factory:    TPipe_GenericOpenAIPipe_create
 *  - 1 release:    TPipe_GenericOpenAIPipe_release
 *  - 2 apiKey:     TPipe_GenericOpenAIPipe_getAPIKey/setAPIKey
 *  - 2 baseUrl:    TPipe_GenericOpenAIPipe_getBaseUrl/setBaseUrl
 *  - 2 apiMode:    TPipe_GenericOpenAIPipe_getApiModeOrdinal/setApiModeOrdinal
 *                  (0=OpenAI, 1=Anthropic, 2=OpenAIResponses)
 *  - 2 apiLocked:  TPipe_GenericOpenAIPipe_getApiModeLocked/setApiModeLocked
 *  - 2 toolChoice: TPipe_GenericOpenAIPipe_getToolChoice (nullable) / setToolChoice
 *  - 2 parallel:   TPipe_GenericOpenAIPipe_getParallelToolCalls (nullable Boolean) / setParallelToolCalls
 *  - 2 frequency:  TPipe_GenericOpenAIPipe_getFrequencyPenalty (nullable Double) / setFrequencyPenalty
 *  - 2 topLogprobs: TPipe_GenericOpenAIPipe_getTopLogprobs (nullable) / setTopLogprobs
 *  - 2 minP:       TPipe_GenericOpenAIPipe_getMinP (nullable Double) / setMinP
 *  - 2 topA:       TPipe_GenericOpenAIPipe_getTopA (nullable Double) / setTopA */

tpipe_handle_t TPipe_GenericOpenAIPipe_create(graal_isolatethread_t* thread);
int TPipe_GenericOpenAIPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_getAPIKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setAPIKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_getBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_getApiModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_setApiModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_GenericOpenAIPipe_getApiModeLocked(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_setApiModeLocked(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_GenericOpenAIPipe_getToolChoice(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setToolChoice(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_getParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_GenericOpenAIPipe_getFrequencyPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setFrequencyPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_GenericOpenAIPipe_getTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_GenericOpenAIPipe_getMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_GenericOpenAIPipe_getTopA(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setTopA(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);

/*  Cycle 213: 13 new TPipe_MCP_* entry points for the
 *  JSON-RPC envelope types (JsonRpcRequest, JsonRpcResponse,
 *  JsonRpcError) used by the Model Context Protocol.
 *
 *  - 1 parse:        TPipe_MCP_parseJsonRpcRequest
 *  - 1 release req:  TPipe_MCP_releaseJsonRpcRequest
 *  - 3 req accessors: TPipe_MCP_getJsonRpcRequestMethod,
 *                     TPipe_MCP_getJsonRpcRequestIdJson,
 *                     TPipe_MCP_getJsonRpcRequestParamsJson
 *  - 1 create resp:  TPipe_MCP_createJsonRpcResponse
 *  - 1 release resp: TPipe_MCP_releaseJsonRpcResponse
 *  - 2 resp accessors: TPipe_MCP_serializeJsonRpcResponse,
 *                      TPipe_MCP_isJsonRpcResponseError
 *  - 1 create err:   TPipe_MCP_createJsonRpcError
 *  - 1 release err:  TPipe_MCP_releaseJsonRpcError
 *  - 2 err accessors: TPipe_MCP_getJsonRpcErrorCode,
 *                     TPipe_MCP_getJsonRpcErrorMessage
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPE
 *  feature is disabled. */

tpipe_handle_t TPipe_MCP_parseJsonRpcRequest(graal_isolatethread_t* thread, const char* value);
int TPipe_MCP_releaseJsonRpcRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getJsonRpcRequestMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getJsonRpcRequestIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getJsonRpcRequestParamsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createJsonRpcResponse(graal_isolatethread_t* thread, const char* id_json, int has_id, const char* result_json, int has_result);
int TPipe_MCP_releaseJsonRpcResponse(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_serializeJsonRpcResponse(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_isJsonRpcResponseError(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_createJsonRpcError(graal_isolatethread_t* thread, int code, const char* message);
int TPipe_MCP_releaseJsonRpcError(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getJsonRpcErrorCode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getJsonRpcErrorMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 214: 10 new TPipe_BedrockConfig* entry points for
 *  the BedrockConfiguration data class from TPipe-Defaults.
 *
 *  - 1 factory:    TPipe_BedrockConfig_create
 *  - 1 release:    TPipe_BedrockConfig_release
 *  - 2 region:     TPipe_BedrockConfig_getRegion/setRegion
 *  - 2 model:      TPipe_BedrockConfig_getModel/setModel
 *  - 2 pipeCount:  TPipe_BedrockConfig_getPipeCount/setPipeCount
 *  - 2 inference:  TPipe_BedrockConfig_getInferenceProfile/setInferenceProfile
 *  - 2 converse:   TPipe_BedrockConfig_getUseConverseApi/setUseConverseApi */

tpipe_handle_t TPipe_BedrockConfig_create(graal_isolatethread_t* thread, const char* region, const char* model);
int TPipe_BedrockConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockConfig_getRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockConfig_setRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockConfig_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockConfig_setPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_BedrockConfig_getInferenceProfile(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockConfig_setInferenceProfile(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockConfig_getUseConverseApi(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockConfig_setUseConverseApi(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 215: 12 new TPipe_TracePayload* entry points for
 *  the TracePayload data class from TPipe-TraceServer.
 *
 *  - 1 factory:    TPipe_TracePayload_create
 *  - 1 release:    TPipe_TracePayload_release
 *  - 2 pipelineId: TPipe_TracePayload_getPipelineId/setPipelineId
 *  - 2 htmlContent: TPipe_TracePayload_getHtmlContent/setHtmlContent
 *  - 2 name:       TPipe_TracePayload_getName/setName
 *  - 2 status:     TPipe_TracePayload_getStatus/setStatus
 *  - 2 kind:       TPipe_TracePayload_getKind (nullable) / setKind
 *  - 1 tagsJson:   TPipe_TracePayload_getTagsJson (read-only) */

tpipe_handle_t TPipe_TracePayload_create(graal_isolatethread_t* thread, const char* pipeline_id, const char* html_content, const char* name, const char* status);
int TPipe_TracePayload_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TracePayload_getPipelineId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TracePayload_setPipelineId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TracePayload_getHtmlContent(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TracePayload_setHtmlContent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TracePayload_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TracePayload_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TracePayload_getStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TracePayload_setStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TracePayload_getKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TracePayload_setKind(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_TracePayload_getTagsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 216: 2 new TPipe_Tuner* entry points.
 *
 *  - TPipe_Tuner_getDefaultTestString: returns the canonical
 *    test string used by the TPipe-Tuner CLI tool.
 *  - TPipe_Tuner_countTokens: wraps
 *    com.TTT.Context.Dictionary.countTokens(text, tsHandle).
 *
 *  The full tuner search algorithm is not exposed; a
 *  future cycle could add TPipe_Tuner_run(text, expected)
 *  that returns a TruncationSettings handle with the
 *  best-fit configuration. */

int TPipe_Tuner_getDefaultTestString(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Tuner_countTokens(graal_isolatethread_t* thread, const char* text, tpipe_handle_t ts_handle);

/*  Cycle 217: 14 new TPipe_BedrockPipe_* entry points for
 *  the remaining BedrockPipe private fields.
 *
 *  - 2 useConverseApi: TPipe_BedrockPipe_getUseConverseApi/setUseConverseApi
 *  - 2 guardrailId:    TPipe_BedrockPipe_getGuardrailIdentifier/setGuardrailIdentifier
 *  - 2 guardrailVer:   TPipe_BedrockPipe_getGuardrailVersion/setGuardrailVersion
 *  - 1 hasGuardrail:   TPipe_BedrockPipe_hasGuardrail
 *  - 1 clearGuardrail: TPipe_BedrockPipe_clearGuardrail
 *  - 1 hasPerfConfig:  TPipe_BedrockPipe_hasPerformanceConfig
 *  - 1 clearPerfConfig: TPipe_BedrockPipe_clearPerformanceConfig
 *  - 2 serviceTier:    TPipe_BedrockPipe_getServiceTierOrdinal/setServiceTierOrdinal */

int TPipe_BedrockPipe_getUseConverseApi(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_setUseConverseApi(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_BedrockPipe_getGuardrailIdentifier(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setGuardrailIdentifier(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_getGuardrailVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setGuardrailVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_hasGuardrail(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_clearGuardrail(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_hasPerformanceConfig(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_clearPerformanceConfig(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_getServiceTierOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_setServiceTierOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/*  Cycle 218: 12 new TPipe_OllamaPipe_* entry points for
 *  the remaining OllamaPipe private fields:
 *   - 2 repeatLastN: TPipe_OllamaPipe_getRepeatLastN (nullable) / setRepeatLastN
 *   - 2 frequency:   TPipe_OllamaPipe_getFrequencyPenalty (nullable Float) / set
 *   - 2 mirostat:    TPipe_OllamaPipe_getMirostat (nullable) / set
 *   - 2 mirostatTau: TPipe_OllamaPipe_getMirostatTau (nullable Float) / set
 *   - 2 mirostatEta: TPipe_OllamaPipe_getMirostatEta (nullable Float) / set
 *   - 2 penalizeNewline: TPipe_OllamaPipe_getPenalizeNewline (nullable Boolean) / set */

int TPipe_OllamaPipe_getRepeatLastN(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setRepeatLastN(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getFrequencyPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, float* out_value, int* out_has_value);
int TPipe_OllamaPipe_setFrequencyPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, float value, int has_value);
int TPipe_OllamaPipe_getMirostat(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setMirostat(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getMirostatTau(graal_isolatethread_t* thread, tpipe_handle_t handle, float* out_value, int* out_has_value);
int TPipe_OllamaPipe_setMirostatTau(graal_isolatethread_t* thread, tpipe_handle_t handle, float value, int has_value);
int TPipe_OllamaPipe_getMirostatEta(graal_isolatethread_t* thread, tpipe_handle_t handle, float* out_value, int* out_has_value);
int TPipe_OllamaPipe_setMirostatEta(graal_isolatethread_t* thread, tpipe_handle_t handle, float value, int has_value);
int TPipe_OllamaPipe_getPenalizeNewline(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setPenalizeNewline(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/*  Cycle 219: 14 new TPipe_OllamaPipe_* entry points for
 *  the last 7 OllamaPipe private fields.
 *   - 2 numa:     TPipe_OllamaPipe_getNuma/setNuma
 *   - 2 numBatch: TPipe_OllamaPipe_getNumBatch/setNumBatch
 *   - 2 mainGpu:  TPipe_OllamaPipe_getMainGpu/setMainGpu
 *   - 2 lowVram:  TPipe_OllamaPipe_getLowVram/setLowVram
 *   - 2 vocabOnly: TPipe_OllamaPipe_getVocabOnly/setVocabOnly
 *   - 2 useMmap:  TPipe_OllamaPipe_getUseMmap/setUseMmap
 *   - 2 useMlock: TPipe_OllamaPipe_getUseMlock/setUseMlock */

int TPipe_OllamaPipe_getNuma(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setNuma(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getNumBatch(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setNumBatch(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getMainGpu(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setMainGpu(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getLowVram(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setLowVram(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getVocabOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setVocabOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getUseMmap(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setUseMmap(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OllamaPipe_getUseMlock(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setUseMlock(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/*  Cycle 220: 14 new TPipe_OllamaConfig* entry points for
 *  the OllamaConfiguration data class from TPipe-Defaults.
 *   - 1 factory:    TPipe_OllamaConfig_create
 *  - 1 release:    TPipe_OllamaConfig_release
 *  - 2 model:      TPipe_OllamaConfig_getModel/setModel
 *  - 2 pipeCount:  TPipe_OllamaConfig_getPipeCount/setPipeCount
 *  - 2 host:       TPipe_OllamaConfig_getHost/setHost
 *  - 2 port:       TPipe_OllamaConfig_getPort/setPort
 *  - 2 timeout:    TPipe_OllamaConfig_getTimeout (long) /setTimeout
 *  - 2 useHttps:   TPipe_OllamaConfig_getUseHttps/setUseHttps */

tpipe_handle_t TPipe_OllamaConfig_create(graal_isolatethread_t* thread, const char* model);
int TPipe_OllamaConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaConfig_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaConfig_setPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaConfig_getHost(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaConfig_setHost(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaConfig_getPort(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaConfig_setPort(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
long TPipe_OllamaConfig_getTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaConfig_setTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, long value);
int TPipe_OllamaConfig_getUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaConfig_setUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 221: 12 new TPipe_OpenRouterPipe_* entry points
 *  for the 6 simple scalar OpenRouterPipe private fields
 *  not covered by cycle 211.
 *   - 2 frequencyPenalty: TPipe_OpenRouterPipe_getFrequencyPenalty (nullable Double) / set
 *   - 2 logprobs:         TPipe_OpenRouterPipe_getLogprobs (nullable Boolean) / set
 *   - 2 parallel:         TPipe_OpenRouterPipe_getParallelToolCalls (nullable Boolean) / set
 *   - 2 structured:       TPipe_OpenRouterPipe_getStructuredOutputs (nullable Boolean) / set
 *   - 2 verbosity:        TPipe_OpenRouterPipe_getVerbosity (nullable) / set
 *   - 2 user:             TPipe_OpenRouterPipe_getOpenRouterUser (nullable) / set */

int TPipe_OpenRouterPipe_getFrequencyPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setFrequencyPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_OpenRouterPipe_getLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterPipe_getParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterPipe_getStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterPipe_getVerbosity(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setVerbosity(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getOpenRouterUser(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setOpenRouterUser(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);

/*  Cycle 222: 14 new TPipe_OpenRouterConfig* entry points
 *  for the OpenRouterConfiguration data class from
 *  TPipe-Defaults.
 *   - 1 factory:    TPipe_OpenRouterConfig_create
 *   - 1 release:    TPipe_OpenRouterConfig_release
 *   - 2 model:      TPipe_OpenRouterConfig_getModel/setModel
 *   - 2 apiKey:     TPipe_OpenRouterConfig_getApiKey/setApiKey
 *   - 2 pipeCount:  TPipe_OpenRouterConfig_getPipeCount/setPipeCount
 *   - 2 baseUrl:    TPipe_OpenRouterConfig_getBaseUrl/setBaseUrl
 *   - 2 httpRef:    TPipe_OpenRouterConfig_getHttpReferer/setHttpReferer
 *   - 2 title:      TPipe_OpenRouterConfig_getOpenRouterTitle/setOpenRouterTitle */

tpipe_handle_t TPipe_OpenRouterConfig_create(graal_isolatethread_t* thread, const char* model, const char* api_key);
int TPipe_OpenRouterConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterConfig_getApiKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setApiKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterConfig_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterConfig_setPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OpenRouterConfig_getBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterConfig_getHttpReferer(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setHttpReferer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterConfig_getOpenRouterTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setOpenRouterTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 223: 14 new TPipe_GenericOpenAIPipe_* entry points
 *  for the 7 GenericOpenAIPipe simple fields not covered
 *  by cycle 212.
 *   - 2 structured:    TPipe_GenericOpenAIPipe_getStructuredOutputs (nullable Boolean) / set
 *   - 2 logprobs:      TPipe_GenericOpenAIPipe_getLogprobs (nullable Boolean) / set
 *   - 2 reasoning:     TPipe_GenericOpenAIPipe_getReasoningEnabled (nullable Boolean) / set
 *   - 2 streamReason:  TPipe_GenericOpenAIPipe_getStreamingReasoning / set
 *   - 2 streamIn:      TPipe_GenericOpenAIPipe_getStreamingInputTokens / set
 *   - 2 streamOut:     TPipe_GenericOpenAIPipe_getStreamingOutputTokens / set
 *   - 2 streamReasonT: TPipe_GenericOpenAIPipe_getStreamingReasoningTokens / set */

int TPipe_GenericOpenAIPipe_getStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_GenericOpenAIPipe_getLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_GenericOpenAIPipe_getReasoningEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_GenericOpenAIPipe_setReasoningEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_GenericOpenAIPipe_getStreamingReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setStreamingReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_getStreamingInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_setStreamingInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_GenericOpenAIPipe_getStreamingOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_setStreamingOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_GenericOpenAIPipe_getStreamingReasoningTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_setStreamingReasoningTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 224: 14 new TPipe_GenericOpenAIConfig* entry points
 *  for the GenericOpenAIConfiguration data class from
 *  TPipe-Defaults.
 *   - 1 factory:    TPipe_GenericOpenAIConfig_create
 *   - 1 release:    TPipe_GenericOpenAIConfig_release
 *   - 2 model:      TPipe_GenericOpenAIConfig_getModel/setModel
 *   - 2 apiKey:     TPipe_GenericOpenAIConfig_getApiKey/setApiKey
 *   - 2 pipeCount:  TPipe_GenericOpenAIConfig_getPipeCount/setPipeCount
 *   - 2 baseUrl:    TPipe_GenericOpenAIConfig_getBaseUrl/setBaseUrl
 *   - 2 apiMode:    TPipe_GenericOpenAIConfig_getApiMode/setApiMode
 *   - 2 httpRef:    TPipe_GenericOpenAIConfig_getHttpReferer/setHttpReferer */

tpipe_handle_t TPipe_GenericOpenAIConfig_create(graal_isolatethread_t* thread, const char* model);
int TPipe_GenericOpenAIConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIConfig_getApiKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setApiKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIConfig_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIConfig_setPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_GenericOpenAIConfig_getBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setBaseUrl(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIConfig_getApiMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setApiMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIConfig_getHttpReferer(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setHttpReferer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 225: 18 new TPipe_MCP_* entry points for the 3
 *  core MCP data class types: McpTool, McpResource, McpPrompt.
 *
 *  McpTool (4 per-field + 2 lifecycle = 6):
 *   - 1 factory:    TPipe_MCP_createMcpTool
 *   - 1 release:    TPipe_MCP_releaseMcpTool
 *   - 2 name:       TPipe_MCP_getMcpToolName (String)
 *   - 1 description: TPipe_MCP_getMcpToolDescription (nullable)
 *   - 2 schema:     TPipe_MCP_getMcpToolInputSchemaJson (JsonObject),
 *                   TPipe_MCP_getMcpToolOutputSchemaJson (nullable)
 *
 *  McpResource (4 per-field + 2 lifecycle = 6):
 *   - 1 factory:    TPipe_MCP_createMcpResource
 *   - 1 release:    TPipe_MCP_releaseMcpResource
 *   - 2 uri:        TPipe_MCP_getMcpResourceUri (String)
 *   - 2 name:       TPipe_MCP_getMcpResourceName (String)
 *   - 1 description: TPipe_MCP_getMcpResourceDescription (nullable)
 *   - 1 mimeType:   TPipe_MCP_getMcpResourceMimeType (nullable)
 *
 *  McpPrompt (2 per-field + 2 lifecycle = 4):
 *   - 1 factory:    TPipe_MCP_createMcpPrompt
 *   - 1 release:    TPipe_MCP_releaseMcpPrompt
 *   - 2 name:       TPipe_MCP_getMcpPromptName (String)
 *   - 1 description: TPipe_MCP_getMcpPromptDescription (nullable) */

tpipe_handle_t TPipe_MCP_createMcpTool(graal_isolatethread_t* thread, const char* name, const char* input_schema_json);
int TPipe_MCP_releaseMcpTool(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpToolName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpToolDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpToolInputSchemaJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpToolOutputSchemaJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createMcpResource(graal_isolatethread_t* thread, const char* uri, const char* name);
int TPipe_MCP_releaseMcpResource(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpResourceUri(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpResourceName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpResourceDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpResourceMimeType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createMcpPrompt(graal_isolatethread_t* thread, const char* name);
int TPipe_MCP_releaseMcpPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpPromptName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpPromptDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 226: 13 new TPipe_Trace* entry points for the 2
 *  core TraceServer data class types: TraceEvent, TraceSummary.
 *
 *  TraceEvent (4 per-field + 2 lifecycle = 6):
 *   - 1 factory:    TPipe_TraceEvent_create
 *   - 1 release:    TPipe_TraceEvent_release
 *   - 1 eventId:    TPipe_TraceEvent_getEventId
 *   - 1 ts:         TPipe_TraceEvent_getTs (long)
 *   - 1 type:       TPipe_TraceEvent_getType
 *   - 1 payload:    TPipe_TraceEvent_getPayloadJson (JsonElement)
 *
 *  TraceSummary (5 per-field + 2 lifecycle = 7):
 *   - 1 factory:    TPipe_TraceSummary_create
 *   - 1 release:    TPipe_TraceSummary_release
 *   - 1 id:         TPipe_TraceSummary_getId
 *   - 1 timestamp:  TPipe_TraceSummary_getTimestamp (long)
 *   - 1 name:       TPipe_TraceSummary_getName
 *   - 1 status:     TPipe_TraceSummary_getStatus
 *   - 1 kind:       TPipe_TraceSummary_getKind (nullable) */

tpipe_handle_t TPipe_TraceEvent_create(graal_isolatethread_t* thread, const char* event_id, long ts, const char* type, const char* payload_json);
int TPipe_TraceEvent_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceEvent_getEventId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
long TPipe_TraceEvent_getTs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceEvent_getType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceEvent_getPayloadJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_TraceSummary_create(graal_isolatethread_t* thread, const char* id, long timestamp, const char* name, const char* status);
int TPipe_TraceSummary_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceSummary_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
long TPipe_TraceSummary_getTimestamp(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceSummary_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceSummary_getStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceSummary_getKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 227: 3 new TPipe_BedrockCallMetadata_get*Count entry
 *  points for the 3 list fields of BedrockCallMetadata.
 *
 *  The list fields are AWS SDK types (ToolUseBlock, Citation,
 *  GuardrailAssessment) that are NOT registered for AOT
 *  serialization. The C side can read the list count to
 *  know whether to expect these artifacts. Full JSON
 *  dumping requires AOT registration of the AWS SDK types,
 *  which is a separate effort.
 *
 *  Returns: 0 if empty, N if N elements, or -1 on error. */

int TPipe_BedrockCallMetadata_getToolUseCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockCallMetadata_getCitationsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockCallMetadata_getGuardAssessmentsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 228: 3 new TPipe_BedrockMultimodalPipe_* entry
 *  points for the BedrockMultimodalPipe subclass.
 *
 *  - 1 factory:    TPipe_BedrockMultimodalPipe_create
 *  - 1 release:    TPipe_BedrockMultimodalPipe_release
 *  - 1 isMulti:    TPipe_BedrockMultimodalPipe_isMultimodal (1 if BedrockMultimodalPipe, 0 if BedrockPipe)
 *
 *  BedrockMultimodalPipe is allocated under BEDROCK_PIPE
 *  HandleKind so the existing TPipe_BedrockPipe_* accessors
 *  work on the handle. */

tpipe_handle_t TPipe_BedrockMultimodalPipe_create(graal_isolatethread_t* thread);
int TPipe_BedrockMultimodalPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockMultimodalPipe_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockMultimodalPipe_isMultimodal(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 229: 3 new TPipe_JunctionBinding_set* entry points
 *  for the 3 simple JunctionBinding private `val` fields.
 *   - 1 roleName:  TPipe_JunctionBinding_setRoleName (String)
 *   - 1 kind:      TPipe_JunctionBinding_setKindOrdinal (enum ordinal)
 *   - 1 weight:    TPipe_JunctionBinding_setWeight (Double)
 *
 *  The 4 cross-handle fields (component, descriptor,
 *  transport, requirements) are deferred. */

int TPipe_JunctionBinding_setRoleName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionBinding_setKindOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_JunctionBinding_setWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);

/*  Cycle 230: 8 new TPipe_MCP_* entry points for the 2
 *  small MCP metadata data class types: McpIcon, McpAnnotations.
 *
 *  McpIcon (2 per-field + 2 lifecycle = 4):
 *   - 1 factory:    TPipe_MCP_createMcpIcon
 *   - 1 release:    TPipe_MCP_releaseMcpIcon
 *   - 1 src:        TPipe_MCP_getMcpIconSrc
 *   - 1 type:       TPipe_MCP_getMcpIconType (nullable)
 *
 *  McpAnnotations (2 per-field + 2 lifecycle = 4):
 *   - 1 factory:    TPipe_MCP_createMcpAnnotations
 *   - 1 release:    TPipe_MCP_releaseMcpAnnotations
 *   - 1 audience:   TPipe_MCP_getMcpAnnotationsAudienceJson (List<String> as JSON)
 *   - 1 priority:   TPipe_MCP_getMcpAnnotationsPriority (nullable Double) */

tpipe_handle_t TPipe_MCP_createMcpIcon(graal_isolatethread_t* thread, const char* src);
int TPipe_MCP_releaseMcpIcon(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpIconSrc(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpIconType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createMcpAnnotations(graal_isolatethread_t* thread);
int TPipe_MCP_releaseMcpAnnotations(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpAnnotationsAudienceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpAnnotationsPriority(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);

/*  Cycle 231: 6 new TPipe_MCP_* entry points for McpRequest.
 *   - 1 factory: TPipe_MCP_createMcpRequest
 *   - 1 release: TPipe_MCP_releaseMcpRequest
 *   - 4 counts:  TPipe_MCP_getMcpRequestToolsCount,
 *                TPipe_MCP_getMcpRequestResourcesCount,
 *                TPipe_MCP_getMcpRequestResourceTemplatesCount,
 *                TPipe_MCP_getMcpRequestPromptsCount */

tpipe_handle_t TPipe_MCP_createMcpRequest(graal_isolatethread_t* thread);
int TPipe_MCP_releaseMcpRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpRequestToolsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpRequestResourcesCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpRequestResourceTemplatesCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpRequestPromptsCount(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 232: 14 new TPipe_MCP_* entry points for
 *  McpResourceTemplate (4 per-field + 2 lifecycle = 6) and
 *  McpPromptArgument (3 per-field + 2 lifecycle = 5).
 *
 *  McpResourceTemplate:
 *   - 1 factory: TPipe_MCP_createMcpResourceTemplate
 *   - 1 release: TPipe_MCP_releaseMcpResourceTemplate
 *   - 1 uri:     TPipe_MCP_getMcpResourceTemplateUriTemplate
 *   - 1 name:    TPipe_MCP_getMcpResourceTemplateName
 *   - 1 descr:   TPipe_MCP_getMcpResourceTemplateDescription (nullable)
 *   - 1 mime:    TPipe_MCP_getMcpResourceTemplateMimeType (nullable)
 *
 *  McpPromptArgument:
 *   - 1 factory: TPipe_MCP_createMcpPromptArgument
 *   - 1 release: TPipe_MCP_releaseMcpPromptArgument
 *   - 1 name:    TPipe_MCP_getMcpPromptArgumentName
 *   - 1 descr:   TPipe_MCP_getMcpPromptArgumentDescription (nullable)
 *   - 1 req:     TPipe_MCP_getMcpPromptArgumentRequired (Boolean) */

tpipe_handle_t TPipe_MCP_createMcpResourceTemplate(graal_isolatethread_t* thread, const char* uri_template, const char* name);
int TPipe_MCP_releaseMcpResourceTemplate(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpResourceTemplateUriTemplate(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpResourceTemplateName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpResourceTemplateDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpResourceTemplateMimeType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createMcpPromptArgument(graal_isolatethread_t* thread, const char* name);
int TPipe_MCP_releaseMcpPromptArgument(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpPromptArgumentName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpPromptArgumentDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpPromptArgumentRequired(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 233: 11 new TPipe_MCP_* entry points for
 *  McpJsonRpcError (3 per-field + 2 lifecycle = 5) and
 *  McpJsonRpcRequest (4 per-field + 2 lifecycle = 6).
 *  McpJsonRpcResponse is deferred.
 *
 *  McpJsonRpcError:
 *   - 1 factory: TPipe_MCP_createMcpJsonRpcError
 *   - 1 release: TPipe_MCP_releaseMcpJsonRpcError
 *   - 1 code:    TPipe_MCP_getMcpJsonRpcErrorCode
 *   - 1 message: TPipe_MCP_getMcpJsonRpcErrorMessage
 *   - 1 data:    TPipe_MCP_getMcpJsonRpcErrorDataJson (nullable)
 *
 *  McpJsonRpcRequest:
 *   - 1 factory: TPipe_MCP_createMcpJsonRpcRequest
 *   - 1 release: TPipe_MCP_releaseMcpJsonRpcRequest
 *   - 1 jsonrpc: TPipe_MCP_getMcpJsonRpcRequestJsonrpc
 *   - 1 id:      TPipe_MCP_getMcpJsonRpcRequestIdJson (nullable)
 *   - 1 method:  TPipe_MCP_getMcpJsonRpcRequestMethod
 *   - 1 params:  TPipe_MCP_getMcpJsonRpcRequestParamsJson (nullable) */

tpipe_handle_t TPipe_MCP_createMcpJsonRpcError(graal_isolatethread_t* thread, int code, const char* message);
int TPipe_MCP_releaseMcpJsonRpcError(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpJsonRpcErrorCode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpJsonRpcErrorMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpJsonRpcErrorDataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createMcpJsonRpcRequest(graal_isolatethread_t* thread, const char* method);
int TPipe_MCP_releaseMcpJsonRpcRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpJsonRpcRequestJsonrpc(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpJsonRpcRequestIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpJsonRpcRequestMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpJsonRpcRequestParamsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 234: 6 new TPipe_MCP_* entry points for
 *  McpJsonRpcResponse.
 *   - 1 factory: TPipe_MCP_createMcpJsonRpcResponse
 *   - 1 release: TPipe_MCP_releaseMcpJsonRpcResponse
 *   - 1 jsonrpc: TPipe_MCP_getMcpJsonRpcResponseJsonrpc
 *   - 1 id:      TPipe_MCP_getMcpJsonRpcResponseIdJson (nullable)
 *   - 1 result:  TPipe_MCP_getMcpJsonRpcResponseResultJson (nullable)
 *   - 1 isErr:   TPipe_MCP_isMcpJsonRpcResponseError (1 if error != null) */

tpipe_handle_t TPipe_MCP_createMcpJsonRpcResponse(graal_isolatethread_t* thread, const char* id_json, int has_id, const char* result_json, int has_result);
int TPipe_MCP_releaseMcpJsonRpcResponse(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getMcpJsonRpcResponseJsonrpc(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpJsonRpcResponseIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_getMcpJsonRpcResponseResultJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_isMcpJsonRpcResponseError(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 235: 22 new TPipe_Trace* entry points for
 *  AuthRequest (3 per-field + 2 lifecycle = 5),
 *  AuthResponse (3 per-field + 2 lifecycle = 5),
 *  RefreshRequest (1 per-field + 2 lifecycle = 3),
 *  RefreshResponse (3 per-field + 2 lifecycle = 5),
 *  ErrorEnvelope (2 per-field + 2 lifecycle = 4).
 *
 *  AuthRequest:
 *   - 1 factory: TPipe_TraceAuthRequest_create
 *   - 1 release: TPipe_TraceAuthRequest_release
 *   - 3 fields:  TPipe_TraceAuthRequest_getKey (nullable),
 *                TPipe_TraceAuthRequest_getUsername (nullable),
 *                TPipe_TraceAuthRequest_getPassword (nullable)
 *
 *  AuthResponse:
 *   - 1 factory: TPipe_TraceAuthResponse_create
 *   - 1 release: TPipe_TraceAuthResponse_release
 *   - 3 fields:  TPipe_TraceAuthResponse_getToken,
 *                TPipe_TraceAuthResponse_getRefreshToken (nullable),
 *                TPipe_TraceAuthResponse_getExpiresInMs (nullable Long)
 *
 *  RefreshRequest:
 *   - 1 factory: TPipe_TraceRefreshRequest_create
 *   - 1 release: TPipe_TraceRefreshRequest_release
 *   - 1 field:   TPipe_TraceRefreshRequest_getRefreshToken (nullable)
 *
 *  RefreshResponse:
 *   - 1 factory: TPipe_TraceRefreshResponse_create
 *   - 1 release: TPipe_TraceRefreshResponse_release
 *   - 3 fields:  TPipe_TraceRefreshResponse_getToken,
 *                TPipe_TraceRefreshResponse_getRefreshToken,
 *                TPipe_TraceRefreshResponse_getExpiresInMs (Long)
 *
 *  ErrorEnvelope:
 *   - 1 factory: TPipe_TraceErrorEnvelope_create
 *   - 1 release: TPipe_TraceErrorEnvelope_release
 *   - 2 fields:  TPipe_TraceErrorEnvelope_getError,
 *                TPipe_TraceErrorEnvelope_getMessage */

tpipe_handle_t TPipe_TraceAuthRequest_create(graal_isolatethread_t* thread);
int TPipe_TraceAuthRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceAuthRequest_getKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthRequest_getUsername(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthRequest_getPassword(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_TraceAuthResponse_create(graal_isolatethread_t* thread, const char* token);
int TPipe_TraceAuthResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceAuthResponse_getToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthResponse_getRefreshToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthResponse_getExpiresInMs(graal_isolatethread_t* thread, tpipe_handle_t handle, long* out_value, int* out_has_value);
tpipe_handle_t TPipe_TraceRefreshRequest_create(graal_isolatethread_t* thread);
int TPipe_TraceRefreshRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceRefreshRequest_getRefreshToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_TraceRefreshResponse_create(graal_isolatethread_t* thread, const char* token, const char* refresh_token, long expires_in_ms);
int TPipe_TraceRefreshResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceRefreshResponse_getToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceRefreshResponse_getRefreshToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
long TPipe_TraceRefreshResponse_getExpiresInMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TraceErrorEnvelope_create(graal_isolatethread_t* thread, const char* error, const char* message);
int TPipe_TraceErrorEnvelope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceErrorEnvelope_getError(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceErrorEnvelope_getMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 236: 4 new TPipe_JunctionBinding_set*Handle entry
 *  points for the 4 cross-handle JunctionBinding fields.
 *   - 1 component:    TPipe_JunctionBinding_setComponentHandle (P2P_INTERFACE)
 *   - 1 descriptor:   TPipe_JunctionBinding_setDescriptorHandle (P2P_DESCRIPTOR)
 *   - 1 transport:    TPipe_JunctionBinding_setTransportHandle (P2P_TRANSPORT)
 *   - 1 requirements: TPipe_JunctionBinding_setRequirementsHandle (P2P_REQUIREMENTS)
 *
 *  child_handle = 0 clears the field. */

int TPipe_JunctionBinding_setComponentHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_JunctionBinding_setDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_JunctionBinding_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_JunctionBinding_setRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  Cycle 237: 26 new TPipe_*GridConfig_* entry points for the
 *  Defaults.BedrockGridConfiguration and Defaults.OllamaGridConfiguration
 *  data classes from TPipe-Defaults.
 *
 *  BedrockGridConfiguration (10):
 *   - 1 factory:    TPipe_BedrockGridConfig_create (region, model)
 *   - 1 release:    TPipe_BedrockGridConfig_release
 *   - 2 model:      TPipe_BedrockGridConfig_getModel, _setModel
 *   - 2 region:     TPipe_BedrockGridConfig_getRegion, _setRegion
 *   - 2 pipeCount:  TPipe_BedrockGridConfig_getPipeCount, _setPipeCount
 *   - 2 inference:  TPipe_BedrockGridConfig_getInferenceProfile, _setInferenceProfile
 *   - 1 useConverse: TPipe_BedrockGridConfig_getUseConverseApi (read-only)
 *
 *  OllamaGridConfiguration (16):
 *   - 1 factory:    TPipe_OllamaGridConfig_create
 *   - 1 release:    TPipe_OllamaGridConfig_release
 *   - 2 model:      TPipe_OllamaGridConfig_getModel, _setModel
 *   - 2 host:       TPipe_OllamaGridConfig_getHost, _setHost
 *   - 2 port:       TPipe_OllamaGridConfig_getPort, _setPort
 *   - 2 timeout:    TPipe_OllamaGridConfig_getTimeout (Long), _setTimeout
 *   - 2 useHttps:   TPipe_OllamaGridConfig_getUseHttps, _setUseHttps
 *   - 2 pipeCount:  TPipe_OllamaGridConfig_getPipeCount, _setPipeCount
 *   - 2 useBearer:  TPipe_OllamaGridConfig_getUseBearerAuth (nullable Boolean),
 *                   _setUseBearerAuth
 *
 *  The 4 nullable credential String fields on BedrockGridConfiguration
 *  (accessKey, secretKey, sessionToken, profileName) and the
 *  bearerToken String field on OllamaGridConfiguration are deferred
 *  to a follow-up cycle (full nullable String setters). */

tpipe_handle_t TPipe_BedrockGridConfig_create(graal_isolatethread_t* thread, const char* region, const char* model);
int TPipe_BedrockGridConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockGridConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockGridConfig_getRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockGridConfig_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockGridConfig_setPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_BedrockGridConfig_getInferenceProfile(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setInferenceProfile(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockGridConfig_getUseConverseApi(graal_isolatethread_t* thread, tpipe_handle_t handle);

tpipe_handle_t TPipe_OllamaGridConfig_create(graal_isolatethread_t* thread, const char* model);
int TPipe_OllamaGridConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaGridConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaGridConfig_getHost(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaGridConfig_setHost(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaGridConfig_getPort(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_setPort(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
long TPipe_OllamaGridConfig_getTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_setTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, long value);
int TPipe_OllamaGridConfig_getUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_setUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaGridConfig_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_setPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaGridConfig_getUseBearerAuth(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaGridConfig_setUseBearerAuth(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/*  Cycle 238: 16 new TPipe_*Config_* entry points for the
 *  4 nullable credential String fields on BedrockConfiguration
 *  and the 4 nullable credential String fields on
 *  BedrockGridConfiguration.
 *
 *  BedrockConfiguration credentials (8):
 *   - 2 accessKey:    TPipe_BedrockConfig_getAccessKey (nullable String),
 *                     TPipe_BedrockConfig_setAccessKey (nullable String)
 *   - 2 secretKey:    TPipe_BedrockConfig_getSecretKey (nullable String),
 *                     TPipe_BedrockConfig_setSecretKey (nullable String)
 *   - 2 sessionToken: TPipe_BedrockConfig_getSessionToken (nullable String),
 *                     TPipe_BedrockConfig_setSessionToken (nullable String)
 *   - 2 profileName:  TPipe_BedrockConfig_getProfileName (nullable String),
 *                     TPipe_BedrockConfig_setProfileName (nullable String)
 *
 *  BedrockGridConfiguration credentials (8):
 *   - 2 accessKey:    TPipe_BedrockGridConfig_getAccessKey (nullable String),
 *                     TPipe_BedrockGridConfig_setAccessKey (nullable String)
 *   - 2 secretKey:    TPipe_BedrockGridConfig_getSecretKey (nullable String),
 *                     TPipe_BedrockGridConfig_setSecretKey (nullable String)
 *   - 2 sessionToken: TPipe_BedrockGridConfig_getSessionToken (nullable String),
 *                     TPipe_BedrockGridConfig_setSessionToken (nullable String)
 *   - 2 profileName:  TPipe_BedrockGridConfig_getProfileName (nullable String),
 *                     TPipe_BedrockGridConfig_setProfileName (nullable String)
 *
 *  Nullable String pattern:
 *   - getter returns the string "null" when the field is null
 *   - setter takes (value, has_value) — has_value=0 sets the
 *     field to null, has_value=1 sets it to the UTF-8 string */

int TPipe_BedrockConfig_getAccessKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockConfig_setAccessKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockConfig_getSecretKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockConfig_setSecretKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockConfig_getSessionToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockConfig_setSessionToken(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockConfig_getProfileName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockConfig_setProfileName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);

int TPipe_BedrockGridConfig_getAccessKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setAccessKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockGridConfig_getSecretKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setSecretKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockGridConfig_getSessionToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setSessionToken(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockGridConfig_getProfileName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setProfileName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);

/*  Cycle 239: 12 new TPipe_PublicListingDefaults_* entry points
 *  for the DistributionGridPublicListingDefaultsConfiguration
 *  data class from TPipe-Defaults.
 *
 *   - 1 factory:    TPipe_PublicListingDefaults_create
 *   - 1 release:    TPipe_PublicListingDefaults_release
 *   - 2 title:      TPipe_PublicListingDefaults_getTitle, _setTitle
 *   - 2 summary:    TPipe_PublicListingDefaults_getSummary, _setSummary
 *   - 2 categories: TPipe_PublicListingDefaults_getCategoriesJson, _setCategoriesJson
 *   - 2 tags:       TPipe_PublicListingDefaults_getTagsJson, _setTagsJson
 *   - 2 lease:      TPipe_PublicListingDefaults_getRequestedLeaseSeconds, _setRequestedLeaseSeconds
 *
 *  categories and tags are exposed as JSON arrays of String
 *  (MutableList<String>). The default is an empty array "[]". */

tpipe_handle_t TPipe_PublicListingDefaults_create(graal_isolatethread_t* thread);
int TPipe_PublicListingDefaults_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PublicListingDefaults_getTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PublicListingDefaults_setTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PublicListingDefaults_getSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PublicListingDefaults_setSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PublicListingDefaults_getCategoriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PublicListingDefaults_setCategoriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PublicListingDefaults_getTagsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PublicListingDefaults_setTagsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PublicListingDefaults_getRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PublicListingDefaults_setRequestedLeaseSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 240: 6 new TPipe_DistributionGridRoleSeed_* entry
 *  points for the DistributionGridRoleSeed data class.
 *
 *   - 1 factory:  TPipe_DistributionGridRoleSeed_create
 *   - 1 release:  TPipe_DistributionGridRoleSeed_release
 *   - 2 descriptor:   _getDescriptorHandle (P2P_DESCRIPTOR),
 *                    _setDescriptorHandle
 *   - 2 requirements: _getRequirementsHandle (P2P_REQUIREMENTS),
 *                    _setRequirementsHandle
 *
 *  child_handle = 0 clears the field (sets to null). */

tpipe_handle_t TPipe_DistributionGridRoleSeed_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridRoleSeed_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGridRoleSeed_getDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRoleSeed_setDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridRoleSeed_getRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRoleSeed_setRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  Cycle 241: 17 new TPipe_* entry points for 3 simple
 *  TPipe-TraceServer data classes:
 *   - HealthTracesInfo (5)
 *   - AuthConfigEnvelope (3)
 *   - HashedPassword (9)
 *
 *  HealthTracesInfo:
 *   - 1 factory:  TPipe_HealthTracesInfo_create
 *   - 1 release:  TPipe_HealthTracesInfo_release
 *   - 2 total:    TPipe_HealthTracesInfo_getTotal, _setTotal
 *   - 2 tenants:  TPipe_HealthTracesInfo_getTenants, _setTenants
 *
 *  AuthConfigEnvelope:
 *   - 1 factory:  TPipe_AuthConfigEnvelope_create
 *   - 1 release:  TPipe_AuthConfigEnvelope_release
 *   - 2 mode:     TPipe_AuthConfigEnvelope_getMode, _setMode
 *
 *  HashedPassword:
 *   - 1 factory:    TPipe_HashedPassword_create
 *   - 1 release:    TPipe_HashedPassword_release
 *   - 2 algorithm:  TPipe_HashedPassword_getAlgorithm, _setAlgorithm
 *   - 2 salt:       TPipe_HashedPassword_getSalt, _setSalt
 *   - 2 iterations: TPipe_HashedPassword_getIterations, _setIterations
 *   - 2 hash:       TPipe_HashedPassword_getHash, _setHash */

tpipe_handle_t TPipe_HealthTracesInfo_create(graal_isolatethread_t* thread, int total, int tenants);
int TPipe_HealthTracesInfo_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthTracesInfo_getTotal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthTracesInfo_setTotal(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_HealthTracesInfo_getTenants(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthTracesInfo_setTenants(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

tpipe_handle_t TPipe_AuthConfigEnvelope_create(graal_isolatethread_t* thread, const char* mode);
int TPipe_AuthConfigEnvelope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_AuthConfigEnvelope_getMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AuthConfigEnvelope_setMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_HashedPassword_create(graal_isolatethread_t* thread, const char* algorithm, const char* salt, int iterations, const char* hash);
int TPipe_HashedPassword_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HashedPassword_getAlgorithm(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HashedPassword_setAlgorithm(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HashedPassword_getSalt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HashedPassword_setSalt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HashedPassword_getIterations(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HashedPassword_setIterations(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_HashedPassword_getHash(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HashedPassword_setHash(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 242: 17 new TPipe_* entry points for 2 TPipe-TraceServer
 *  data classes:
 *   - HealthStoreInfo (11)
 *   - TraceListEnvelope (6)
 *
 *  HealthStoreInfo:
 *   - 1 factory:  TPipe_HealthStoreInfo_create
 *   - 1 release:  TPipe_HealthStoreInfo_release
 *   - 2 type:        TPipe_HealthStoreInfo_getType, _setType
 *   - 2 directory:   TPipe_HealthStoreInfo_getDirectory, _setDirectory
 *   - 2 maxTraces:   TPipe_HealthStoreInfo_getMaxTraces, _setMaxTraces
 *   - 2 ttlMs:       TPipe_HealthStoreInfo_getTtlMs (nullable Long),
 *                    _setTtlMs
 *   - 2 perTenant:   TPipe_HealthStoreInfo_getPerTenantQuota (nullable Int),
 *                    _setPerTenantQuota
 *
 *  TraceListEnvelope:
 *   - 1 factory:    TPipe_TraceListEnvelope_create
 *   - 1 release:    TPipe_TraceListEnvelope_release
 *   - 1 itemsJson:  TPipe_TraceListEnvelope_getItemsJson (read-only)
 *   - 2 total:      TPipe_TraceListEnvelope_getTotal, _setTotal
 *   - 2 limit:      TPipe_TraceListEnvelope_getLimit, _setLimit
 *   - 2 offset:     TPipe_TraceListEnvelope_getOffset, _setOffset */

tpipe_handle_t TPipe_HealthStoreInfo_create(graal_isolatethread_t* thread, const char* type, const char* directory, int max_traces);
int TPipe_HealthStoreInfo_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthStoreInfo_getType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HealthStoreInfo_setType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HealthStoreInfo_getDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HealthStoreInfo_setDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HealthStoreInfo_getMaxTraces(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthStoreInfo_setMaxTraces(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_HealthStoreInfo_getTtlMs(graal_isolatethread_t* thread, tpipe_handle_t handle, long* out_value, int* out_has_value);
int TPipe_HealthStoreInfo_setTtlMs(graal_isolatethread_t* thread, tpipe_handle_t handle, long value, int has_value);
int TPipe_HealthStoreInfo_getPerTenantQuota(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_HealthStoreInfo_setPerTenantQuota(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

tpipe_handle_t TPipe_TraceListEnvelope_create(graal_isolatethread_t* thread, int total, int limit, int offset);
int TPipe_TraceListEnvelope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceListEnvelope_getItemsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceListEnvelope_getTotal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceListEnvelope_setTotal(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TraceListEnvelope_getLimit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceListEnvelope_setLimit(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TraceListEnvelope_getOffset(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceListEnvelope_setOffset(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 243: 14 new TPipe_HealthEnvelope_* entry points for
 *  the HealthEnvelope data class from TPipe-TraceServer.
 *
 *   - 1 factory:  TPipe_HealthEnvelope_create
 *   - 1 release:  TPipe_HealthEnvelope_release
 *   - 2 status:   TPipe_HealthEnvelope_getStatus, _setStatus
 *   - 2 uptime:   TPipe_HealthEnvelope_getUptimeMs, _setUptimeMs
 *   - 2 traces:   TPipe_HealthEnvelope_getTracesHandle (HEALTH_TRACES_INFO),
 *                TPipe_HealthEnvelope_setTracesHandle
 *   - 2 version:  TPipe_HealthEnvelope_getVersion, _setVersion
 *   - 2 store:    TPipe_HealthEnvelope_getStoreHandle (HEALTH_STORE_INFO, 0=null),
 *                TPipe_HealthEnvelope_setStoreHandle
 *   - 2 metrics:  TPipe_HealthEnvelope_getMetricsEnabled, _setMetricsEnabled
 *
 *  child_handle = 0 clears the field. For traces (non-nullable),
 *  child_handle = 0 sets the field to null which is normally not
 *  allowed; in practice, only set this when you have a valid
 *  HEALTH_TRACES_INFO handle. */

tpipe_handle_t TPipe_HealthEnvelope_create(graal_isolatethread_t* thread, const char* status, long uptime_ms, const char* version);
int TPipe_HealthEnvelope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_getStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HealthEnvelope_setStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_HealthEnvelope_getUptimeMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_setUptimeMs(graal_isolatethread_t* thread, tpipe_handle_t handle, long value);
long TPipe_HealthEnvelope_getTracesHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_setTracesHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_HealthEnvelope_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HealthEnvelope_setVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_HealthEnvelope_getStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_setStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_HealthEnvelope_getMetricsEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_setMetricsEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 244: 16 new TPipe_DistributionGridBootstrapCatalog_*
 *  entry points for the
 *  DistributionGridBootstrapCatalogConfiguration data class.
 *
 *   - 1 factory:        TPipe_DistributionGridBootstrapCatalog_create
 *   - 1 release:        TPipe_DistributionGridBootstrapCatalog_release
 *   - 2 sourceId:       _getSourceId, _setSourceId
 *   - 2 transport:      _getTransportHandle (P2P_TRANSPORT),
 *                       _setTransportHandle
 *   - 2 authBody:       _getAuthBody, _setAuthBody
 *   - 2 transportAuth:  _getTransportAuthBody, _setTransportAuthBody
 *   - 2 autoPull:       _getAutoPullOnInit, _setAutoPullOnInit
 *   - 2 categories:     _getCategoriesJson, _setCategoriesJson
 *   - 2 tags:           _getTagsJson, _setTagsJson
 *   - 2 trustDomainIds: _getTrustDomainIdsJson, _setTrustDomainIdsJson */

tpipe_handle_t TPipe_DistributionGridBootstrapCatalog_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridBootstrapCatalog_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBootstrapCatalog_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalog_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_DistributionGridBootstrapCatalog_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBootstrapCatalog_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_DistributionGridBootstrapCatalog_getAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalog_setAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalog_getTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalog_setTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalog_getAutoPullOnInit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBootstrapCatalog_setAutoPullOnInit(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_DistributionGridBootstrapCatalog_getCategoriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalog_setCategoriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalog_getTagsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalog_setTagsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DistributionGridBootstrapCatalog_getTrustDomainIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridBootstrapCatalog_setTrustDomainIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 245: 11 new TPipe_HostedRegistryConfig_* entry points
 *  for the HostedRegistryConfiguration data class.
 *
 *   - 1 factory:      TPipe_HostedRegistryConfig_create
 *   - 1 release:      TPipe_HostedRegistryConfig_release
 *   - 2 registryName: _getRegistryName, _setRegistryName
 *   - 2 transport:    _getTransportHandle (P2P_TRANSPORT),
 *                     _setTransportHandle
 *   - 2 storeMode:    _getStoreMode (String as enum name),
 *                     _setStoreMode (accepts "MEMORY" or "FILE_JSON")
 *   - 2 durablePath:  _getDurableFilePath, _setDurableFilePath
 *   - 2 policy:       _getPolicySettingsHandle
 *                     (P2P_HOSTED_REGISTRY_POLICY_SETTINGS),
 *                     _setPolicySettingsHandle */

tpipe_handle_t TPipe_HostedRegistryConfig_create(graal_isolatethread_t* thread);
int TPipe_HostedRegistryConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HostedRegistryConfig_getRegistryName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HostedRegistryConfig_setRegistryName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_HostedRegistryConfig_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HostedRegistryConfig_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_HostedRegistryConfig_getStoreMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HostedRegistryConfig_setStoreMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HostedRegistryConfig_getDurableFilePath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HostedRegistryConfig_setDurableFilePath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_HostedRegistryConfig_getPolicySettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HostedRegistryConfig_setPolicySettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  Cycle 246: 24 new TPipe_TrustedRegistrySource_* entry points
 *  for the TrustedRegistrySourceConfiguration data class.
 *
 *   - 1 factory:    TPipe_TrustedRegistrySource_create
 *   - 1 release:    TPipe_TrustedRegistrySource_release
 *   - 2 sourceId:   _getSourceId, _setSourceId
 *   - 2 transport:  _getTransportHandle (P2P_TRANSPORT),
 *                   _setTransportHandle
 *   - 2 authBody:   _getAuthBody, _setAuthBody
 *   - 2 trAuth:     _getTransportAuthBody, _setTransportAuthBody
 *   - 2 autoPull:   _getAutoPullOnRegister, _setAutoPullOnRegister
 *   - 2 inRefresh:  _getIncludeInAutoRefresh, _setIncludeInAutoRefresh
 *   - 2 textQuery:  _getTextQuery, _setTextQuery
 *   - 2 categories: _getCategoriesJson, _setCategoriesJson
 *   - 2 tags:       _getTagsJson, _setTagsJson
 *   - 2 admission:  _getAdmissionPolicyHandle
 *                   (P2P_TRUSTED_REGISTRY_ADMISSION_POLICY),
 *                   _setAdmissionPolicyHandle
 *   - 2 requireVE:  _getRequireVerificationEvidence (nullable Boolean),
 *                   _setRequireVerificationEvidence
 *   - 2 minLease:   _getMinimumRemainingLeaseMillis (nullable Long),
 *                   _setMinimumRemainingLeaseMillis */

tpipe_handle_t TPipe_TrustedRegistrySource_create(graal_isolatethread_t* thread);
int TPipe_TrustedRegistrySource_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TrustedRegistrySource_getSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TrustedRegistrySource_setSourceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_TrustedRegistrySource_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TrustedRegistrySource_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_TrustedRegistrySource_getAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TrustedRegistrySource_setAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TrustedRegistrySource_getTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TrustedRegistrySource_setTransportAuthBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TrustedRegistrySource_getAutoPullOnRegister(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TrustedRegistrySource_setAutoPullOnRegister(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TrustedRegistrySource_getIncludeInAutoRefresh(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TrustedRegistrySource_setIncludeInAutoRefresh(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_TrustedRegistrySource_getTextQuery(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TrustedRegistrySource_setTextQuery(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TrustedRegistrySource_getCategoriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TrustedRegistrySource_setCategoriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TrustedRegistrySource_getTagsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TrustedRegistrySource_setTagsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_TrustedRegistrySource_getAdmissionPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TrustedRegistrySource_setAdmissionPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_TrustedRegistrySource_getRequireVerificationEvidence(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_TrustedRegistrySource_setRequireVerificationEvidence(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_TrustedRegistrySource_getMinimumRemainingLeaseMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, long* out_value, int* out_has_value);
int TPipe_TrustedRegistrySource_setMinimumRemainingLeaseMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, long value, int has_value);

/*  Cycle 247: 22 new TPipe_DistributionGridDefaults_* entry points
 *  for the DistributionGridDefaultsConfiguration data class.
 *  (First batch — cycle 248 will cover registryMetadata,
 *  trustVerifier, bootstrapRegistries, durableStore.)
 *
 *   - 1 factory:        TPipe_DistributionGridDefaults_create
 *   - 1 release:        TPipe_DistributionGridDefaults_release
 *   - 2 p2pDescriptor:  _getP2pDescriptorHandle (P2P_DESCRIPTOR),
 *                       _setP2pDescriptorHandle
 *   - 2 p2pRequire:     _getP2pRequirementsHandle (P2P_REQUIREMENTS),
 *                       _setP2pRequirementsHandle
 *   - 2 routerSeed:     _getRouterSeedHandle (DISTRIBUTION_GRID_ROLE_SEED),
 *                       _setRouterSeedHandle
 *   - 2 workerSeed:     _getWorkerSeedHandle (DISTRIBUTION_GRID_ROLE_SEED),
 *                       _setWorkerSeedHandle
 *   - 2 routingPolicy:  _getRoutingPolicyHandle
 *                       (DISTRIBUTION_GRID_ROUTING_POLICY),
 *                       _setRoutingPolicyHandle
 *   - 2 memoryPolicy:   _getMemoryPolicyHandle
 *                       (DISTRIBUTION_GRID_MEMORY_POLICY),
 *                       _setMemoryPolicyHandle
 *   - 2 traceConfig:    _getTraceConfigHandle (TRACING_CONFIG),
 *                       _setTraceConfigHandle
 *   - 2 discoveryMode:  _getDiscoveryMode (String as enum name, nullable),
 *                       _setDiscoveryMode
 *   - 2 maxHops:        _getMaxHops (Int? nullable), _setMaxHops
 *   - 2 rpcTimeoutMs:   _getRpcTimeoutMillis (Long? nullable),
 *                       _setRpcTimeoutMillis
 *   - 2 maxSession:     _getMaxSessionDurationSeconds (Int? nullable),
 *                       _setMaxSessionDurationSeconds */

tpipe_handle_t TPipe_DistributionGridDefaults_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridDefaults_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
long TPipe_DistributionGridDefaults_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridDefaults_getP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridDefaults_getRouterSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setRouterSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridDefaults_getWorkerSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setWorkerSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridDefaults_getRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridDefaults_getMemoryPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setMemoryPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridDefaults_getTraceConfigHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setTraceConfigHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_DistributionGridDefaults_getDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_DistributionGridDefaults_setDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_DistributionGridDefaults_getMaxHops(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_DistributionGridDefaults_setMaxHops(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_DistributionGridDefaults_getRpcTimeoutMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, long* out_value, int* out_has_value);
int TPipe_DistributionGridDefaults_setRpcTimeoutMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, long value, int has_value);
int TPipe_DistributionGridDefaults_getMaxSessionDurationSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_DistributionGridDefaults_setMaxSessionDurationSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/* --- TPipe-Defaults DistributionGridDefaults (Cycle 248) ---
 *
 *  8 new TPipe_DistributionGridDefaults_* entry points for the
 *  remaining 4 fields of DistributionGridDefaultsConfiguration
 *  (second batch — covers registryMetadata, trustVerifier,
 *  bootstrapRegistries, durableStore).
 *
 *    - 2 registryMetadata:  _getRegistryMetadataHandle
 *                           (DISTRIBUTION_GRID_REGISTRY_METADATA,
 *                            nullable, returns 0L for null),
 *                           _setRegistryMetadataHandle
 *    - 2 trustVerifier:     _getTrustVerifierHandle
 *                           (DISTRIBUTION_GRID_TRUST_VERIFIER,
 *                            nullable, returns 0L for null),
 *                           _setTrustVerifierHandle
 *    - 2 bootstrapRegs:     _getBootstrapRegistriesJson
 *                           (List<DistributionGridRegistryAdvertisement>
 *                            serialized as JSON, nullable => "[]"),
 *                           _setBootstrapRegistriesJson
 *    - 2 durableStore:      _getDurableStoreHandle
 *                           (DISTRIBUTION_GRID_DURABLE_STORE,
 *                            nullable, returns 0L for null),
 *                           _setDurableStoreHandle
 *
 *  With this batch the DistributionGridDefaultsConfiguration
 *  data class is fully exposed to the C ABI.
 */
long TPipe_DistributionGridDefaults_getRegistryMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setRegistryMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
long TPipe_DistributionGridDefaults_getTrustVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setTrustVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_DistributionGridDefaults_getBootstrapRegistriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDefaults_setBootstrapRegistriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
long TPipe_DistributionGridDefaults_getDurableStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setDurableStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  Cycle 249: 2 new TPipe_MCP_* entry points for the
 *  cross-handle `error` field on McpJsonRpcResponse.
 *
 *   - 1 getter:  TPipe_MCP_getMcpJsonRpcResponseErrorHandle
 *                (returns MCP_JSON_RPC_ERROR_V2 handle, 0 if null)
 *   - 1 setter:  TPipe_MCP_setMcpJsonRpcResponseErrorHandle
 *                (child_handle=0 clears the field) */

long TPipe_MCP_getMcpJsonRpcResponseErrorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_setMcpJsonRpcResponseErrorHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  Cycle 250: 24 new TPipe_Context_* entry points for 4 Context
 *  data classes that had reserved HandleKinds but no per-field
 *  accessors: MemoryErrorResponse, ContextElementSearchResult,
 *  MemorySearchResult, MemoryIntrospectionConfig.
 *
 *   MemoryErrorResponse (5):
 *   - 1 factory:    TPipe_Context_createMemoryErrorResponse (no-arg)
 *   - 1 release:    TPipe_Context_releaseMemoryErrorResponse
 *   - 2 errorType:  _getErrorType (String as enum name), _setErrorType
 *   - 2 message:    _getMessage (String), _setMessage
 *
 *   ContextElementSearchResult (5):
 *   - 1 factory:    TPipe_Context_createContextElementSearchResult (element)
 *   - 1 release:    TPipe_Context_releaseContextElementSearchResult
 *   - 2 element:    _getElement (String), _setElement
 *   - 2 extraction: _getExtraction (String), _setExtraction
 *
 *   MemorySearchResult (5):
 *   - 1 factory:    TPipe_Context_createMemorySearchResult (no-arg)
 *   - 1 release:    TPipe_Context_releaseMemorySearchResult
 *   - 2 lorebook:   _getLorebookMatchesJson, _setLorebookMatchesJson
 *   - 2 element:    _getElementMatchesJson, _setElementMatchesJson
 *
 *   MemoryIntrospectionConfig (9):
 *   - 1 factory:          TPipe_Context_createMemoryIntrospectionConfig (no-arg)
 *   - 1 release:          TPipe_Context_releaseMemoryIntrospectionConfig
 *   - 2 allowedPageKeys:  _getAllowedPageKeysJson, _setAllowedPageKeysJson
 *   - 2 allowPageCreation: _getAllowPageCreation, _setAllowPageCreation (int)
 *   - 2 allowRead:        _getAllowRead, _setAllowRead (int)
 *   - 2 allowWrite:       _getAllowWrite, _setAllowWrite (int) */

/* --- MemoryErrorResponse --- */
tpipe_handle_t TPipe_Context_createMemoryErrorResponse(graal_isolatethread_t* thread);
int TPipe_Context_releaseMemoryErrorResponse(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_memoryErrorResponseGetErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_memoryErrorResponseSetErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Context_memoryErrorResponseGetMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_memoryErrorResponseSetMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* --- ContextElementSearchResult --- */
tpipe_handle_t TPipe_Context_createContextElementSearchResult(graal_isolatethread_t* thread, const char* element);
int TPipe_Context_releaseContextElementSearchResult(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_contextElementSearchResultGetElement(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_contextElementSearchResultSetElement(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Context_contextElementSearchResultGetExtraction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_contextElementSearchResultSetExtraction(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* --- MemorySearchResult --- */
tpipe_handle_t TPipe_Context_createMemorySearchResult(graal_isolatethread_t* thread);
int TPipe_Context_releaseMemorySearchResult(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_memorySearchResultGetLorebookMatchesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_memorySearchResultSetLorebookMatchesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Context_memorySearchResultGetElementMatchesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_memorySearchResultSetElementMatchesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* --- MemoryIntrospectionConfig --- */
tpipe_handle_t TPipe_Context_createMemoryIntrospectionConfig(graal_isolatethread_t* thread);
int TPipe_Context_releaseMemoryIntrospectionConfig(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_memoryIntrospectionConfigGetAllowedPageKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Context_memoryIntrospectionConfigSetAllowedPageKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Context_memoryIntrospectionConfigGetAllowPageCreation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_memoryIntrospectionConfigSetAllowPageCreation(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Context_memoryIntrospectionConfigGetAllowRead(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_memoryIntrospectionConfigSetAllowRead(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Context_memoryIntrospectionConfigGetAllowWrite(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_memoryIntrospectionConfigSetAllowWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  Cycle 252: 11 new TPipe_TraceNode* entry points for the
 *  com.TTT.Debug.TraceNode data class. Completes the Debug
 *  package audit (TraceConfig, FailureAnalysis, TraceEvent,
 *  TracePayload were already covered in earlier cycles).
 *
 *   - 1 factory:    TPipe_TraceNode_create
 *   - 1 release:    TPipe_TraceNode_release
 *   - 2 nodeId:     _getNodeId, _setNodeId (String)
 *   - 2 pipeName:   _getPipeName, _setPipeName (String)
 *   - 2 eventIds:   _getEventIdsJson, _setEventIdsJson (List<String> as JSON)
 *   - 2 status:     _getStatus (String as enum name), _setStatus */

tpipe_handle_t TPipe_TraceNode_create(graal_isolatethread_t* thread, const char* nodeId, const char* pipeName, const char* status);
int TPipe_TraceNode_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceNode_getNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceNode_setNodeId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TraceNode_getPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceNode_setPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TraceNode_getEventIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceNode_setEventIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TraceNode_getStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceNode_setStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 254: 8 new TPipe_BedrockPipe_* entry points for the
 *  deferred BedrockPipe public methods. This completes the
 *  BedrockPipe public-method surface for the deferred items
 *  (tools, toolChoice, requestMetadata, promptVariables)
 *  documented in cycle 253.
 *
 *  - 3 requestMetadata:  TPipe_BedrockPipe_getRequestMetadataJson (Map<String,String> as JSON, "{}" if empty),
 *                        TPipe_BedrockPipe_setRequestMetadataJson,
 *                        TPipe_BedrockPipe_clearRequestMetadata
 *  - 3 promptVariables:  TPipe_BedrockPipe_getPromptVariablesJson (Map<String,String>? as JSON, "null" when null),
 *                        TPipe_BedrockPipe_setPromptVariablesJson,
 *                        TPipe_BedrockPipe_clearPromptVariables
 *  - 1 tools:            TPipe_BedrockPipe_setToolsJson (List<JsonObject> as JSON)
 *  - 1 toolChoice:       TPipe_BedrockPipe_setToolChoice (String)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPE
 *  feature is disabled. */

int TPipe_BedrockPipe_getRequestMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setRequestMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_clearRequestMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_getPromptVariablesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setPromptVariablesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_clearPromptVariables(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_setToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_setToolChoice(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 255: 9 new TPipe_MCP_* entry points for the
 *  com.TTT.MCP.Models.ConversionResult data class. This
 *  completes the McpModels deep audit by adding the last
 *  deferred McpModel data class (ConversionResult, 4 fields:
 *  success, pcpContext, errors, warnings).
 *
 *  - 1 factory:     TPipe_MCP_createMcpConversionResult (takes int success, 0/1)
 *  - 1 release:     TPipe_MCP_releaseMcpConversionResult
 *  - 2 success:     TPipe_MCP_mcpConversionResultGetSuccess (int 0/1),
 *                   TPipe_MCP_mcpConversionResultSetSuccess (int value 0/1)
 *  - 2 pcpContext:  TPipe_MCP_mcpConversionResultGetPcpContextJson (PcpContext? as JSON,
 *                   "null" when null),
 *                   TPipe_MCP_mcpConversionResultSetPcpContextJson (nullable: has_value flag)
 *  - 2 errors:      TPipe_MCP_mcpConversionResultGetErrorsJson (List<String> as JSON),
 *                   TPipe_MCP_mcpConversionResultSetErrorsJson
 *  - 2 warnings:    TPipe_MCP_mcpConversionResultGetWarningsJson (List<String> as JSON),
 *                   TPipe_MCP_mcpConversionResultSetWarningsJson
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on type error,
 *  -7 when PIPE feature is disabled. */

tpipe_handle_t TPipe_MCP_createMcpConversionResult(graal_isolatethread_t* thread, int success);
int TPipe_MCP_releaseMcpConversionResult(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_mcpConversionResultGetSuccess(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_mcpConversionResultSetSuccess(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_MCP_mcpConversionResultGetPcpContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_mcpConversionResultSetPcpContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_MCP_mcpConversionResultGetErrorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_mcpConversionResultSetErrorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_mcpConversionResultGetWarningsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_mcpConversionResultSetWarningsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  McpTool icons/annotations cross-handle fields. 4 new exports.
 *  The 2 deferred cross-handle fields on McpTool (icons:
 *  List<McpIcon>? and annotations: McpAnnotations?) are now
 *  addressable from the C ABI as handle pairs. The icons
 *  cross-handle exposes the first McpIcon in the list (the
 *  C side already has per-field access to McpIcon from cycle
 *  230). For full multi-icon support, C clients can serialize
 *  the list via the existing getMcpToolIconsJson pattern from
 *  cycle 230.
 *
 *  - 1 icons getter:   TPipe_MCP_getMcpToolIconsHandle (returns long, 0 if null/empty)
 *  - 1 icons setter:   TPipe_MCP_setMcpToolIconsHandle (parent_handle, child_handle; 0 clears)
 *  - 1 annot getter:   TPipe_MCP_getMcpToolAnnotationsHandle (returns long, 0 if null)
 *  - 1 annot setter:   TPipe_MCP_setMcpToolAnnotationsHandle (parent_handle, child_handle; 0 clears)
 *
 *  Returns 0 on success, -2 on invalid handle, -3 on null parent
 *  argument, -6 on allocation failure, -7 when PIPE feature is
 *  disabled. */

tpipe_handle_t TPipe_MCP_getMcpToolIconsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_setMcpToolIconsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_MCP_getMcpToolAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_setMcpToolAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  McpResource/McpPrompt deeper coverage. 12 new exports.
 *  Cycle 225 added getters, release, create, and per-field
 *  accessors for McpResource and McpPrompt. Cycle 257 completes
 *  the per-field surface by adding the deferred setters
 *  (uri/name/description/mimeType on McpResource, name/description
 *  on McpPrompt) and the cross-handle fields
 *  (annotations on both, arguments on McpPrompt). This makes the
 *  McpResource and McpPrompt C ABI fully symmetric with the
 *  Kotlin surface from cycle 225.
 *
 *  McpResource (6):
 *   - 2 uri:           TPipe_MCP_setMcpResourceUri (String)
 *   - 2 name:          TPipe_MCP_setMcpResourceName (String)
 *   - 2 description:   TPipe_MCP_setMcpResourceDescription (String, nullable)
 *   - 2 mimeType:      TPipe_MCP_setMcpResourceMimeType (String, nullable)
 *   - 2 annotations:   TPipe_MCP_getMcpResourceAnnotationsHandle (returns long, 0 if null)
 *                      TPipe_MCP_setMcpResourceAnnotationsHandle (parent, child; 0 clears)
 *
 *  McpPrompt (6):
 *   - 2 name:          TPipe_MCP_setMcpPromptName (String)
 *   - 2 description:   TPipe_MCP_setMcpPromptDescription (String, nullable)
 *   - 2 arguments:     TPipe_MCP_getMcpPromptArgumentsHandle (returns long, 0 if null/empty)
 *                      TPipe_MCP_setMcpPromptArgumentsHandle (parent, child; 0 clears)
 *   - 2 annotations:   TPipe_MCP_getMcpPromptAnnotationsHandle (returns long, 0 if null)
 *                      TPipe_MCP_setMcpPromptAnnotationsHandle (parent, child; 0 clears)
 *
 *  Returns 0 on success, -2 on invalid handle, -3 on null parent
 *  argument, -6 on allocation failure, -7 when PIPE feature is
 *  disabled. */

int TPipe_MCP_setMcpResourceUri(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpResourceName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpResourceDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_MCP_setMcpResourceMimeType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
tpipe_handle_t TPipe_MCP_getMcpResourceAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_setMcpResourceAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

int TPipe_MCP_setMcpPromptName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpPromptDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
tpipe_handle_t TPipe_MCP_getMcpPromptArgumentsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_setMcpPromptArgumentsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_MCP_getMcpPromptAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_setMcpPromptAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  Cycle 258: 6 new TPipe_BedrockCallMetadata_* entry points:
 *  the 5 simple setters for BedrockCallMetadata's 5 simple
 *  nullable fields (latencyMs, cacheReadInputTokens,
 *  cacheWriteInputTokens, stopReason, serviceTier), plus a
 *  factory TPipe_BedrockCallMetadata_create that the C side
 *  can use to construct a BedrockCallMetadata for setter
 *  tests. The factory was added because, before this cycle,
 *  the only way to obtain a BedrockCallMetadata handle was
 *  via TPipe_BedrockPipe_getLastCallMetadataHandle, which is
 *  null by default.
 *
 *  BedrockCallMetadata's fields are all `val` (immutable);
 *  the setters use reflection to write through the val
 *  barrier (same pattern as cycles 198, 203, 229, 236, 240-248).
 *
 *  - 3 nullable Long setters take (thread, handle, long value, int has_value)
 *  - 1 nullable String setter takes (thread, handle, const char* value, int has_value)
 *  - 1 nullable enum ordinal setter takes (thread, handle, int value, int has_value)
 *  - The factory takes (thread) and returns a tpipe_handle_t.
 *
 *  Returns: 0 on success, -2 on invalid handle, -5 on
 *  out-of-range enum ordinal, -7 when PIPE feature is disabled. */

tpipe_handle_t TPipe_BedrockCallMetadata_create(graal_isolatethread_t* thread);
int TPipe_BedrockCallMetadata_setLatencyMs(graal_isolatethread_t* thread, tpipe_handle_t handle, long value, int has_value);
int TPipe_BedrockCallMetadata_setCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, long value, int has_value);
int TPipe_BedrockCallMetadata_setCacheWriteInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, long value, int has_value);
int TPipe_BedrockCallMetadata_setStopReasonJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockCallMetadata_setServiceTierOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/*  McpResourceTemplate/McpPromptArgument per-field surface completion. 9 new exports.
 *  Cycle 232 added getters, release, create, and per-field
 *  accessors for McpResourceTemplate and McpPromptArgument. Cycle 259
 *  completes the per-field surface by adding the deferred setters
 *  (uriTemplate/name/description/mimeType on McpResourceTemplate,
 *  name/description/required on McpPromptArgument) and the
 *  cross-handle field (annotations on McpResourceTemplate). This
 *  makes the McpResourceTemplate and McpPromptArgument C ABI fully
 *  symmetric with the Kotlin surface from cycle 232.
 *
 *  McpResourceTemplate (6):
 *   - 1 uriTemplate:    TPipe_MCP_setMcpResourceTemplateUriTemplate (String)
 *   - 1 name:           TPipe_MCP_setMcpResourceTemplateName (String)
 *   - 1 description:    TPipe_MCP_setMcpResourceTemplateDescription (String, nullable)
 *   - 1 mimeType:       TPipe_MCP_setMcpResourceTemplateMimeType (String, nullable)
 *   - 1 annotations:    TPipe_MCP_getMcpResourceTemplateAnnotationsHandle (returns long, 0 if null)
 *                       TPipe_MCP_setMcpResourceTemplateAnnotationsHandle (parent, child; 0 clears)
 *
 *  McpPromptArgument (3):
 *   - 1 name:           TPipe_MCP_setMcpPromptArgumentName (String)
 *   - 1 description:    TPipe_MCP_setMcpPromptArgumentDescription (String, nullable)
 *   - 1 required:       TPipe_MCP_setMcpPromptArgumentRequired (int)
 *
 *  Returns 0 on success, -2 on invalid handle, -3 on null parent
 *  argument, -6 on allocation failure, -7 when PIPE feature is
 *  disabled. */

int TPipe_MCP_setMcpResourceTemplateUriTemplate(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpResourceTemplateName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpResourceTemplateDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_MCP_setMcpResourceTemplateMimeType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
tpipe_handle_t TPipe_MCP_getMcpResourceTemplateAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_setMcpResourceTemplateAnnotationsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

int TPipe_MCP_setMcpPromptArgumentName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpPromptArgumentDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_MCP_setMcpPromptArgumentRequired(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/*  McpRequest list field JSON accessors. 8 new exports.
 *  Cycle 231 added the per-field count getters
 *  (TPipe_MCP_getMcpRequestToolsCount etc.) and the lifecycle
 *  entry points for McpRequest, but deferred the JSON
 *  accessors for the 4 list fields (tools, resources,
 *  resourceTemplates, prompts) because the per-field getter
 *  is just a count while the JSON accessor is the actual
 *  list payload. Cycle 260 closes the per-field surface by
 *  adding the 4 get/set pairs.
 *
 *   - 2 tools:             TPipe_MCP_getMcpRequestToolsJson,
 *                          TPipe_MCP_setMcpRequestToolsJson
 *   - 2 resources:         TPipe_MCP_getMcpRequestResourcesJson,
 *                          TPipe_MCP_setMcpRequestResourcesJson
 *   - 2 resourceTemplates: TPipe_MCP_getMcpRequestResourceTemplatesJson,
 *                          TPipe_MCP_setMcpRequestResourceTemplatesJson
 *   - 2 prompts:           TPipe_MCP_getMcpRequestPromptsJson,
 *                          TPipe_MCP_setMcpRequestPromptsJson
 *
 *  Each list is a JSON-serialized array of the underlying
 *  Kotlin type (McpTool, McpResource, McpResourceTemplate,
 *  McpPrompt). The getters use the standard
 *  (buffer, buffer_size) roundtrip; the setters take a UTF-8
 *  NUL-terminated JSON string and replace the list wholesale.
 *
 *  Returns 0 on success, -2 on invalid handle, -4 on buffer
 *  too small (getter), -5 on invalid JSON (setter), -7 when
 *  the PIPE feature is disabled. */

int TPipe_MCP_getMcpRequestToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setMcpRequestToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_getMcpRequestResourcesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setMcpRequestResourcesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_getMcpRequestResourceTemplatesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setMcpRequestResourceTemplatesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_getMcpRequestPromptsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setMcpRequestPromptsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  McpIcon/McpAnnotations per-field surface completion. 6 new exports.
 *  Cycle 230 added the factory/release entries for both
 *  types and the 2 getters for McpIcon (src, type). Cycle
 *  230 also added 2 getters for McpAnnotations
 *  (audience JSON, priority as nullable Double). Cycle 261
 *  closes the per-field surface by adding the deferred
 *  setters and (for McpAnnotations) the dual getter/setter
 *  pair that was only the getter before.
 *
 *  McpIcon (2):
 *   - 1 src setter:    TPipe_MCP_setMcpIconSrc (String)
 *   - 1 type setter:   TPipe_MCP_setMcpIconType (String, nullable: has_value flag)
 *
 *  McpAnnotations (4 — 2 getters + 2 setters, but
 *  both getters already existed in cycle 230; cycle 261
 *  re-exports them in this header for ABI surface
 *  documentation purposes and adds the 2 setters):
 *   - 1 audience:      TPipe_MCP_getMcpAnnotationsAudienceJson
 *                      (List<String>? as JSON, "null" when null),
 *                      TPipe_MCP_setMcpAnnotationsAudienceJson
 *   - 1 priority:      TPipe_MCP_getMcpAnnotationsPriority
 *                      (Double? as out_value/out_has_value),
 *                      TPipe_MCP_setMcpAnnotationsPriority
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on
 *  invalid JSON, -7 when PIPE feature is disabled. */

int TPipe_MCP_setMcpIconSrc(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpIconType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_MCP_getMcpAnnotationsAudienceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setMcpAnnotationsAudienceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_MCP_getMcpAnnotationsPriority(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_MCP_setMcpAnnotationsPriority(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);

/*  JsonRpcErrorCode constants. 7 new exports.
 *  Cycle 262 exposes the 7 integer constants from
 *  com.TTT.MCP.Models.JsonRpcErrorCode as plain
 *  thread-only accessors. No handle is required —
 *  these are static `const val` on the Kotlin
 *  singleton and are read via reflection.
 *
 *   - TPipe_MCP_getJsonRpcErrorCodeParseError       (-32700)
 *   - TPipe_MCP_getJsonRpcErrorCodeInvalidRequest   (-32600)
 *   - TPipe_MCP_getJsonRpcErrorCodeMethodNotFound   (-32601)
 *   - TPipe_MCP_getJsonRpcErrorCodeInvalidParams    (-32602)
 *   - TPipe_MCP_getJsonRpcErrorCodeInternalError    (-32603)
 *   - TPipe_MCP_getJsonRpcErrorCodeServerErrorMin   (-32099)
 *   - TPipe_MCP_getJsonRpcErrorCodeServerErrorMax   (-32000)
 *
 *  Returns the integer constant on success, -7 when
 *  PIPE feature is disabled. Note: SERVER_ERROR_MIN
 *  (-32099) < SERVER_ERROR_MAX (-32000), the
 *  range forms the valid implementation-defined
 *  server-error space in JSON-RPC 2.0. */

int TPipe_MCP_getJsonRpcErrorCodeParseError(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeInvalidRequest(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeMethodNotFound(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeInvalidParams(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeInternalError(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeServerErrorMin(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeServerErrorMax(graal_isolatethread_t* thread);

/*  BedrockCallMetadata list-field JSON accessors. 6 new exports.
 *  Cycle 227 added count getters for the 3 list fields of
 *  BedrockCallMetadata (toolUse, citations, guardAssessments);
 *  cycle 263 closes the per-field surface by adding JSON
 *  read/write accessors so the C side can both inspect and
 *  replace the contents.
 *
 *  - 2 toolUse:           TPipe_BedrockCallMetadata_getToolUseJson,
 *                         TPipe_BedrockCallMetadata_setToolUseJson
 *  - 2 citations:         TPipe_BedrockCallMetadata_getCitationsJson,
 *                         TPipe_BedrockCallMetadata_setCitationsJson
 *  - 2 guardAssessments:  TPipe_BedrockCallMetadata_getGuardAssessmentsJson,
 *                         TPipe_BedrockCallMetadata_setGuardAssessmentsJson
 *
 *  The element types are AWS SDK types (ToolUseBlock, Citation,
 *  GuardrailAssessment) that are NOT registered for AOT
 *  serialization. The bridge reads/writes them via the Any?
 *  serializer (which falls back to `toString()` when the
 *  concrete type is not registered), so real roundtrips of
 *  non-empty lists may require reachability-metadata updates
 *  to a future cycle.
 *
 *  The getter dumps a NUL-terminated JSON string into buffer;
 *  the setter accepts a NUL-terminated JSON string and
 *  replaces the list wholesale.
 *
 *  Returns 0 on success, -2 on invalid handle, -4 on buffer
 *  too small (getter), -5 on invalid JSON (setter), -7 when
 *  the PIPE feature is disabled. */

int TPipe_BedrockCallMetadata_getToolUseJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_setToolUseJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockCallMetadata_getCitationsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_setCitationsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockCallMetadata_getGuardAssessmentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_setGuardAssessmentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  JsonRpcBatchRequest / JsonRpcBatchResponse. 8 new exports.
 *  Cycle 264 completes the McpModels JSON-RPC batch
 *  surface by adding factory + release + JSON accessors
 *  for the 2 list-wrapper data classes that batch the
 *  individual JsonRpcRequest / JsonRpcResponse types:
 *
 *  JsonRpcBatchRequest (4):
 *   - 1 factory:     TPipe_MCP_createJsonRpcBatchRequest (no-arg)
 *   - 1 release:     TPipe_MCP_releaseJsonRpcBatchRequest
 *   - 1 requests:    TPipe_MCP_getJsonRpcBatchRequestRequestsJson
 *                    (List<JsonRpcRequest> as JSON),
 *                    TPipe_MCP_setJsonRpcBatchRequestRequestsJson
 *
 *  JsonRpcBatchResponse (4):
 *   - 1 factory:     TPipe_MCP_createJsonRpcBatchResponse (no-arg)
 *   - 1 release:     TPipe_MCP_releaseJsonRpcBatchResponse
 *   - 1 responses:   TPipe_MCP_getJsonRpcBatchResponseResponsesJson
 *                    (List<JsonRpcResponse> as JSON),
 *                    TPipe_MCP_setJsonRpcBatchResponseResponsesJson
 *
 *  Both types are simple `data class ListWrapper(val list: List<T>)`
 *  shapes with a single field each. The factory returns
 *  a non-zero handle with the field initialized to
 *  `emptyList()`. The getter dumps a NUL-terminated JSON
 *  string into the caller-provided buffer; the setter
 *  accepts a NUL-terminated JSON string and replaces the
 *  list wholesale.
 *
 *  The element types (JsonRpcRequest, JsonRpcResponse)
 *  ARE registered for AOT serialization (via the
 *  kotlinx-serialization @Serializable annotation
 *  picked up by the existing Util.serialize /
 *  deserialize helpers), so real roundtrips of non-empty
 *  lists work without any reachability-metadata updates.
 *
 *  Returns 0 on success, -2 on invalid handle, -4 on
 *  buffer too small (getter), -5 on invalid JSON
 *  (setter), -7 when the PIPE feature is disabled. The
 *  _create functions return a non-zero handle on success
 *  or 0 on failure. */

tpipe_handle_t TPipe_MCP_createJsonRpcBatchRequest(graal_isolatethread_t* thread);
int TPipe_MCP_releaseJsonRpcBatchRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getJsonRpcBatchRequestRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setJsonRpcBatchRequestRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_MCP_createJsonRpcBatchResponse(graal_isolatethread_t* thread);
int TPipe_MCP_releaseJsonRpcBatchResponse(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getJsonRpcBatchResponseResponsesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setJsonRpcBatchResponseResponsesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* ------------------------------------------------------------------ *
 *  Cycle 265 — JunctionBinding factory + release + junction-level alias *
 * ------------------------------------------------------------------ *
 *  Completes the C-ABI surface for JunctionBinding. Until cycle 265,  *
 *  the JunctionBinding handle was reachable only via cross-handle     *
 *  setters and getters (added in cycles 229 and 236), but there was   *
 *  no way for the C side to create or release a JunctionBinding.      *
 *                                                                     *
 *  3 new entry points:                                                *
 *    - 1 factory:    TPipe_JunctionBinding_create (no-arg)            *
 *    - 1 release:    TPipe_JunctionBinding_release (handle)           *
 *    - 1 junction-level: TPipe_Junction_setBindingRelease (alias)     *
 *                                                                     *
 *  Returns 0 on success, -2 on invalid handle, -7 when the            *
 *  PIPELINE feature is disabled. The _create function returns a       *
 *  non-zero handle on success or 0 on failure. The junction-level      *
 *  alias exists for backward compat with the cycle 229 test code      *
 *  that calls TPipe_Junction_setBindingRelease. */

tpipe_handle_t TPipe_JunctionBinding_create(graal_isolatethread_t* thread);
int TPipe_JunctionBinding_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_setBindingRelease(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* ------------------------------------------------------------------ *
 *  Cycle 267 — P2P_INTERFACE HandleKind + factory + release           *
 * ------------------------------------------------------------------ *
 *  Completes the P2P_INTERFACE HandleKind that was deferred from     *
 *  cycle 236. Until cycle 267, the JunctionBinding.component        *
 *  cross-handle setter (added in cycle 236) could not be fully       *
 *  tested because P2PInterface was an interface with no dedicated    *
 *  HandleKind. The cycle 267 commit adds:                            *
 *                                                                     *
 *    - 1 HandleKind:    P2P_INTERFACE                                *
 *    - 1 factory:       TPipe_P2PInterface_create (no-arg)           *
 *    - 1 release:       TPipe_P2PInterface_release (handle)          *
 *                                                                     *
 *  The factory creates a minimal P2PInterfaceImpl instance — a      *
 *  no-op implementation of the P2PInterface interface. All 20+      *
 *  default methods on P2PInterface are no-ops or return null, so    *
 *  this class needs no overrides.                                    *
 *                                                                     *
 *  With the factory in place, the JunctionBinding.component         *
 *  cross-handle setter can be tested with a real P2PInterface       *
 *  handle (return code 0 on success, 0L on clear), plus the         *
 *  failure path with an invalid handle (returns -2).                 *
 *                                                                     *
 *  Returns 0 on success, -2 on invalid handle, -7 when the          *
 *  PIPELINE feature is disabled. The _create function returns a     *
 *  non-zero handle on success or 0 on failure. */

tpipe_handle_t TPipe_P2PInterface_create(graal_isolatethread_t* thread);
int TPipe_P2PInterface_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* ------------------------------------------------------------------ *
 *  Cycle 268: Pipeline data class factories + per-field accessors.   *
 *                                                                     *
 *  12 new HandleKinds + 64 new TPipe_* entry points:                *
 *    - PARTICIPANT_OPINION:        16 (factory, release, 7 string  *
 *      get/set pairs, 1 int get/set, 1 double get/set)               *
 *    - VOTING_RESULT:              12 (factory, release, 5          *
 *      get/set pairs including JSON list)                            *
 *    - MODERATOR_DIRECTIVE:        12 (factory, release, 4 string  *
 *      get/set pairs, 1 bool get/set, 1 JSON list)                  *
 *    - DISCUSSION_DECISION:        18 (factory, release, 3 string  *
 *      get/set pairs, 1 bool get/set, 1 int get/set, 1 ordinal      *
 *      get/set, 2 JSON list)                                         *
 *                                                                     *
 *  All follow the standard ABI pattern: factories use                *
 *  Class.forName().getDeclaredConstructor().newInstance(), and      *
 *  per-field accessors use Class.getDeclaredField() with             *
 *  setAccessible. The data class instances are detachable — the     *
 *  caller can populate them off-tree, then assign them to their     *
 *  parent (e.g. via JSON list setters on DiscussionState).          *
 *                                                                     *
 *  Returns 0 on success, -2 on invalid handle, -3 on null handle,   *
 *  -5 on out-of-range or malformed JSON, -7 when PIPELINE feature   *
 *  is disabled. _create functions return 0 on failure.               */

/* PARTICIPANT_OPINION (16 exports) */
tpipe_handle_t TPipe_ParticipantOpinion_create(graal_isolatethread_t* thread);
int TPipe_ParticipantOpinion_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ParticipantOpinion_getParticipantName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ParticipantOpinion_setParticipantName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ParticipantOpinion_getOpinion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ParticipantOpinion_setOpinion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ParticipantOpinion_getVote(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ParticipantOpinion_setVote(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ParticipantOpinion_getReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ParticipantOpinion_setReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ParticipantOpinion_getRawOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ParticipantOpinion_setRawOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ParticipantOpinion_getRoundNumber(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ParticipantOpinion_setRoundNumber(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
double TPipe_ParticipantOpinion_getConfidence(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ParticipantOpinion_setConfidence(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);

/* VOTING_RESULT (12 exports) */
tpipe_handle_t TPipe_VotingResult_create(graal_isolatethread_t* thread);
int TPipe_VotingResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_VotingResult_getOption(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_VotingResult_setOption(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
double TPipe_VotingResult_getWeight(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_VotingResult_setWeight(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
double TPipe_VotingResult_getPercentage(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_VotingResult_setPercentage(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_VotingResult_isThresholdMet(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_VotingResult_setThresholdMet(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_VotingResult_getSupportersJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_VotingResult_setSupportersJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* MODERATOR_DIRECTIVE (12 exports) */
tpipe_handle_t TPipe_ModeratorDirective_create(graal_isolatethread_t* thread);
int TPipe_ModeratorDirective_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ModeratorDirective_getFinalDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ModeratorDirective_setFinalDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ModeratorDirective_getNextRoundPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ModeratorDirective_setNextRoundPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ModeratorDirective_getNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ModeratorDirective_setNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ModeratorDirective_isContinueDiscussion(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ModeratorDirective_setContinueDiscussion(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_ModeratorDirective_getSelectedParticipantsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ModeratorDirective_setSelectedParticipantsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* DISCUSSION_DECISION (18 exports) */
tpipe_handle_t TPipe_DiscussionDecision_create(graal_isolatethread_t* thread);
int TPipe_DiscussionDecision_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DiscussionDecision_getTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DiscussionDecision_setTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DiscussionDecision_getDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DiscussionDecision_setDecision(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DiscussionDecision_getModeratorNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DiscussionDecision_setModeratorNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DiscussionDecision_isConsensusReached(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DiscussionDecision_setConsensusReached(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_DiscussionDecision_getRoundsExecuted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DiscussionDecision_setRoundsExecuted(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_DiscussionDecision_getStrategyOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DiscussionDecision_setStrategyOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_DiscussionDecision_getParticipantOpinionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DiscussionDecision_setParticipantOpinionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_DiscussionDecision_getVoteResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DiscussionDecision_setVoteResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* ------------------------------------------------------------------ *
 *  Cycle 269: Pipeline workflow + path data class factories.        *
 *                                                                     *
 *  7 new HandleKinds + 75 new TPipe_* entry points:                 *
 *    - JUNCTION_WORKFLOW_PHASE_RESULT: factory, release, 22 per-field *
 *    - JUNCTION_WORKFLOW_OUTCOME:  factory, release, 14 per-field     *
 *    - PATH_DESCRIPTION_DATA:      factory, release, 16 per-field     *
 *    - PATH_DESCRIPTION_LIST:      factory, release, 2 list get/set   *
 *    - PATH_REQUEST:               factory, release, 6 per-field      *
 *    - MEMORY_ACTION_RESULT:       factory, release, 12 per-field     *
 *    - FAILURE_ANALYSIS:           factory, release, 14 per-field     *
 *                                                                     *
 *  All follow the same pattern as cycle 268 (factory uses            *
 *  Class.forName + getDeclaredConstructor + newInstance, per-field  *
 *  uses getDeclaredField + setAccessible). Nullable string fields    *
 *  use "null" as the C-side sentinel for null (the Java side         *
 *  converts to/from null on read/write).                              */

/* JUNCTION_WORKFLOW_PHASE_RESULT (22 exports) */
tpipe_handle_t TPipe_JunctionWorkflowPhaseResult_create(graal_isolatethread_t* thread);
int TPipe_JunctionWorkflowPhaseResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowPhaseResult_getParticipantName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowPhaseResult_setParticipantName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowPhaseResult_getText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowPhaseResult_setText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowPhaseResult_getInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowPhaseResult_setInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowPhaseResult_getNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowPhaseResult_setNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowPhaseResult_getRawOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowPhaseResult_setRawOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowPhaseResult_getCycleNumber(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowPhaseResult_setCycleNumber(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_JunctionWorkflowPhaseResult_isPassed(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowPhaseResult_setPassed(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_JunctionWorkflowPhaseResult_isRepeatRequested(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowPhaseResult_setRepeatRequested(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_JunctionWorkflowPhaseResult_isTerminateRequested(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowPhaseResult_setTerminateRequested(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_JunctionWorkflowPhaseResult_getPhaseOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowPhaseResult_setPhaseOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/* JUNCTION_WORKFLOW_OUTCOME (14 exports) */
tpipe_handle_t TPipe_JunctionWorkflowOutcome_create(graal_isolatethread_t* thread);
int TPipe_JunctionWorkflowOutcome_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowOutcome_getTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowOutcome_setTopic(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowOutcome_getFinalText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowOutcome_setFinalText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowOutcome_getNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowOutcome_setNotes(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowOutcome_getCyclesExecuted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowOutcome_setCyclesExecuted(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_JunctionWorkflowOutcome_isCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowOutcome_setCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_JunctionWorkflowOutcome_isHandoffOnly(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowOutcome_setHandoffOnly(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_JunctionWorkflowOutcome_getRecipeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionWorkflowOutcome_setRecipeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowOutcome_setDiscussionDecisionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JunctionWorkflowOutcome_getPhaseResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JunctionWorkflowOutcome_setPhaseResultsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* PATH_DESCRIPTION_DATA (16 exports) */
tpipe_handle_t TPipe_PathDescriptionData_create(graal_isolatethread_t* thread);
int TPipe_PathDescriptionData_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathDescriptionData_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathDescriptionData_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathDescriptionData_getDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathDescriptionData_setDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathDescriptionData_getInputSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathDescriptionData_setInputSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathDescriptionData_getAgentTypeName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathDescriptionData_setAgentTypeName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathDescriptionData_isHasInternalAgent(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathDescriptionData_setHasInternalAgent(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PathDescriptionData_isHasExecutionFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathDescriptionData_setHasExecutionFunction(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PathDescriptionData_isRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathDescriptionData_setRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/* PATH_DESCRIPTION_LIST (4 exports) */
tpipe_handle_t TPipe_PathDescriptionList_create(graal_isolatethread_t* thread);
int TPipe_PathDescriptionList_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathDescriptionList_getPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathDescriptionList_setPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* PATH_REQUEST (8 exports) */
tpipe_handle_t TPipe_PathRequest_create(graal_isolatethread_t* thread);
int TPipe_PathRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathRequest_getPathName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathRequest_setPathName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathRequest_getPathSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathRequest_setPathSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathRequest_getPathSelectionRationale(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathRequest_setPathSelectionRationale(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* MEMORY_ACTION_RESULT (12 exports) */
tpipe_handle_t TPipe_MemoryActionResult_create(graal_isolatethread_t* thread);
int TPipe_MemoryActionResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryActionResult_getMemoryModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryActionResult_setMemoryModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_MemoryActionResult_getMemoryStrategyOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryActionResult_setMemoryStrategyOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_MemoryActionResult_isLoreBookActive(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryActionResult_setLoreBookActive(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_MemoryActionResult_isSummaryActive(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryActionResult_setSummaryActive(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
double TPipe_MemoryActionResult_getCompactionPercent(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryActionResult_setCompactionPercent(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_MemoryActionResult_getBudgetSettingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/* FAILURE_ANALYSIS (14 exports) */
tpipe_handle_t TPipe_FailureAnalysis_create(graal_isolatethread_t* thread);
int TPipe_FailureAnalysis_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_FailureAnalysis_getLastSuccessfulPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_FailureAnalysis_setLastSuccessfulPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_FailureAnalysis_getFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_FailureAnalysis_setFailureReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_FailureAnalysis_getSuggestedFixesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_FailureAnalysis_setSuggestedFixesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_FailureAnalysis_getExecutionPathJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_FailureAnalysis_setExecutionPathJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_FailureAnalysis_getFailurePointJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_FailureAnalysis_getContextAtFailureJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/* ------------------------------------------------------------------ *
 *  Cycle 270: PathObject factory + per-field + cross-handle add/remove.
 *
 *  1 new HandleKind (PATH_OBJECT) + 20 new TPipe_* entry points:
 *    - factory (no-arg) + release
 *    - 4 string get/set pairs (pathName, pathDescription, pathSchema, dispatchHint)
 *    - 1 ordinal get/set pair (riskLevel)
 *    - 1 int get/set pair (maxConcurrentAgents)
 *    - 2 bool get/set pairs (runsInBackground via setRunsInBackground/isRunsInBackground,
 *      suppressHistoryEmit via setSuppressHistoryEmit/isSuppressHistoryEmit)
 *    - 2 bool read-only getters (isInternalAgentSet, isExecutionFunctionSet)
 *    - 2 cross-handle setters (pathObject_addToPumpStation, pathObject_removeFromPumpStation)
 *
 *  The PATH_OBJECT factory returns a fully-detached PathObject. The
 *  C side populates it via the per-field setters, then calls
 *  addToPumpStation to attach it to a PumpStation's pathList. To
 *  remove, call removeFromPumpStation(name) — the path's HandleKind
 *  is not needed. */

tpipe_handle_t TPipe_PathObject_create(graal_isolatethread_t* thread);
int TPipe_PathObject_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_getPathName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_setPathName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathObject_getPathDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_setPathDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathObject_getPathSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_setPathSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathObject_getDispatchHint(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_setDispatchHint(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathObject_getRiskLevelOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_setRiskLevelOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PathObject_getMaxConcurrentAgents(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_setMaxConcurrentAgents(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PathObject_isRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_setRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PathObject_isSuppressHistoryEmit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_setSuppressHistoryEmit(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PathObject_isInternalAgentSet(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_isExecutionFunctionSet(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_addToPumpStation(graal_isolatethread_t* thread, tpipe_handle_t path_handle, tpipe_handle_t pump_station_handle);
int TPipe_PathObject_removeFromPumpStation(graal_isolatethread_t* thread, tpipe_handle_t pump_station_handle, const char* name);

/* ------------------------------------------------------------------ *
 *  Cycle 271: PumpStationInterruptSnapshot factory + per-field.
 *
 *  1 new HandleKind (PUMP_STATION_INTERRUPT_SNAPSHOT) + 12 new TPipe_* entry points.
 *  Captures the per-turn interruption state of a PumpStation
 *  harness: turnIndex, selectedPathName (nullable), latestContent /
 *  lastPathResult / originalInput (nullable MultimodalContent, JSON),
 *  turnHistoryCopy (List<ConverseData>, JSON). */

tpipe_handle_t TPipe_PumpStationInterruptSnapshot_create(graal_isolatethread_t* thread);
int TPipe_PumpStationInterruptSnapshot_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationInterruptSnapshot_getTurnIndex(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationInterruptSnapshot_setTurnIndex(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStationInterruptSnapshot_getSelectedPathName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationInterruptSnapshot_setSelectedPathName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStationInterruptSnapshot_getLatestContentJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationInterruptSnapshot_getLastPathResultJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationInterruptSnapshot_getOriginalInputJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationInterruptSnapshot_getTurnHistoryCopyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationInterruptSnapshot_setTurnHistoryCopyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* ------------------------------------------------------------------ *
 *  Cycle 272: McpJsonRpc per-field setters.
 *
 *  12 new TPipe_MCP_* setter entry points. The McpJsonRpc
 *  types (Request, Error, Response) already had factory +
 *  getter coverage from cycles 233/234; cycle 272 adds the
 *  missing per-field setters so the C side can fully mutate
 *  a McpJsonRpc envelope before sending it. Cross-handle
 *  setter on Response.error uses a child_handle of 0 to clear. */

int TPipe_MCP_setMcpJsonRpcRequestMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcRequestJsonrpc(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcRequestIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcRequestParamsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcErrorCode(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_MCP_setMcpJsonRpcErrorMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcErrorDataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcResponseIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcResponseResultJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_setMcpJsonRpcResponseErrorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_MCP_setMcpJsonRpcResponseJsonrpc(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

#ifdef __cplusplus
}
#endif

#endif /* TPIPE_GRAALVM_ABI_H */
