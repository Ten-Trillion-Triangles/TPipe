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
#define TPIPE_ERR_ACCESS_DENIED            -105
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

/* Function-specific PumpStation session update-poll outcomes (not generic errors). */
#define TPIPE_PUMP_STATION_SESSION_POLL_HAS_UPDATE 0
#define TPIPE_PUMP_STATION_SESSION_POLL_EMPTY      1
#define TPIPE_PUMP_STATION_SESSION_POLL_CLOSED     2

/* Local saved-page operation outcomes; ABI errors remain the negative TPIPE_ERR_* values. */
#define TPIPE_SAVED_PAGE_OK                   0
#define TPIPE_SAVED_PAGE_MISSING              1
#define TPIPE_SAVED_PAGE_UNREADABLE           2
#define TPIPE_SAVED_PAGE_REVISION_CONFLICT    3
#define TPIPE_SAVED_PAGE_INVALID              4
#define TPIPE_SAVED_PAGE_FAILURE              5
#define TPIPE_SAVED_PAGE_REVISION_BUFFER_SIZE 65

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
#define TPIPE_CALLBACK_KIND_BOOL_NOARGS       26
#define TPIPE_CALLBACK_KIND_STREAMING_COMPLETE 27
#define TPIPE_CALLBACK_KIND_TWO_STRING_BOOL   28
#define TPIPE_CALLBACK_KIND_BPE_ENCODER       29
#define TPIPE_CALLBACK_KIND_SERIALIZER_PROVIDER 30
#define TPIPE_CALLBACK_KIND_VOID_TWO_STRING    31
#define TPIPE_CALLBACK_KIND_HANDLE_HANDLE_STRING 32
#define TPIPE_CALLBACK_KIND_THROWABLE_MMC_VOID 33
#define TPIPE_CALLBACK_KIND_THROWABLE_STRING_VOID 34
#define TPIPE_CALLBACK_KIND_STRING_NOARGS       35
/* PCP callback: tpipe_handle_t fn(uint64_t user_data, const char* arguments_json, size_t len).
 * The signature must return MultimodalContent; a live CONTENT handle transfers
 * to TPipe and is consumed after the returned Kotlin object is retained. */
#define TPIPE_CALLBACK_KIND_STRING_CONTENT      36
#define TPIPE_CALLBACK_KIND_STRING_HANDLE_STRING 37
#define TPIPE_CALLBACK_KIND_HANDLE_STRING       38
#define TPIPE_CALLBACK_KIND_GENERIC          99

/* com.TTT.Enums.TodoInjectionPoint */
#define TPIPE_TODO_INJECTION_SYSTEM_PROMPT              0
#define TPIPE_TODO_INJECTION_BEFORE_USER_PROMPT         1
#define TPIPE_TODO_INJECTION_BEFORE_USER_WITH_CONVERSE  2
#define TPIPE_TODO_INJECTION_AFTER_USER_PROMPT          3
#define TPIPE_TODO_INJECTION_AFTER_USER_WITH_CONVERSE   4
#define TPIPE_TODO_INJECTION_AS_CONTEXT                 5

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
#define TPIPE_STDIO_MODE_CLOSE         4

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

/* Junction prompt role selector for default-prompt lookup and prompt override. */
#define TPIPE_JUNCTION_PROMPT_MODERATOR   0
#define TPIPE_JUNCTION_PROMPT_PARTICIPANT 1
#define TPIPE_JUNCTION_PROMPT_PLANNER     2
#define TPIPE_JUNCTION_PROMPT_ACTOR       3
#define TPIPE_JUNCTION_PROMPT_VERIFIER    4
#define TPIPE_JUNCTION_PROMPT_ADJUSTER    5
#define TPIPE_JUNCTION_PROMPT_OUTPUT      6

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

/* Convert raw handle/token bits to the signed Java Long carrier used by
 * ABI entrypoints whose generated C prototype is int64_t. This avoids an
 * out-of-range unsigned-to-signed cast, which is implementation-defined in
 * C; each cast below is limited to a representable value. */
static inline int64_t tpipe_u64_as_i64(uint64_t raw_bits) {
    const uint64_t sign_bit = UINT64_C(1) << 63;
    if (raw_bits < sign_bit) return (int64_t)raw_bits;
    return INT64_MIN + (int64_t)(raw_bits - sign_bit);
}

/* C defines signed-to-unsigned conversion modulo 2^64; name it explicitly
 * when an int64_t ABI result is known to carry raw handle/token bits. */
static inline uint64_t tpipe_i64_as_u64(int64_t raw_carrier) {
    return (uint64_t)raw_carrier;
}

/* Standalone handles for the remaining public PCP context option DTOs.
 * Their fields use the same JSON size-query protocol as the existing
 * StdioContextOptions and HttpContextOptions accessors. */

tpipe_handle_t TPipe_PythonContext_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_PythonContext_createWithCinit(graal_isolatethread_t* thread, int cinit);
int TPipe_PythonContext_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PythonContext_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PythonContext_getAvailablePackages(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setAvailablePackages(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PythonContext_getPythonVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setPythonVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PythonContext_getPythonPath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setPythonPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PythonContext_getWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PythonContext_getEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PythonContext_getTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PythonContext_getCaptureOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setCaptureOutput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PythonContext_getPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonContext_setPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_KotlinContext_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_KotlinContext_createWithCinit(graal_isolatethread_t* thread, int cinit);
int TPipe_KotlinContext_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_KotlinContext_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_KotlinContext_getAllowedImports(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowedImports(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getBlockedImports(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setBlockedImports(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowedPackages(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowedPackages(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getBlockedPackages(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setBlockedPackages(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowTpipeIntrospection(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowTpipeIntrospection(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowHostApplicationAccess(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowHostApplicationAccess(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getExposedBindings(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setExposedBindings(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowReflection(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowReflection(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowClassLoaderAccess(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowClassLoaderAccess(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowFileRead(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowFileRead(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowFileWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowFileWrite(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowFileDelete(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowFileDelete(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowNetworkAccess(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowNetworkAccess(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_KotlinContext_getAllowProcessExecution(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_KotlinContext_setAllowProcessExecution(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_JavaScriptContext_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_JavaScriptContext_createWithCinit(graal_isolatethread_t* thread, int cinit);
int TPipe_JavaScriptContext_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JavaScriptContext_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JavaScriptContext_getAllowedModules(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JavaScriptContext_setAllowedModules(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JavaScriptContext_getNodePath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JavaScriptContext_setNodePath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JavaScriptContext_getWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JavaScriptContext_setWorkingDirectory(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JavaScriptContext_getEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JavaScriptContext_setEnvironmentVariables(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JavaScriptContext_getTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JavaScriptContext_setTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_JavaScriptContext_getPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_JavaScriptContext_setPermissions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);


typedef uint64_t tpipe_callback_token_t;

/* Callback setter arguments use this registration token. The first argument
 * delivered to the C callback itself is the registration's opaque user_data,
 * not the token, unless the host intentionally registered user_data equal to
 * the token. */

/* Optional deallocator for STRING_STRING callback results. The function is
 * called synchronously after TPipe copies the returned UTF-8 bytes, in the
 * allocator domain selected by the host. It receives the returned pointer
 * followed by the registration's unchanged user_data value. */
typedef void (*tpipe_callback_result_deallocator_t)(void* result, void* user_data);

typedef const char* (*tpipe_string_handle_string_callback_t)(uint64_t user_data, const char* msg, size_t msg_len, tpipe_handle_t target_handle);

/*============================================= Lifecycle ===========================================*/

/*
 * Initialize TPipe. Every @CEntryPoint method requires a per-thread
 * `graal_isolatethread_t*` context — obtain one with `graal_create_isolate`
 * before calling any other TPipe_* function.
 *
 * options_json: a JSON string with init options, or NULL for defaults.
 *   Recognized fields are:
 *     "processName"   (string)  process name for ps/htop visibility
 *     "enableRemoteMemory" (boolean) enable remote-memory behavior
 *     "enableTracing"      (boolean) enable global tracing
 *     "maxHandles"        (number) handle registry capacity, default 65536
 *     "maxStringLength"   (number) maximum UTF-8 bytes returned by one ABI string output, default 16MB
 *   When enableRemoteMemory is true, the loopback Ktor server uses TPIPE_HTTP_PORT
 *   (default 8080) for its listener.
 *
 * Returns TPIPE_OK on success, TPIPE_ERR_ALREADY_INITIALIZED on duplicate init.
 */
int TPipe_init(graal_isolatethread_t* thread, const char* options_json);

/* Shut down TPipe. Releases all live handles, clears the callback registry. */
int TPipe_shutdown(graal_isolatethread_t* thread);

/* Permanently stops shared coroutine dispatcher workers. Call only after
 * TPipe_shutdown and immediately before tearing down the Graal isolate. */
int TPipe_finalize(graal_isolatethread_t* thread);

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

/* Register a callback with an optional host-side result deallocator. The
 * deallocator is valid for TPIPE_CALLBACK_KIND_STRING_STRING,
 * TPIPE_CALLBACK_KIND_STRING_HANDLE_STRING, and TPIPE_CALLBACK_KIND_HANDLE_STRING
 * results; passing NULL preserves TPipe_RegisterLambda's legacy libc free()
 * behavior. It must release the exact pointer returned by the callback, and may
 * use the unchanged user_data value for allocator state. The deallocator must
 * be safe to call synchronously from a TPipe worker thread. Supplying a
 * non-NULL deallocator for another callback kind is rejected and returns 0. */
tpipe_callback_token_t TPipe_RegisterLambdaWithResultDeallocator(
    graal_isolatethread_t* thread,
    int kind,
    void (*function)(void),
    void* user_data,
    tpipe_callback_result_deallocator_t result_deallocator);

/*  Cycle 253: 1 new TPipe_UnregisterLambda entry point that completes
 *  the C ABI callback register/release pair.
 *
 *  TPipe_UnregisterLambda(token) returns 0 on success (the token was
 *  found and removed from the CallbackRegistry) or -2 if the token is
 *  unknown or an unsafe reentrant release would have to wait for an active
 *  callback. A refused reentrant attempt leaves the registration live; retry
 *  after its active calls return before unloading its function pointer. A
 *  different inactive token may be released from within a callback. Returns
 *  -7 when callbacks are disabled in the selected feature set, and -1 for an
 *  unexpected bridge error. Added so the
 *  C tests for cycles 189, 192, 193, 196,
 *  200, 207 (which had been commented out in cycle 251) can be
 *  re-enabled. */
int TPipe_UnregisterLambda(graal_isolatethread_t* thread, tpipe_callback_token_t token);

/* Release a callback: 1 on success, 0 if unknown or refused to avoid
 * reentrant waiting for an active callback. A different inactive token may
 * be released from within a callback; retry after active calls return. Also
 * returns 0 when callbacks are feature-disabled or an unexpected bridge error
 * occurs. */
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
/*    void fn(uint64_t user_data, tpipe_handle_t pipe, tpipe_handle_t content) */
/*  The C side reads the result via TPipe_Content_getText. The      */
/*  content handle is released by the bridge when the callback       */
/*  returns — copy any data out first.                                */

int TPipe_Pipe_setPipeCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_executeWithPipeCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe VALIDATION bridge (Cycle 61) ==================*/
/*  2 new exports. The VALIDATION callback fires before pipe       */
/*  execution with a content handle wrapping the user prompt:      */
/*    int32_t fn(uint64_t user_data, tpipe_handle_t content)        */
/*  The C side returns 1 (valid) or 0 (invalid). 0 means           */
/*  TPIPE_ERR_VALIDATION_REJECTED (-204) is returned without        */
/*  running the pipe. If no validation token is registered, the    */
/*  bridge runs the pipe unconditionally.                            */

int TPipe_Pipe_setValidationCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_executeWithValidationCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe TRANSFORMATION bridge (Cycle 62) ==============*/
/*  2 new exports. The TRANSFORMATION callback fires before pipe */
/*  execution with a content handle wrapping the user prompt:    */
/*    tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t content) */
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
/*    tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t request) */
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

int TPipe_Pipe_setP2PRequestCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
tpipe_handle_t TPipe_Pipe_dispatchP2PRequestWithCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t request_handle);

/*============================================= Pipe GENERIC bridge (Cycle 64) =====================*/
/*  2 new exports. The GENERIC callback fires with a raw        */
/*  byte payload:                                                */
/*    void fn(uint64_t user_data, const void* data, size_t len)   */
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
/*    void fn(uint64_t user_data, tpipe_handle_t pipeline, tpipe_handle_t content) */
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
 *        void fn(uint64_t user_data, int64_t splitter_handle,
 *                int64_t pipeline_handle, int64_t mmc_handle)
 *  - TPipe_Splitter_setOnSplitterFinishCallback
 *      onSplitterFinish: (suspend (Splitter) -> Unit)?
 *      New HANDLE_VOID_CALLBACK (kind 24). C signature:
 *        void fn(uint64_t user_data, int64_t splitter_handle)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. token = 0 clears the field. */

int TPipe_Splitter_setOnPipeLineFinishCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Splitter_setOnSplitterFinishCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Splitter_clearOnPipeLineFinishCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_clearOnSplitterFinishCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
 *      void fn(uint64_t user_data, int64_t mmc_handle)
 *
 *  The Kotlin side binds the callback to every PathObject in the
 *  PumpStation's pathList and reservePaths maps.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. token = 0 clears the field. */

int TPipe_PumpStation_setOutputCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/* Cycle 444: PumpStation event observer callback. Events are delivered as
 * serialized PumpStationEvent JSON through VOID_STRING_CALLBACK (kind 9). */
int TPipe_PumpStation_setEventObserverCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearEventObserverCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Cycle 445: PumpStation external-context provider callback. The callback
 * receives PumpStationTaskState JSON and returns a JSON object. */
int TPipe_PumpStation_setExternalContextProviderCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearExternalContextProviderCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_appendPrePruneTransformCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 168: 1 new TPipe_PumpStation_setRevealWhenCallback entry
 *  point closing the deferred revealWhen field on PumpStation.
 *
 *  revealWhen: (taskState, externalContext) -> Boolean
 *    New INT_STRING_BOOL_CALLBACK (kind 25). C signature:
 *      int32_t fn(uint64_t user_data, int32_t task_state_ordinal,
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
int TPipe_P2PHostedRegistryPolicySettings_clearAuthMechanismCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryPolicySettings_setPrincipalResolverCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_P2PHostedRegistryPolicySettings_clearPrincipalResolverCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGrid_runWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setCompletionCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_runWithCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= Pipe ===============================================*/

tpipe_handle_t TPipe_Pipe_create(graal_isolatethread_t* thread);
int TPipe_Pipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_Pipe_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getSettingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_applySettingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_setSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt);
int TPipe_Pipe_getSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setUserPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt);
int TPipe_Pipe_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_generateText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
int TPipe_Pipe_executeText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Pipe_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_Pipe_generateContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_Pipe_init(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_abort(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_truncateModuleContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_propagateStreamingCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token, int propagate_to_children, int propagate_to_reasoning);
int TPipe_Pipe_getResultText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_enableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);
int TPipe_Pipe_disableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_cleanPromptText(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_Pipe_cleanResponseText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text, char* buffer, int* buffer_size);
int TPipe_Pipe_isDecisionPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getReasoningContent(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_isAutoTruncateContextEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getConfiguredContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getConfiguredMaxTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getMiddlePromptForReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getFooterPromptForReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_selectGlobalContextMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_isComprehensiveTokenTrackingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_addTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* id);
int TPipe_Pipe_removeTraceId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* id);
int TPipe_Pipe_clearTraceIds(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getTruncationSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_copyTokenBudgetSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getTokenUsageHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_countTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int input, tpipe_handle_t content_handle);
int TPipe_Pipe_countBinaryTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle, tpipe_handle_t truncation_settings_handle);
int TPipe_Pipe_countContextWindowTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t context_handle, tpipe_handle_t truncation_settings_handle);
tpipe_handle_t TPipe_Pipe_simulateTokenBudgetTruncation(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle, tpipe_handle_t custom_budget_handle);
int TPipe_Pipe_shouldBypassSemanticCompression(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt);
int TPipe_Pipe_setContainerPtrHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t container_handle);
int TPipe_Pipe_processPcpResponse(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* llm_response, char* buffer, int* buffer_size);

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

/*============================================= Defaults factories (Cycle 380) ==================*/
tpipe_handle_t TPipe_ManifoldDefaults_withBedrock(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_withOllama(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_withOpenRouter(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_withCodex(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_buildDefaultManagerPipelineBedrock(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_buildDefaultManagerPipelineOllama(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_buildDefaultManagerPipelineOpenRouter(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
int TPipe_ManifoldDefaults_getAvailableProvidersJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ManifoldDefaults_isProviderAvailable(graal_isolatethread_t* thread, const char* provider_name);
tpipe_handle_t TPipe_ManifoldDefaults_assignManagerPipelineDefaults(graal_isolatethread_t* thread, tpipe_handle_t pipeline_handle, tpipe_handle_t memory_configuration_handle);
tpipe_handle_t TPipe_ManifoldDefaults_applyManifoldMemoryConfiguration(graal_isolatethread_t* thread, tpipe_handle_t manifold_handle, tpipe_handle_t memory_configuration_handle);
int TPipe_DefaultsUtil_preInitEntryPipe(graal_isolatethread_t* thread, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_DefaultsUtil_transformEntryPipe(graal_isolatethread_t* thread, tpipe_handle_t content_handle);
int TPipe_Reasoning_composeBlindRoundPrompt(graal_isolatethread_t* thread, int round, const char* original_user_prompt, const char* focus_point, char* buffer, int* buffer_size);
int TPipe_Reasoning_composeMergeRoundPrompt(graal_isolatethread_t* thread, int round, const char* original_user_prompt, const char* accumulated_reasoning, const char* focus_point, char* buffer, int* buffer_size);
int TPipe_Reasoning_extractContent(graal_isolatethread_t* thread, tpipe_handle_t content_handle, const char* method, char* buffer, int* buffer_size);
int TPipe_Reasoning_extractStream(graal_isolatethread_t* thread, tpipe_handle_t content_handle, const char* method, char* buffer, int* buffer_size);
int TPipe_Util_cleanJsonString(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_repairJsonString(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_extractAllJsonObjectsJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_extractNonJsonText(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_buildSemanticDecompressionInstructions(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Util_semanticCompress(graal_isolatethread_t* thread, const char* input, const char* settings, char* buffer, int* buffer_size);
/*  Sweep-gap closure: audit a semantic-compression corpus through the      */
/*  original public utility. inputs_json is a JSON string array; settings  */
/*  accepts the SemanticCompressionSettings JSON or NULL for the JVM       */
/*  default. Emits the full SemanticCompressionAuditReport JSON.           */
int TPipe_Util_auditSemanticCompressionCorpus(graal_isolatethread_t* thread, const char* inputs_json, const char* settings_json, int min_phrase_length, int max_phrase_length, int top_k, char* buffer, int* buffer_size);
int TPipe_Util_getOs(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Util_getWorkingDirectory(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Util_splitProgramString(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_getStringFromArgsByIndex(graal_isolatethread_t* thread, const char* arguments, int index, char* buffer, int* buffer_size);
int TPipe_Util_findSubStringInList(graal_isolatethread_t* thread, const char* arguments, const char* target);
int TPipe_Util_getSubStringInList(graal_isolatethread_t* thread, const char* arguments, const char* target, char* buffer, int* buffer_size);
int TPipe_Util_combineStringLists(graal_isolatethread_t* thread, const char* first, const char* second, char* buffer, int* buffer_size);
int TPipe_Util_removeFromFirstOccurrence(graal_isolatethread_t* thread, const char* input, const char* target, char* buffer, int* buffer_size);
int TPipe_Util_extractJsonData(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_getLineEnding(graal_isolatethread_t* thread, const char* input);
int TPipe_Util_getHomeFolder(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Util_findFileCascading(graal_isolatethread_t* thread, const char* path, char* buffer, int* buffer_size);
int TPipe_Util_getDirRecursive(graal_isolatethread_t* thread, const char* path, char* buffer, int* buffer_size);
int TPipe_Util_getAllFilePaths(graal_isolatethread_t* thread, const char* path, char* buffer, int* buffer_size);
int TPipe_Util_readStringFromFile(graal_isolatethread_t* thread, const char* path, char* buffer, int* buffer_size);
int TPipe_Util_writeStringToFile(graal_isolatethread_t* thread, const char* path, const char* content);
int TPipe_Util_deleteFile(graal_isolatethread_t* thread, const char* path);
int TPipe_Util_convertLineEnding(graal_isolatethread_t* thread, const char* path);
int TPipe_Util_copyFile(graal_isolatethread_t* thread, const char* source, const char* destination);
int TPipe_Util_copyDir(graal_isolatethread_t* thread, const char* source, const char* destination);
int TPipe_Util_deleteDir(graal_isolatethread_t* thread, const char* path);
int TPipe_Util_executeBashCommand(graal_isolatethread_t* thread, const char* command);
int TPipe_Util_launchProgram(graal_isolatethread_t* thread, const char* arguments);
int TPipe_Util_clearScreen(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_Util_launchProgramAsync(graal_isolatethread_t* thread, const char* arguments);
int TPipe_Util_launchProgramAwait(graal_isolatethread_t* thread, const char* arguments, char* buffer, int* buffer_size);
int TPipe_Util_programResultAwait(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Util_programResultIsCompleted(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Util_programResultIsCancelled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Util_programResultRelease(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Util_serializeConverseHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Util_createContainerPtr(graal_isolatethread_t* thread, tpipe_handle_t pointer_handle, const char* name);
tpipe_handle_t TPipe_Util_createContainerPtrAsPipeline(graal_isolatethread_t* thread, tpipe_handle_t pointer_handle, tpipe_handle_t dummy_pipe_handle, const char* pipeline_name);
tpipe_handle_t TPipe_Util_copyPipeline(graal_isolatethread_t* thread, tpipe_handle_t handle, int copy_functions, int copy_pipes);
int TPipe_Util_getLowestContextWindowSize(graal_isolatethread_t* thread, const char* pipe_handles);
uint64_t TPipe_Util_cloneHandle(graal_isolatethread_t* thread, uint64_t handle);
/* Uses the opaque handle target's runtime class as the deep-copy root type.
 * If the JVM copier returns the original object, the returned raw handle has
 * one retained registry ownership reference and must be released separately
 * from the input handle. */
uint64_t TPipe_Util_deepCopyHandle(graal_isolatethread_t* thread, uint64_t handle);
/* Uses the caller-declared UTF-8 Java binary class name as the deep-copy root
 * type, matching JVM deepCopy() call-site semantics. An alias result is the
 * same raw handle with one retained ownership reference: release the returned
 * alias and the original input independently. */
uint64_t TPipe_Util_deepCopyHandleAs(graal_isolatethread_t* thread, uint64_t handle, const char* root_class_name);
int TPipe_Util_isDefaultHandle(graal_isolatethread_t* thread, uint64_t handle);
int TPipe_Util_serializeHandle(graal_isolatethread_t* thread, uint64_t handle, int encode_defaults, char* buffer, int* buffer_size);
/* Retained declared-class utility handles preserve the JVM serializer selected by class_name.
 * Release them with TPipe_Util_releaseAnyHandle; immutable properties remain read-only and
 * setDeclaredHandleFieldJson returns TPIPE_ERR_INVALID_ARGUMENT for those properties. */
uint64_t TPipe_Util_deserializeHandleForClass(graal_isolatethread_t* thread, const char* class_name, const char* json_value, int use_repair);
int TPipe_Util_serializeDeclaredHandle(graal_isolatethread_t* thread, uint64_t handle, int encode_defaults, char* buffer, int* buffer_size);
int TPipe_Util_getDeclaredHandleFieldJson(graal_isolatethread_t* thread, uint64_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_Util_setDeclaredHandleFieldJson(graal_isolatethread_t* thread, uint64_t handle, const char* path, const char* value);
int TPipe_Util_deserializeForClass(graal_isolatethread_t* thread, const char* class_name, const char* json_value, int use_repair, char* buffer, int* buffer_size);
int TPipe_Util_extractJsonForClass(graal_isolatethread_t* thread, const char* class_name, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_deserializeFirstMatchForClass(graal_isolatethread_t* thread, const char* class_name, const char* json_elements, char* buffer, int* buffer_size);
int TPipe_Util_repairAndDeserializeForClass(graal_isolatethread_t* thread, const char* class_name, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_aggressiveExtractionForClass(graal_isolatethread_t* thread, const char* class_name, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_aggressiveTextMiningForClass(graal_isolatethread_t* thread, const char* class_name, const char* text, char* buffer, int* buffer_size);
int TPipe_Util_reflectionBasedReconstructForClass(graal_isolatethread_t* thread, const char* class_name, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_templateBasedReconstructionForClass(graal_isolatethread_t* thread, const char* class_name, const char* text, char* buffer, int* buffer_size);
int TPipe_Util_validateFieldRequirementsForClass(graal_isolatethread_t* thread, const char* class_name, const char* fields);
uint64_t TPipe_Util_constructPipeFromTemplateForClass(graal_isolatethread_t* thread, const char* class_name, uint64_t template_handle, int copy_functions, int copy_pipes, int copy_metadata);
int TPipe_Util_releaseAnyHandle(graal_isolatethread_t* thread, uint64_t handle);
int TPipe_Util_schemaForClass(graal_isolatethread_t* thread, const char* class_name, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_inlinedSchemaForClass(graal_isolatethread_t* thread, const char* class_name, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_exampleForClass(graal_isolatethread_t* thread, const char* class_name, char* buffer, int* buffer_size);
int TPipe_Util_examplePromptForClass(graal_isolatethread_t* thread, const char* class_name, char* buffer, int* buffer_size);
int TPipe_Util_schemaForHandle(graal_isolatethread_t* thread, uint64_t handle, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_inlinedSchemaForHandle(graal_isolatethread_t* thread, uint64_t handle, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_exampleForHandle(graal_isolatethread_t* thread, uint64_t handle, char* buffer, int* buffer_size);
int TPipe_Util_examplePromptForHandle(graal_isolatethread_t* thread, uint64_t handle, char* buffer, int* buffer_size);
/* Generic utility routes preserve nested type arguments, nullability, and projections. The
 * descriptor is JSON such as {"className":"kotlin.collections.List","nullable":false,
 * "arguments":[{"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false,
 * "variance":"out"}]}. Each argument defaults to invariant; variance also accepts
 * "in" and "star". A root descriptor may carry "moduleHandle" with a retained
 * TPipe_Util_serializersModuleCreate handle. Required descriptor/payload pointers must be
 * non-NULL; output buffers remain optional for size-query calls. */
uint64_t TPipe_Util_serializerForType(graal_isolatethread_t* thread, const char* type_descriptor);
/* The callback variant wraps the JVM serializer with whole-JSON transforms;
 * it does not claim arbitrary C-side KSerializer encoder/decoder semantics. */
uint64_t TPipe_Util_serializerForTypeWithCallbacks(graal_isolatethread_t* thread, const char* type_descriptor, uint64_t encode_token, uint64_t decode_token);
uint64_t TPipe_Util_serializersModuleCreate(graal_isolatethread_t* thread);
int TPipe_Util_serializersModuleAddContextual(graal_isolatethread_t* thread, uint64_t module_handle, const char* class_descriptor, uint64_t serializer_handle);
int TPipe_Util_serializersModuleAddContextualProvider(graal_isolatethread_t* thread, uint64_t module_handle, const char* class_descriptor, uint64_t serializer_handle);
/* Argument-aware contextual provider. The callback signature is
 * uint64_t fn(uint64_t user_data, const char* arguments_json, size_t arguments_len).
 * It receives one descriptor object per requested type-argument serializer and
 * returns a live TPipe serializer handle. Keep that serializer handle alive as
 * long as the module can request it. */
int TPipe_Util_serializersModuleAddContextualProviderCallback(graal_isolatethread_t* thread, uint64_t module_handle, const char* class_descriptor, uint64_t provider_token);
int TPipe_Util_serializersModuleAddPolymorphic(graal_isolatethread_t* thread, uint64_t module_handle, const char* base_descriptor, const char* subtype_descriptor, uint64_t serializer_handle);
int TPipe_Util_serializersModuleAddPolymorphicDefaultSerializer(graal_isolatethread_t* thread, uint64_t module_handle, const char* base_descriptor, uint64_t serializer_handle);
int TPipe_Util_serializersModuleAddPolymorphicDefaultDeserializer(graal_isolatethread_t* thread, uint64_t module_handle, const char* base_descriptor, uint64_t serializer_handle);
int TPipe_Util_serializerRelease(graal_isolatethread_t* thread, uint64_t handle);
int TPipe_Util_serializersModuleRelease(graal_isolatethread_t* thread, uint64_t handle);
/* Operate directly on a retained serializer handle. The serializer handle keeps
 * its original generic type and serializers-module context alive; value_handle
 * is an ordinary retained TPipe value handle. */
int TPipe_Util_serializeWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, uint64_t value_handle, int encode_defaults, char* buffer, int* buffer_size);
int TPipe_Util_deserializeWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* json_value, int use_repair, char* buffer, int* buffer_size);
int TPipe_Util_extractJsonWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_deserializeFirstMatchWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* json_elements, char* buffer, int* buffer_size);
int TPipe_Util_repairAndDeserializeWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_aggressiveExtractionWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_aggressiveTextMiningWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* text, char* buffer, int* buffer_size);
int TPipe_Util_reflectionBasedReconstructWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_templateBasedReconstructionWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* text, char* buffer, int* buffer_size);
int TPipe_Util_validateFieldRequirementsWithSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* fields);
int TPipe_Util_schemaForSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_inlinedSchemaForSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_exampleForSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, char* buffer, int* buffer_size);
int TPipe_Util_examplePromptForSerializerHandle(graal_isolatethread_t* thread, uint64_t serializer_handle, char* buffer, int* buffer_size);
int TPipe_Util_serializeForType(graal_isolatethread_t* thread, uint64_t handle, const char* type_descriptor, int encode_defaults, char* buffer, int* buffer_size);
int TPipe_Util_deserializeForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* json_value, int use_repair, char* buffer, int* buffer_size);
int TPipe_Util_extractJsonForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* input, char* buffer, int* buffer_size);
int TPipe_Util_deserializeFirstMatchForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* json_elements, char* buffer, int* buffer_size);
int TPipe_Util_repairAndDeserializeForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_aggressiveExtractionForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_aggressiveTextMiningForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* text, char* buffer, int* buffer_size);
int TPipe_Util_reflectionBasedReconstructForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* json_value, char* buffer, int* buffer_size);
int TPipe_Util_templateBasedReconstructionForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* text, char* buffer, int* buffer_size);
int TPipe_Util_validateFieldRequirementsForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* fields);
int TPipe_Util_schemaForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_inlinedSchemaForType(graal_isolatethread_t* thread, const char* type_descriptor, const char* options, char* buffer, int* buffer_size);
int TPipe_Util_exampleForType(graal_isolatethread_t* thread, const char* type_descriptor, char* buffer, int* buffer_size);
int TPipe_Util_examplePromptForType(graal_isolatethread_t* thread, const char* type_descriptor, char* buffer, int* buffer_size);
int TPipe_Util_httpRequest(graal_isolatethread_t* thread, const char* url, const char* method, const char* body, const char* headers, const char* auth, int64_t timeout_ms, int follow_redirects, char* buffer, int* buffer_size);
int TPipe_Util_httpGet(graal_isolatethread_t* thread, const char* url, const char* accept_type, const char* auth_token, char* buffer, int* buffer_size);
int TPipe_Util_httpPut(graal_isolatethread_t* thread, const char* url, const char* body, const char* accept_type, const char* auth_token, char* buffer, int* buffer_size);
int TPipe_Util_httpPost(graal_isolatethread_t* thread, const char* url, const char* body, const char* accept_type, const char* auth_token, char* buffer, int* buffer_size);
int TPipe_Util_httpDelete(graal_isolatethread_t* thread, const char* url, const char* body, const char* auth_token, char* buffer, int* buffer_size);
int TPipe_ProcessName_set(graal_isolatethread_t* thread, const char* label);
int TPipe_ProcessName_currentLabel(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_OpenRouterDefaults_createManifold(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_OpenRouterDefaults_createManagerPipeline(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_OpenRouterDefaults_createWorkerPipe(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_OpenRouterDefaults_createOpenRouterPipe(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_DistributionGridDefaults_withBedrock(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_DistributionGridDefaults_withOllama(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_DistributionGridDefaults_buildDefaultRouterPipelineBedrock(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_DistributionGridDefaults_buildDefaultRouterPipelineOllama(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_DistributionGridDefaults_buildDefaultWorkerPipelineBedrock(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_DistributionGridDefaults_buildDefaultWorkerPipelineOllama(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_HostedRegistryDefaults_buildRegistryHost(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_HostedRegistryDefaults_buildPublicRegistryHost(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_HostedRegistryDefaults_buildPrivateRegistryHost(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_HostedRegistryDefaults_trustedPublicAgentSource(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_HostedRegistryDefaults_bootstrapCatalogSource(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_HostedRegistryDefaults_publicListingOptions(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);

/*============================================= Defaults reasoning prompts (Cycle 381) ==========*/
int TPipe_DefaultsReasoning_chainOfThoughtSystemPrompt(graal_isolatethread_t* thread, int depth_ordinal, int duration_ordinal, int method_ordinal, char* buffer, int* buffer_size);
int TPipe_DefaultsReasoning_bestIdeaPrompt(graal_isolatethread_t* thread, int depth_ordinal, int duration_ordinal, char* buffer, int* buffer_size);
int TPipe_DefaultsReasoning_comprehensivePlanPrompt(graal_isolatethread_t* thread, int depth_ordinal, int duration_ordinal, char* buffer, int* buffer_size);
int TPipe_DefaultsReasoning_rolePlayPrompt(graal_isolatethread_t* thread, const char* description, int depth_ordinal, int duration_ordinal, char* buffer, int* buffer_size);
int TPipe_DefaultsReasoning_semanticDecompressionPrompt(graal_isolatethread_t* thread, int depth_ordinal, int duration_ordinal, char* buffer, int* buffer_size);
int TPipe_DefaultsReasoning_selectDepth(graal_isolatethread_t* thread, int depth_ordinal, int method_ordinal, char* buffer, int* buffer_size);
int TPipe_DefaultsReasoning_selectDuration(graal_isolatethread_t* thread, int duration_ordinal, int method_ordinal, char* buffer, int* buffer_size);
int TPipe_DefaultsReasoning_Enums_normalize(graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);

int TPipe_McpServer_Values_normalize(graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_TraceDebug_Values_normalize(graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_BaseUrlPolicy_normalize(graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);

/*============================================= Defaults reasoning builder (Cycle 382) ==========*/
tpipe_handle_t TPipe_ReasoningSettings_create(graal_isolatethread_t* thread);
int TPipe_ReasoningSettings_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ReasoningSettings_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ReasoningSettings_setJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_ReasoningBuilder_assignDefaults(graal_isolatethread_t* thread, tpipe_handle_t settings_handle, tpipe_handle_t target_pipe_handle, const char* pipe_settings_json);
tpipe_handle_t TPipe_ReasoningBuilder_reasonWithBedrock(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle, tpipe_handle_t settings_handle, const char* pipe_settings_json);
tpipe_handle_t TPipe_ReasoningBuilder_reasonWithOllama(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle, tpipe_handle_t settings_handle, const char* pipe_settings_json);
tpipe_handle_t TPipe_ReasoningBuilder_reasonWithOpenRouter(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle, tpipe_handle_t settings_handle, const char* pipe_settings_json);
tpipe_handle_t TPipe_ReasoningBuilder_reasonWithGenericOpenAI(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle, tpipe_handle_t settings_handle, const char* pipe_settings_json);

/*============================================= Defaults PumpStation defaults (Cycle 383) ======*/
int TPipe_PumpStationDefaults_recommendedMemoryConfigJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_PumpStationDefaults_recommendedKillSwitchConfig(graal_isolatethread_t* thread);
int TPipe_PumpStationKillSwitchConfig_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationKillSwitchConfig_setJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStationKillSwitchConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStationDefaults_withOpenRouter(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_PumpStationDefaults_withCodex(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_PumpStationDefaults_withCodexAndPathJson(graal_isolatethread_t* thread, tpipe_handle_t configuration_handle, const char* path_json);

tpipe_handle_t TPipe_Pipeline_create(graal_isolatethread_t* thread);
int TPipe_Pipeline_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_setName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_Pipeline_getName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_add(graal_isolatethread_t* thread, tpipe_handle_t pipeline_handle, tpipe_handle_t pipe_handle);
int TPipe_Pipeline_execute(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_executeText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Pipeline_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
/* Scoped execution variants require both PIPELINE and MEMORY feature groups.
 * The immutable scope is installed with ContextAccess.withCoroutineScope for
 * the original JVM execution and propagates through child coroutines. */
int TPipe_Pipeline_executeScoped(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t scope);
int TPipe_Pipeline_executeTextScoped(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t scope, const char* prompt, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Pipeline_executeContentScoped(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t scope, tpipe_handle_t content_handle);
int TPipe_Pipeline_executeWithCompletionCallbackScoped(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t scope);
int TPipe_Pipeline_executeWithPipelineCompletionCallbackScoped(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t scope);
int TPipe_Pipeline_getResultText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/* Direct multimodal execution routes. Each returned CONTENT handle is independently owned. */
tpipe_handle_t TPipe_Manifold_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_Junction_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_Junction_conductDiscussionContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_Junction_conductWorkflowContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_Splitter_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_DistributionGrid_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_PumpStation_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_PumpStation_checkPathSafety(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t path_handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_Connector_executePathJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path_json, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_Connector_executePathHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t path_handle, tpipe_handle_t content_handle);
int TPipe_Manifold_init(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_pause(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_resume(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_enableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);
int TPipe_Manifold_disableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_init(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_init(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearRuntimeState(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearTrace(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_pause(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_pauseTask(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* task_id);
int TPipe_DistributionGrid_resume(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_resumeTask(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* task_id);
int TPipe_DistributionGrid_enableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);
int TPipe_DistributionGrid_disableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* ABI-Modern: registry discovery, trusted bootstrap, public listings, and
 * task-resume content routes. JSON arguments/results keep the JVM model
 * authoritative while exposing the complete public suspend surface. */
int TPipe_DistributionGrid_probeTrustedRegistriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_registerWithRegistryJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_renewRegistryLeaseJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* registry_id, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_tickRegistryMembershipsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t now_epoch_millis, int has_now, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_queryRegistriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_pullTrustedBootstrapCatalogsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* source_ids_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_publishPublicNodeListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_updatePublicNodeListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_renewPublicNodeListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_removePublicNodeListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_publishPublicRegistryListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_updatePublicRegistryListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_renewPublicRegistryListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_removePublicRegistryListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_startPublicListingAutoRenewJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, int registry_listing, char* buffer, int* buffer_size);
int TPipe_DistributionGrid_stopPublicListingAutoRenew(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* renewal_id);
int TPipe_DistributionGrid_clearDiscoveredRegistryState(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_DistributionGrid_resumeTaskContent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* task_id);
int TPipe_Splitter_init(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);
int TPipe_Splitter_executePipelines(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_enableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);
int TPipe_Splitter_disableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* MultiConnector list-returning execution routes preserve the JVM result list
 * as a JSON array of independently owned CONTENT handles. */
int TPipe_MultiConnector_executeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* paths_json, tpipe_handle_t content_handle, char* buffer, int* buffer_size);
int TPipe_MultiConnector_executeContentListJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* paths_json, const char* content_handles_json, char* buffer, int* buffer_size);
int TPipe_MultiConnector_executeParallelJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* content_handles_json, const char* paths_json, char* buffer, int* buffer_size);

/*============================================= Pipeline public-surface completion (ABI-Modern) ==========*/

int TPipe_Pipeline_setDecisionPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_Pipeline_checkKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle, int input_tokens, int output_tokens, int64_t elapsed_ms);
int TPipe_Pipeline_hasContextOverflowProtectionConfigured(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getPipesWithoutContextOverflowProtectionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_useGlobalContext(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* page);
int TPipe_Pipeline_setContextWindow(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t context_handle);
int TPipe_Pipeline_setMiniBank(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t mini_bank_handle);
int TPipe_Pipeline_insert(graal_isolatethread_t* thread, tpipe_handle_t pipeline_handle, tpipe_handle_t pipe_handle, int index);
int TPipe_Pipeline_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getPipeHandleAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_Pipeline_getPipeByNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Pipeline_getNextPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_Pipeline_getTokenCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getErrorMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFullErrorContext(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getFailedPipeName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_clearErrors(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_wasTerminatedByError(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_setPausePoint(graal_isolatethread_t* thread, tpipe_handle_t handle, int point_ordinal);
int TPipe_Pipeline_isPaused(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_canPause(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_resume(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_addAllJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* pipe_handles_json);
int TPipe_Pipeline_enablePipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit, tpipe_callback_token_t callback_token);
int TPipe_Pipeline_enableStallDetector(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json, tpipe_callback_token_t callback_token);
int TPipe_Pipeline_init(graal_isolatethread_t* thread, tpipe_handle_t handle, int init_pipes);
int TPipe_Pipeline_pause(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getTokenUsageJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_getTotalInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getTotalOutputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_enableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);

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
tpipe_handle_t TPipe_MemoryIntrospectionConfig_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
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

/*============================================= MemoryIntrospection (ABI Modern) ==============*/
tpipe_handle_t TPipe_MemoryIntrospection_getCurrentConfig(graal_isolatethread_t* thread);
int TPipe_MemoryIntrospection_isPageAllowed(graal_isolatethread_t* thread, const char* page_key);
int TPipe_MemoryIntrospection_canRead(graal_isolatethread_t* thread, const char* page_key);
int TPipe_MemoryIntrospection_canWrite(graal_isolatethread_t* thread, const char* page_key);
int TPipe_MemoryIntrospection_canWriteSuspend(graal_isolatethread_t* thread, const char* page_key);
int TPipe_MemoryIntrospection_withScope(graal_isolatethread_t* thread, tpipe_handle_t config_handle, tpipe_callback_token_t callback_token);
int TPipe_MemoryIntrospection_withCoroutineScope(graal_isolatethread_t* thread, tpipe_handle_t config_handle, tpipe_callback_token_t callback_token);
int TPipe_MemoryIntrospectionTools_listPageKeysJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_MemoryIntrospectionTools_getLorebookEntryJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_MemoryIntrospectionTools_getLorebookJson(graal_isolatethread_t* thread, const char* page_key, char* buffer, int* buffer_size);
int TPipe_MemoryIntrospectionTools_queryLorebookJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_MemoryIntrospectionTools_simulateLorebookTriggerJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_MemoryIntrospectionTools_searchMemoryJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_MemoryIntrospectionTools_updateLorebookEntryJson(graal_isolatethread_t* thread, const char* request_json);
int TPipe_MemoryIntrospectionTools_deleteLorebookEntryJson(graal_isolatethread_t* thread, const char* request_json);
int TPipe_MemoryIntrospectionTools_getTodoListJson(graal_isolatethread_t* thread, const char* page_key, char* buffer, int* buffer_size);
int TPipe_MemoryIntrospectionTools_updateTodoListJson(graal_isolatethread_t* thread, const char* request_json);
int TPipe_MemoryIntrospectionTools_registerAndEnable(graal_isolatethread_t* thread, tpipe_handle_t context_handle);

/*============================================= Secure Memory Introspection Tools (sweep-gap closure) ==============*/
/* Scope-aware secure_* tool family: mirrors the plain MemoryIntrospectionTools */
/* routes. A typed ContextAccessDeniedException surfaces as the lastError    */
/* channel's -105 code (exception-mapped); the textual denial-reason=<NAME>   */
/* suffix is attached by the ContextBank/ContextAccess route mappers, not by */
/* these tools.                                                              */
int TPipe_SecureMemoryIntrospectionTools_listPageKeysJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_SecureMemoryIntrospectionTools_getLorebookEntryJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_SecureMemoryIntrospectionTools_getLorebookJson(graal_isolatethread_t* thread, const char* page_key, char* buffer, int* buffer_size);
int TPipe_SecureMemoryIntrospectionTools_queryLorebookJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_SecureMemoryIntrospectionTools_simulateLorebookTriggerJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_SecureMemoryIntrospectionTools_searchMemoryJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_SecureMemoryIntrospectionTools_updateLorebookEntryJson(graal_isolatethread_t* thread, const char* request_json);
int TPipe_SecureMemoryIntrospectionTools_deleteLorebookEntryJson(graal_isolatethread_t* thread, const char* request_json);
int TPipe_SecureMemoryIntrospectionTools_getTodoListJson(graal_isolatethread_t* thread, const char* page_key, char* buffer, int* buffer_size);
int TPipe_SecureMemoryIntrospectionTools_updateTodoListJson(graal_isolatethread_t* thread, const char* request_json);
int TPipe_SecureMemoryIntrospectionTools_registerAndEnable(graal_isolatethread_t* thread, tpipe_handle_t context_handle);

/* ContextAccess denial-reason enumeration: the typed ContextAccessDenialReason  */
/* values (METADATA_UNAVAILABLE, MISSING_PERMISSION, INVALID_METADATA,          */
/* UNSAFE_REFERENCE, UNSCOPED_EXECUTION) resolve by name and ordinal.           */
int TPipe_ContextAccess_denialReasonOrdinal(graal_isolatethread_t* thread, const char* reason_name);
int TPipe_ContextAccess_denialReasonName(graal_isolatethread_t* thread, int ordinal, char* buffer, int* buffer_size);

/*============================================= DistributionGrid (Cycle 12) =============================*/

tpipe_handle_t TPipe_DistributionGrid_create(graal_isolatethread_t* thread);
int TPipe_DistributionGrid_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* PeerDiscoveryMode ordinals: 0=STATIC, 1=MDNS, 2=BOOTSTRAP, 3=HYBRID */
int TPipe_DistributionGrid_setDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_DistributionGrid_getDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_removePeer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* peer_key);

/*============================================= Flow control (Cycle 11) =============================*/

/* Connector: string routes retain their original API; handle-key routes preserve the JVM Any-key map semantics.
 * key_handle must be a live ABI handle. The key object's JVM equals/hashCode behavior is retained.
 * Each getter returns a new typed lookup handle to the same JVM Pipeline; release it with
 * TPipe_Pipeline_release. Releasing that alias does not clear state on the Connector's live branch. */
tpipe_handle_t TPipe_Connector_create(graal_isolatethread_t* thread);
int TPipe_Connector_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_add(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, const char* key, tpipe_handle_t pipeline_handle);
tpipe_handle_t TPipe_Connector_get(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, const char* key);
int TPipe_Connector_setDefaultPath(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, const char* key);
int TPipe_Connector_addPathHandle(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, tpipe_handle_t key_handle, tpipe_handle_t pipeline_handle);
tpipe_handle_t TPipe_Connector_getPathHandle(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, tpipe_handle_t key_handle);
int TPipe_Connector_setDefaultPathHandle(graal_isolatethread_t* thread, tpipe_handle_t connector_handle, tpipe_handle_t key_handle);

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
int TPipe_Splitter_addContentKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, tpipe_handle_t key_handle, tpipe_handle_t content_handle);
int TPipe_Splitter_addPipeline(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, const char* key, tpipe_handle_t pipeline_handle);
int TPipe_Splitter_addPipelineKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, tpipe_handle_t key_handle, tpipe_handle_t pipeline_handle);
int TPipe_Splitter_removePipeline(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, tpipe_handle_t pipeline_handle);
int TPipe_Splitter_removeKeyString(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, const char* key);
int TPipe_Splitter_removeKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle, tpipe_handle_t key_handle);
int TPipe_Splitter_flush(graal_isolatethread_t* thread, tpipe_handle_t splitter_handle);

/* MultiConnector: orchestrator of multiple Connectors with a configurable execution mode. */
/* ExecutionMode: 0=SEQUENTIAL, 1=PARALLEL, 2=FALLBACK */
tpipe_handle_t TPipe_MultiConnector_create(graal_isolatethread_t* thread);
int TPipe_MultiConnector_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_add(graal_isolatethread_t* thread, tpipe_handle_t multi_handle, tpipe_handle_t connector_handle);
int TPipe_MultiConnector_setMode(graal_isolatethread_t* thread, tpipe_handle_t multi_handle, int ordinal);

/*============================================= P2P core types (Cycle 10) =============================*/

/*  Cycle 378: complete AgentDescriptor handle surface. The nested skills and
 *  tools values use JSON so their full serializable shape is retained. */
tpipe_handle_t TPipe_AgentDescriptor_create(graal_isolatethread_t* thread);
int TPipe_AgentDescriptor_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_AgentDescriptor_getAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentDescriptor_setAgentName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentDescriptor_getDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentDescriptor_setDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentDescriptor_getInputMethod(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_AgentDescriptor_setInputMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_AgentDescriptor_getInputSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentDescriptor_setInputSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentDescriptor_getSkillsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentDescriptor_setSkillsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_AgentDescriptor_getToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AgentDescriptor_setToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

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
/* LoreBookTokenAccounting: 0=ValueOnly, 1=SerializedEntry, 2=FullContextSerialized. Invalid ordinals return -5. */
int TPipe_TokenBudgetSettings_setLoreBookTokenAccounting(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= ManifoldMemoryConfiguration =============================*/

tpipe_handle_t TPipe_ManifoldMemoryConfiguration_create(graal_isolatethread_t* thread);
int TPipe_ManifoldMemoryConfiguration_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ManifoldMemoryConfiguration_getEnableManagerBudgetControl(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ManifoldMemoryConfiguration_setEnableManagerBudgetControl(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_ManifoldMemoryConfiguration_getManagerContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_ManifoldMemoryConfiguration_setManagerContextWindowSize(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_ManifoldMemoryConfiguration_getManagerTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ManifoldMemoryConfiguration_setManagerTruncationMethod(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
tpipe_handle_t TPipe_ManifoldMemoryConfiguration_getManagerTokenBudgetHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ManifoldMemoryConfiguration_setManagerTokenBudgetHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t budget_handle);

/* Defaults provider configurations expose manifoldMemory as a live nested object. */
tpipe_handle_t TPipe_BedrockConfig_getManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockConfig_setManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_OllamaConfig_getManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenRouterConfig_getManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterConfig_setManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
tpipe_handle_t TPipe_GenericOpenAIConfig_getManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIConfig_setManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*============================================= Junction (Cycle 8) =========================================*/

tpipe_handle_t TPipe_Junction_create(graal_isolatethread_t* thread);
int TPipe_Junction_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* DiscussionStrategy ordinals: 0=SIMULTANEOUS, 1=CONVERSATIONAL, 2=ROUND_ROBIN */
int TPipe_Junction_setStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Junction_simultaneous(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_conversational(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_roundRobin(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_addParticipantsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* participants_json);
int TPipe_Junction_discussionOnly(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_voteActVerifyRepeat(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_actVoteVerifyRepeat(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_votePlanActVerifyRepeat(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_planVoteActVerifyRepeat(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_votePlanOutputExit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_planVoteAdjustOutputExit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_setRounds(graal_isolatethread_t* thread, tpipe_handle_t handle, int rounds);
int TPipe_Junction_setMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, int depth);
int TPipe_Junction_getDefaultRolePrompt(graal_isolatethread_t* thread, int role, char* buffer, int* buffer_size);
/* use_default != 0 resets to Junction's built-in prompt; otherwise value is the exact UTF-8 override. */
int TPipe_Junction_setRoleSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int role, const char* value, int use_default);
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
int64_t TPipe_DistributionGrid_getRpcTimeoutMillis(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
/* Getter returns -5 when no implementation plan is configured; NULL setter input clears it. */
int TPipe_Manifold_getImplementationPlan(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setImplementationPlan(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* plan);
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
/* These append the corresponding JVM BinaryContent variant. A null MIME type
 * uses application/octet-stream for Base64String and CloudReference, and the
 * JVM TextDocument default text/plain for TextDocument. A null filename stays
 * null. Base64String insertion does not eagerly decode or validate its data. */
int TPipe_Content_addBinaryBase64String(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* data, const char* mime_type, const char* filename);
int TPipe_Content_addBinaryCloudReference(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* uri, const char* mime_type, const char* filename);
int TPipe_Content_addBinaryTextDocument(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* content, const char* mime_type, const char* filename);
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
int TPipe_Content_getImagesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_getDocumentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_binaryToBase64Json(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);
int TPipe_Content_binaryToBytesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int index, char* buffer, int* buffer_size);

/*============================================= ContextWindow (Cycle 3 + 4) ===========================*/

tpipe_handle_t TPipe_Context_create(graal_isolatethread_t* thread);
int TPipe_Context_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_addElement(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_Context_getElementCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_buildLorebookScanText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* user_prompt, int use_entire_context, char* buffer, int* buffer_size);
int TPipe_Context_findMatchingLoreBookKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_findMatchingLoreBookKeysSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_countAndSortKeyHitsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_selectLoreBookContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_selectLoreBookContextSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_selectAndFillLoreBookContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_selectAndFillLoreBookContextSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_isEmpty(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_clear(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_addLoreBookEntryJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_addLoreBookEntryWithObjectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_mergeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_isInitialized(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_getContextElementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_setContextElementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int64_t TPipe_Context_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_setVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value);
int TPipe_Context_selectLoreBookContextWithSettingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_selectLoreBookContextWithSettingsSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_findLoreBookEntryJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_isContextLocked(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_getLockedKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_cleanLorebookJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_truncateContextElementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_selectAndTruncateContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_selectAndTruncateContextSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_combineAndTruncateAsStringJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_truncateConverseHistoryJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_selectAndFillLoreBookContextWithSettingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_selectAndFillLoreBookContextWithSettingsSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_combineAndTruncateAsStringWithSettingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_combineAndTruncateAsStringWithSettingsSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_selectConverseHistoryLoreBookContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_truncateConverseHistoryWithObjectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_canSelectLoreBookKeySuspend(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_Context_getLoreBookKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_setLoreBookKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
tpipe_handle_t TPipe_Context_getConverseHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_setConverseHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t history_handle);
int TPipe_Context_getMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_Context_setMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
tpipe_handle_t TPipe_Context_copyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_component1(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Context_selectAndTruncateContextRawJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
int TPipe_Context_selectAndTruncateContextRawSuspendJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);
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
int TPipe_MiniBank_merge(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t other_handle,
                         int emplace_lore_book_keys, int append_keys, int emplace_converse_history,
                         int only_emplace_if_null);
int TPipe_MiniBank_isEmpty(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MiniBank_clear(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MiniBank_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MiniBank_getContextMapJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MiniBank_setContextMapJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value_json);

/*============================================= ConverseHistory (Cycle 3) ==============================*/

tpipe_handle_t TPipe_ConverseHistory_create(graal_isolatethread_t* thread);
int TPipe_ConverseHistory_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* role: 0 = system, 1 = user, 2 = assistant, 3 = agent (matches ConverseRole ordinals) */
int TPipe_ConverseHistory_add(graal_isolatethread_t* thread, tpipe_handle_t handle, int role, const char* text);
int TPipe_ConverseHistory_addContent(graal_isolatethread_t* thread, tpipe_handle_t handle, int role, tpipe_handle_t content_handle);
int TPipe_ConverseHistory_addData(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t data_handle);
int TPipe_ConverseHistory_isEmpty(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_ConverseHistory_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
/* Getter returns -5 when no implementation plan is configured; NULL setter input clears it. */
int TPipe_PumpStation_getImplementationPlan(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setImplementationPlan(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* plan);
int TPipe_PumpStation_getSteeringTargetMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setSteeringTargetMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int mode_ordinal);
int TPipe_PumpStation_getInterruptTargetMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setInterruptTargetMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int mode_ordinal);
int TPipe_PumpStation_getActiveControlRouteJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
/* PumpStation session open: NULL generates a UUID; "" is a valid explicit empty ID. */
/* PumpStation session poll: 0=update, 1=empty/open, 2=closed/drained; size-query and short-buffer calls retain updates. */
/* Session close detaches callbacks and closes updates but keeps the handle; release also invalidates the handle. */
tpipe_handle_t TPipe_PumpStationSession_open(graal_isolatethread_t* thread, tpipe_handle_t station_handle, const char* session_id);
int TPipe_PumpStationSession_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_PumpStationSession_executeContent(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_PumpStationSession_pollUpdateJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationSession_getCurrentControlRouteJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStationSession_steer(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStationSession_steerText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
int TPipe_PumpStationSession_steerNow(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_PumpStationSession_steerNowText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_PumpStationSession_interrupt(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStationSession_interruptText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
int TPipe_PumpStationSession_interruptNow(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_PumpStationSession_interruptNowText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_PumpStationSession_abort(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationSession_close(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationSession_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_enableTracing(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json);
int TPipe_PumpStation_getTraceReport(graal_isolatethread_t* thread, tpipe_handle_t handle, int format_ordinal, char* buffer, int* buffer_size);
int TPipe_PumpStation_getFailureAnalysis(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getDispatcherRulesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_addDispatcherRuleJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* rule_json);
int TPipe_PumpStation_requestJudgeNextTurn(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_pauseAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
tpipe_handle_t TPipe_PumpStation_getAsyncScopeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_asyncScopeIsActive(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_asyncScopeCancel(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getLorebookMutexHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getSummaryMutexHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationMutex_isLocked(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationMutex_tryLock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_PumpStationMutex_lock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_PumpStationMutex_unlock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_PumpStationMutex_holdsLock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
tpipe_handle_t TPipe_PumpStation_getSteeringServiceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getInterruptServiceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationSteeringService_enqueueOneShot(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStationSteeringService_enqueueOneShotText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
int TPipe_PumpStationSteeringService_setPersistent(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStationSteeringService_setPersistentText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
int TPipe_PumpStationSteeringService_clearPersistent(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
int TPipe_PumpStationSteeringService_drainForPhaseHandlesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, char* buffer, int* buffer_size);
int TPipe_PumpStationSteeringService_hasPersistentOverlay(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
int TPipe_PumpStationSteeringService_oneShotCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
int TPipe_PumpStationInterruptService_enqueue(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStationInterruptService_enqueueText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
tpipe_handle_t TPipe_PumpStationInterruptService_drainForPhaseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
int TPipe_PumpStationInterruptService_drainAllForPhaseHandlesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, char* buffer, int* buffer_size);
int TPipe_PumpStationInterruptService_queueDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
int TPipe_PumpStationInterruptService_hasPending(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
int TPipe_PumpStation_steer(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStation_steerText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
int TPipe_PumpStation_steerPersistent(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStation_steerPersistentText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
int TPipe_PumpStation_clearSteering(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal);
int TPipe_PumpStation_drainSteeringForPhaseHandlesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, char* buffer, int* buffer_size);
int TPipe_PumpStation_interrupt(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, tpipe_handle_t content_handle);
int TPipe_PumpStation_interruptText(graal_isolatethread_t* thread, tpipe_handle_t handle, int phase_ordinal, const char* text);
int TPipe_PumpStation_resume(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_forceHalt(graal_isolatethread_t* thread, tpipe_handle_t handle, int reason_ordinal);
int TPipe_PumpStation_getCompactionFanoutMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setCompactionFanoutMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/* PumpStationLatestContentPosition ordinals: Prefix=0, BeforeHistory=1, AfterHistory=2, Suffix=3. */
/* Boolean getters return 0/1; setters interpret 0 as false and nonzero as true. */
enum {
    TPIPE_PUMP_STATION_LATEST_CONTENT_PREFIX = 0,
    TPIPE_PUMP_STATION_LATEST_CONTENT_BEFORE_HISTORY = 1,
    TPIPE_PUMP_STATION_LATEST_CONTENT_AFTER_HISTORY = 2,
    TPIPE_PUMP_STATION_LATEST_CONTENT_SUFFIX = 3
};

/* PumpStationControlTargetMode ordinals: 0=Local, 1=DeepestActive. */
enum {
    TPIPE_PUMP_STATION_CONTROL_TARGET_LOCAL = 0,
    TPIPE_PUMP_STATION_CONTROL_TARGET_DEEPEST_ACTIVE = 1
};
int TPipe_PumpStation_getLatestContentInjectionEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setLatestContentInjectionEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getLatestContentPosition(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setLatestContentPosition(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PumpStation_getDeduplicateLatestContentAgainstHistory(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setDeduplicateLatestContentAgainstHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/* PumpStationHistoryTransport ordinals: TextOnly=0, ContextOnly=1, TextAndContext=2. */
enum {
    TPIPE_PUMP_STATION_HISTORY_TEXT_ONLY = 0,
    TPIPE_PUMP_STATION_HISTORY_CONTEXT_ONLY = 1,
    TPIPE_PUMP_STATION_HISTORY_TEXT_AND_CONTEXT = 2
};
int TPipe_PumpStation_getHistoryTransport(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setHistoryTransport(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

/* PumpStationGoalHistorySource ordinals: Curated=0, Full=1. */
enum {
    TPIPE_PUMP_STATION_GOAL_HISTORY_CURATED = 0,
    TPIPE_PUMP_STATION_GOAL_HISTORY_FULL = 1
};
int TPipe_PumpStation_getGoalHistorySource(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setGoalHistorySource(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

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
int TPipe_PumpStation_getTaskStateJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getStashManifestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getVisiblePathNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getReservePathNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_PumpStation_getPathHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_PumpStation_addReservePathHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t path_handle);
tpipe_handle_t TPipe_PumpStation_retrieveStashHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* stash_id);
int TPipe_PumpStation_appendTurnEntryAsync(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t entry_handle, const char* source);
int TPipe_PumpStation_appendTurnEntriesAsyncJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* entries_json, const char* source);
int TPipe_PumpStation_cancelAsyncJobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t grace_period_ms, int has_grace_period);
int TPipe_PumpStation_isAsyncScopeActive(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_saveSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_restoreSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t snapshot_handle);
int TPipe_PumpStationSnapshot_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_StreamingCallbackManager_addCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_StreamingCallbackManager_addCompleteCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_StreamingCallbackManager_setErrorCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_StreamingCallbackManager_setErrorThrowableCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_StreamingCallbackManager_clearErrorCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StreamingCallbackManager_clearErrorThrowableCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Obtain the StreamingCallbackManager attached to a Pipe. Returns a new
 * handle (which the C side must release). Returns 0 on failure. */
tpipe_handle_t TPipe_Pipe_obtainStreamingCallbackManager(graal_isolatethread_t* thread, tpipe_handle_t pipe_handle);
int TPipe_Pipe_configureStreamingCallbacksFromManager(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t manager_handle, int propagate_to_children, int propagate_to_reasoning);

/*============================================= P2PRegistry (Cycle 16) =====================================*/
/*  com.TTT.P2P.P2PRegistry is a Kotlin singleton — no handle is taken.    */
/*  Complex types (P2PDescriptor, P2PRequest, P2PResponse, trusted-registry*/
/*  sources) are exchanged as JSON via com.TTT.Util.serialize/deserialize. */
/*  Suspend methods are bridged with runBlocking so the C side stays sync. */

int TPipe_P2PRegistry_listClientAgentCount(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_getClientAgentNameAt(graal_isolatethread_t* thread, int index, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_getClientAgentJson(graal_isolatethread_t* thread, const char* agent_name, char* buffer, int* buffer_size);

/* Live view of P2PRegistry.requestTemplates. String-key operations cover the
 * normal agent-name path; key-handle operations preserve exact Any-key
 * equality for objects retained by another ABI handle. */
tpipe_handle_t TPipe_P2PRegistry_getRequestTemplatesHandle(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_requestTemplatesSize(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRegistry_requestTemplatesKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_P2PRegistry_requestTemplatesGetKeyHandleAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_P2PRegistry_requestTemplatesKeyHandleRelease(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRegistry_requestTemplatesGetStringJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_requestTemplatesPutStringJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* value);
int TPipe_P2PRegistry_requestTemplatesRemoveString(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_P2PRegistry_requestTemplatesClear(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRegistry_requestTemplatesContainsKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t key_handle);
tpipe_handle_t TPipe_P2PRegistry_requestTemplatesGetKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t key_handle);
int TPipe_P2PRegistry_requestTemplatesPutKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t key_handle, tpipe_handle_t value_handle);
int TPipe_P2PRegistry_requestTemplatesRemoveKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t key_handle);
int TPipe_P2PRegistry_requestTemplatesRelease(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRegistry_loadAgentsJson(graal_isolatethread_t* thread, const char* agents_json);
int TPipe_P2PRegistry_loadHostedAgentListingsJson(graal_isolatethread_t* thread, const char* listings_json, int replace_existing);
int TPipe_P2PRegistry_removeClientAgent(graal_isolatethread_t* thread, const char* agent_name);
int TPipe_P2PRegistry_clearClientAgents(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_registerAgentHandles(graal_isolatethread_t* thread, tpipe_handle_t agent_handle, tpipe_handle_t transport_handle, tpipe_handle_t descriptor_handle, tpipe_handle_t requirements_handle, int concurrency_mode_ordinal);
int TPipe_P2PRegistry_registerAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t agent_handle);
int TPipe_P2PRegistry_registerFactoryCallback(graal_isolatethread_t* thread, tpipe_callback_token_t factory_token, tpipe_handle_t transport_handle, tpipe_handle_t descriptor_handle, tpipe_handle_t requirements_handle);
int TPipe_P2PRegistry_removeAgentByTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t transport_handle);
int TPipe_P2PRegistry_removeAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t agent_handle);
int64_t TPipe_P2PRegistry_findAgentByNameHandle(graal_isolatethread_t* thread, const char* agent_name);
int TPipe_P2PRegistry_listGlobalAgentsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_listLocalAgentsJson(graal_isolatethread_t* thread, tpipe_handle_t container_handle, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_checkAgentRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t request_handle, tpipe_handle_t requirements_handle, tpipe_handle_t agent_handle, char* buffer, int* buffer_size);
int64_t TPipe_P2PRegistry_sendP2pRequest(graal_isolatethread_t* thread, tpipe_handle_t agent_request_handle, const char* http_auth_body, const char* p2p_auth_body, tpipe_handle_t template_handle, tpipe_handle_t return_address_handle);
int64_t TPipe_P2PRegistry_externalP2PCall(graal_isolatethread_t* thread, tpipe_handle_t request_handle);
int TPipe_P2PRegistry_clearGlobalAuthMechanism(graal_isolatethread_t* thread);

/*============================================= P2PRegistry trusted-registry refresh (Cycle 76) ===*/
/*  Lifecycle, registration, diagnostics, and manual-pull exports for the  */
/*  trusted hosted-registry sources.                                  */

int TPipe_P2PRegistry_startTrustedRegistryAutoRefresh(graal_isolatethread_t* thread, int64_t interval_ms);
int TPipe_P2PRegistry_stopTrustedRegistryAutoRefresh(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_isTrustedRegistryAutoRefreshRunning(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_addTrustedRegistrySource(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRegistry_executeP2pRequestJson(graal_isolatethread_t* thread, const char* request_json, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_getTrustedRegistrySourceCount(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_removeTrustedRegistrySource(graal_isolatethread_t* thread, const char* source_id);
int TPipe_P2PRegistry_getTrustedRegistrySourceIdsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_getTrustedRegistrySourceStatusesJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_getTrustedRegistryImportCollisionsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_listTrustedImportedAgentsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_P2PRegistry_pullTrustedRegistrySourcesJson(graal_isolatethread_t* thread, const char* source_ids_json);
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
int TPipe_P2PHostedRegistry_getListingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* listing_id, char* buffer, int* buffer_size);
int64_t TPipe_P2PHostedRegistry_getDescriptionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistry_setDescriptionHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_P2PHostedRegistry_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistry_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_P2PHostedRegistry_getRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistry_setRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/* P2PHostedRegistry store + policy (advanced standalone surface) */
int64_t TPipe_P2PHostedRegistryStore_create(graal_isolatethread_t* thread, const char* kind, const char* file_path);
int TPipe_P2PHostedRegistryStore_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PHostedRegistryStore_describeKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_P2PHostedRegistryPolicy_create(graal_isolatethread_t* thread, tpipe_handle_t settings_handle);
int TPipe_P2PHostedRegistryPolicy_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_P2PHostedRegistry_createAdvanced(graal_isolatethread_t* thread, const char* registry_name, const char* transport_address, tpipe_handle_t store_handle, tpipe_handle_t policy_handle);

/* TraceAutoExporter (per-path write-lock coordinator; the lambda overload
   holds the write closure on the C side via a registered VOID_STRING token). */
tpipe_handle_t TPipe_TraceAutoExporter_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_TraceAutoExporter_default(graal_isolatethread_t* thread);
int TPipe_TraceAutoExporter_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceAutoExporter_export(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* target_path, const char* report);
int TPipe_TraceAutoExporter_exportWithCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* target_path, const char* report, tpipe_callback_token_t callback_token);

/*============================================= P2PHostedRegistryClient (Cycle 296) =====================*/
/*  Full transport/client singleton surface. Request/query bodies and all   */
/*  structured results use JSON; transport is a retained P2P_TRANSPORT.    */

int TPipe_P2PHostedRegistryClient_getRegistryInfoJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_searchListingsJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* query_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_getRegistryStatusJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_getSearchFacetsJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* query_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_searchAgentListingsJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* query_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_searchGridNodeListingsJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* query_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_searchGridRegistryListingsJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* query_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_getListingJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* listing_id, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_publishListingJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* request_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_updateListingJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* request_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_renewListingJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* request_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_removeListingJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* request_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_moderateListingJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* request_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_listAuditRecordsJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* query_json, const char* auth_body, const char* transport_auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryClient_pullListingsToLocalRegistryJson(graal_isolatethread_t* thread, tpipe_handle_t transport_handle, const char* query_json, const char* auth_body, const char* transport_auth_body, int replace_existing, char* buffer, int* buffer_size);

/*============================================= P2PHostedRegistryTools (Cycle 297) =====================*/
/*  PCP-facing helpers preserve the same hosted-registry functions with an  */
/*  address/method input shape and JSON results.                              */

int TPipe_P2PHostedRegistryTools_getStatusJson(graal_isolatethread_t* thread, const char* transport_address, int transport_method_ordinal, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_searchListingsJson(graal_isolatethread_t* thread, const char* transport_address, int transport_method_ordinal, const char* query_json, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_searchAgentListingsJson(graal_isolatethread_t* thread, const char* transport_address, int transport_method_ordinal, const char* query_json, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_getFacetsJson(graal_isolatethread_t* thread, const char* transport_address, int transport_method_ordinal, const char* query_json, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_getListingJson(graal_isolatethread_t* thread, const char* transport_address, const char* listing_id, int transport_method_ordinal, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_listTrustedGridRegistriesJson(graal_isolatethread_t* thread, const char* transport_address, int transport_method_ordinal, const char* query_json, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_listAuditJson(graal_isolatethread_t* thread, const char* transport_address, int transport_method_ordinal, const char* query_json, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_getTrustedSourceStatusJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_publishListingJson(graal_isolatethread_t* thread, const char* transport_address, const char* listing_json, int64_t requested_lease_seconds, int replace_existing, int transport_method_ordinal, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_renewListingJson(graal_isolatethread_t* thread, const char* transport_address, const char* listing_id, const char* lease_id, int64_t requested_lease_seconds, int transport_method_ordinal, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_removeListingJson(graal_isolatethread_t* thread, const char* transport_address, const char* listing_id, const char* lease_id, int transport_method_ordinal, const char* auth_body, char* buffer, int* buffer_size);
int TPipe_P2PHostedRegistryTools_registerAndEnable(graal_isolatethread_t* thread, tpipe_handle_t context_handle, int allow_write_tools);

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

/*============================================= PcpResponseParser (ABI-Modern) ============================*/

tpipe_handle_t TPipe_PcpResponseParser_create(graal_isolatethread_t* thread);
int TPipe_PcpResponseParser_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpResponseParser_extractPcpRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* response, char* buffer, int* buffer_size);
int TPipe_PcpResponseParser_validatePcpRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_PcpResponseParser_determineTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request);

/*============================================= PCP execution classes (ABI-Modern) =====================*/

tpipe_handle_t TPipe_FunctionInvoker_create(graal_isolatethread_t* thread);
int TPipe_FunctionInvoker_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_FunctionInvoker_invokeNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* arguments_json, char* buffer, int* buffer_size);
int TPipe_FunctionInvoker_invokeFunctionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t function_handle, const char* arguments_json, char* buffer, int* buffer_size);
int TPipe_FunctionInvoker_validateParametersJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* signature_json, const char* arguments_json, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_PcpFunctionHandler_create(graal_isolatethread_t* thread);
int TPipe_PcpFunctionHandler_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpFunctionHandler_executeRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, char* buffer, int* buffer_size);
int TPipe_PcpFunctionHandler_handleFunctionRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, char* buffer, int* buffer_size);
int TPipe_PcpFunctionHandler_getStoredReturnValueJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_PcpFunctionHandler_clearStoredReturnValues(graal_isolatethread_t* thread, tpipe_handle_t handle);

tpipe_handle_t TPipe_PcpExecutionDispatcher_create(graal_isolatethread_t* thread);
int TPipe_PcpExecutionDispatcher_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpExecutionDispatcher_executeRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, char* buffer, int* buffer_size);
int TPipe_PcpExecutionDispatcher_executeRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* requests, tpipe_handle_t context_handle, char* buffer, int* buffer_size);

/*============================================= CommandSecurityManager (ABI-Modern) ======================*/

tpipe_handle_t TPipe_CommandSecurityManager_create(graal_isolatethread_t* thread);
int TPipe_CommandSecurityManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CommandSecurityManager_setClassificationJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* command, const char* classification);
int TPipe_CommandSecurityManager_getClassificationJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* command, char* buffer, int* buffer_size);
int TPipe_CommandSecurityManager_validateCommandJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* command, const char* allowed_commands, const char* max_security_level);
int TPipe_CommandSecurityManager_sanitizeArgumentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* arguments, char* buffer, int* buffer_size);
int TPipe_CommandSecurityManager_checkPathPermissionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, const char* permissions);
int TPipe_CommandSecurityManager_detectCommandInjection(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* input);
int TPipe_CommandSecurityManager_detectCommandInjectionWithPolicy(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* input, int allow_shell_input);
int TPipe_CommandSecurityManager_validateSessionAccess(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* session_id, const char* user_id);
int TPipe_CommandSecurityManager_validateBufferAccessJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, const char* permissions);
int TPipe_CommandSecurityManager_sanitizeSessionInput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* input, int max_length, char* buffer, int* buffer_size);
int TPipe_CommandSecurityManager_sanitizeSessionInputWithOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* input, int max_length, int preserve_control_bytes, char* buffer, int* buffer_size);
int TPipe_CommandSecurityManager_checkResourceLimitsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* session_id, char* buffer, int* buffer_size);
int TPipe_CommandSecurityManager_getCommandsBySecurityLevelJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* max_security_level, char* buffer, int* buffer_size);

/*============================================= Language security managers (ABI-Modern) =================*/
tpipe_handle_t TPipe_HttpSecurityManager_create(graal_isolatethread_t* thread);
int TPipe_HttpSecurityManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HttpSecurityManager_setLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* level);
int TPipe_HttpSecurityManager_setConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config);
int TPipe_HttpSecurityManager_getConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HttpSecurityManager_validateRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* options, char* buffer, int* buffer_size);
int TPipe_HttpSecurityManager_validateUrlJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* url, const char* allowed_hosts, char* buffer, int* buffer_size);
int TPipe_HttpSecurityManager_checkSsrfJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* url, char* buffer, int* buffer_size);
int TPipe_HttpSecurityManager_validateHeadersJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* headers, char* buffer, int* buffer_size);
int TPipe_HttpSecurityManager_sanitizeBody(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* body, const char* content_type, char* buffer, int* buffer_size);
int TPipe_HttpSecurityManager_generateAuthHeadersJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* auth_type, const char* credentials, char* buffer, int* buffer_size);
int TPipe_HttpSecurityManager_validateAuthenticationJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* auth_type, const char* credentials, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_JavaScriptSecurityManager_create(graal_isolatethread_t* thread);
int TPipe_JavaScriptSecurityManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JavaScriptSecurityManager_validateRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* script, const char* context, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_KotlinSecurityManager_create(graal_isolatethread_t* thread);
int TPipe_KotlinSecurityManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_KotlinSecurityManager_validateRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* script, const char* context, const char* pcp_context, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_PythonSecurityManager_create(graal_isolatethread_t* thread);
int TPipe_PythonSecurityManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PythonSecurityManager_setLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* level);
int TPipe_PythonSecurityManager_setConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config);
int TPipe_PythonSecurityManager_getConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonSecurityManager_validateRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* script, const char* context, char* buffer, int* buffer_size);

/*============================================= StdioBufferManager (ABI-Modern) =========================*/
tpipe_handle_t TPipe_StdioBufferManager_create(graal_isolatethread_t* thread);
int TPipe_StdioBufferManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_StdioBufferManager_createBuffer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* session_id);
tpipe_handle_t TPipe_StdioBufferManager_ensureBuffer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, const char* session_id, int max_size_bytes);
int TPipe_StdioBufferManager_appendToBufferJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, const char* data, const char* direction, const char* metadata, tpipe_handle_t context_handle, const char* permissions);
int TPipe_StdioBufferManager_appendToBufferLegacy(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, const char* data, const char* direction, const char* metadata);
tpipe_handle_t TPipe_StdioBufferManager_getBuffer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, tpipe_handle_t context_handle, const char* permissions);
tpipe_handle_t TPipe_StdioBufferManager_getBufferLegacy(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id);
int TPipe_StdioBufferManager_searchBufferJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, const char* pattern, tpipe_handle_t context_handle, char* buffer, int* buffer_size);
int TPipe_StdioBufferManager_searchBufferLegacyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, const char* pattern, char* buffer, int* buffer_size);
int TPipe_StdioBufferManager_saveBuffer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, const char* file_path);
tpipe_handle_t TPipe_StdioBufferManager_loadBuffer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* file_path);
int TPipe_StdioBufferManager_clearBuffer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id);
int TPipe_StdioBufferManager_removeBuffer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id);
int TPipe_StdioBufferManager_getBufferStatsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* buffer_id, char* buffer, int* buffer_size);

/*============================================= StdioSessionManager (ABI-Modern) =========================*/
int TPipe_StdioSessionManager_createJson(graal_isolatethread_t* thread, const char* command, const char* args, const char* owner_id, const char* working_directory, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_getJson(graal_isolatethread_t* thread, const char* session_id, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_listActiveJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_sendInputJson(graal_isolatethread_t* thread, const char* session_id, const char* input, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_readOutput(graal_isolatethread_t* thread, const char* session_id, int64_t timeout_ms, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_close(graal_isolatethread_t* thread, const char* session_id);
int TPipe_StdioSessionManager_listActiveIdsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_createExJson(graal_isolatethread_t* thread, const char* command, const char* args, const char* owner_id, const char* working_directory, int merge_stderr, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_sendInputExJson(graal_isolatethread_t* thread, const char* session_id, const char* input, int append_newline, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_drainStderr(graal_isolatethread_t* thread, const char* session_id, char* buffer, int* buffer_size);
int TPipe_StdioSessionManager_destroyProcessTree(graal_isolatethread_t* thread, tpipe_handle_t process_handle, int64_t grace_ms);

/*============================================= ReturnValueHandler (ABI-Modern) ==========================*/
tpipe_handle_t TPipe_ReturnValueHandler_create(graal_isolatethread_t* thread);
int TPipe_ReturnValueHandler_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ReturnValueHandler_storeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* value, char* buffer, int* buffer_size);
int TPipe_ReturnValueHandler_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_ReturnValueHandler_toContextEntryJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* value, char* buffer, int* buffer_size);
int TPipe_ReturnValueHandler_getAllJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ReturnValueHandler_clear(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_ReturnValueHandler_clearAll(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ReturnValueHandler_has(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_ReturnValueHandler_getStoredKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*============================================= PythonPlatformManager (ABI-Modern) =======================*/
tpipe_handle_t TPipe_PythonPlatformManager_create(graal_isolatethread_t* thread);
int TPipe_PythonPlatformManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PythonPlatformManager_detectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PythonPlatformManager_buildCommandJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* executable, const char* script, const char* working_directory, char* buffer, int* buffer_size);
int TPipe_PythonPlatformManager_validateExecutable(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* executable);
int TPipe_PythonPlatformManager_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* executable, char* buffer, int* buffer_size);

/*============================================= PcpInstructionGenerator (ABI-Modern) ====================*/
int TPipe_PcpInstructionGenerator_generateKotlin(graal_isolatethread_t* thread, const char* kotlin_context, tpipe_handle_t pcp_context_handle, char* buffer, int* buffer_size);
int TPipe_PcpInstructionGenerator_generateKotlinGuide(graal_isolatethread_t* thread, const char* kotlin_context, char* buffer, int* buffer_size);
int TPipe_PcpInstructionGenerator_generatePython(graal_isolatethread_t* thread, const char* python_context, tpipe_handle_t pcp_context_handle, char* buffer, int* buffer_size);
int TPipe_PcpInstructionGenerator_generatePythonGuide(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_PcpInstructionGenerator_generateJavaScript(graal_isolatethread_t* thread, const char* javascript_context, tpipe_handle_t pcp_context_handle, char* buffer, int* buffer_size);
int TPipe_PcpInstructionGenerator_generateJavaScriptGuide(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

/*============================================= PCP executors (ABI-Modern) ==============================*/
tpipe_handle_t TPipe_StdioExecutor_create(graal_isolatethread_t* thread);
int TPipe_StdioExecutor_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StdioExecutor_executeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_HttpExecutor_create(graal_isolatethread_t* thread);
int TPipe_HttpExecutor_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HttpExecutor_setSecurityLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_HttpExecutor_setSecurityConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config);
int TPipe_HttpExecutor_executeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_PythonExecutor_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_PythonExecutor_createWithThreadPool(graal_isolatethread_t* thread, tpipe_handle_t pool_handle);
int TPipe_PythonExecutor_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PythonExecutor_setSecurityLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PythonExecutor_setSecurityConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config);
int TPipe_PythonExecutor_allowImportsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* imports);
int TPipe_PythonExecutor_allowFunctionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* functions);
int TPipe_PythonExecutor_allowPatternsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* patterns);
int TPipe_PythonExecutor_executeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_KotlinExecutor_create(graal_isolatethread_t* thread);
int TPipe_KotlinExecutor_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_KotlinExecutor_registerBindingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* value, const char* description);
int TPipe_KotlinExecutor_executeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_JavaScriptExecutor_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_JavaScriptExecutor_createWithThreadPool(graal_isolatethread_t* thread, tpipe_handle_t pool_handle);
int TPipe_JavaScriptExecutor_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JavaScriptExecutor_executeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, char* buffer, int* buffer_size);

int TPipe_PcpStdioHost_runOnce(graal_isolatethread_t* thread);
int TPipe_PcpStdioHost_runLoop(graal_isolatethread_t* thread);

tpipe_handle_t TPipe_SubprocessOutputCapture_startProcessJson(graal_isolatethread_t* thread, const char* command, const char* working_directory);
int TPipe_SubprocessOutputCapture_captureJson(graal_isolatethread_t* thread, tpipe_handle_t process_handle, int64_t timeout_ms, int max_in_memory_bytes, char* buffer, int* buffer_size);
int TPipe_SubprocessOutputCapture_releaseProcess(graal_isolatethread_t* thread, tpipe_handle_t process_handle);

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
int TPipe_PcpThreadPool_shutdown(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PcpThreadPool_submitCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t callback_token);

/*============================================= PcpFuture ===========================================*/

int TPipe_PcpFuture_getString(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t timeout_millis, char* buffer, int* buffer_size);
int TPipe_PcpFuture_cancel(graal_isolatethread_t* thread, tpipe_handle_t handle, int may_interrupt_if_running);
int TPipe_PcpFuture_isDone(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpFuture_isCancelled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpFuture_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
/* Named TraceSink observers are synchronous and receive a JSON envelope with
 * `traceId` and `event`. Register the callback with
 * TPIPE_CALLBACK_KIND_THROWABLE_STRING_VOID (34): its temporary Throwable
 * handle preserves TraceEvent.error (zero means no error), and the JSON byte
 * span is valid only until the callback returns. Copy data that must outlive
 * the callback. Remove/clear the sink before unregistering its callback token. */
int TPipe_PipeTracer_registerSink(graal_isolatethread_t* thread, const char* name, tpipe_callback_token_t callback_token);
int TPipe_PipeTracer_removeSink(graal_isolatethread_t* thread, const char* name);
int TPipe_PipeTracer_clearSinks(graal_isolatethread_t* thread);
int TPipe_PipeTracer_getTraceEventCount(graal_isolatethread_t* thread, const char* pipeline_id);
int TPipe_PipeTracer_getTraceEventJson(graal_isolatethread_t* thread, const char* pipeline_id, int index, char* buffer, int* buffer_size);
int TPipe_PipeTracer_getAllTracesJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

/*============================================= PipeTracer addEvent + replaceTrace (Cycle 77) ===*/
/*  2 new exports. Lets the C side append a single trace event or */
/*  replace the whole event list for a pipeline.                   */

int TPipe_PipeTracer_addEventJson(graal_isolatethread_t* thread, const char* pipeline_id, const char* event_json);
int TPipe_PipeTracer_replaceTraceJson(graal_isolatethread_t* thread, const char* pipeline_id, const char* events_json);
int TPipe_PipeTracer_mergeTraceJson(graal_isolatethread_t* thread, const char* pipeline_id, const char* events_json);
int TPipe_PipeTracer_exportTrace(graal_isolatethread_t* thread, const char* pipeline_id, int format_ordinal, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_PipeTracer_getFailureAnalysis(graal_isolatethread_t* thread, const char* pipeline_id);
int TPipe_TraceStream_bubbleMerge(graal_isolatethread_t* thread, const char* handles_json);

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
int64_t TPipe_Pipe_getStallMinSilenceMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setStallMinSilenceMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value);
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
int TPipe_Manifold_hasP2P(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pipeline_handle);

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
int64_t TPipe_Junction_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

/* ABI-Modern: complete DistributionGrid bootstrap and local-peer mutators. */
int TPipe_DistributionGrid_addBootstrapRegistry(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t advertisement_handle);
int TPipe_DistributionGrid_addBootstrapCatalogSource(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t source_handle);
int TPipe_DistributionGrid_removeBootstrapCatalogSource(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* source_id);
int TPipe_DistributionGrid_removeBootstrapRegistry(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* registry_id);
int TPipe_DistributionGrid_replacePeer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* peer_key, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_DistributionGrid_setRouterHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_DistributionGrid_setWorkerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t component_handle, const char* descriptor_json, const char* requirements_json);
int TPipe_DistributionGrid_setSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
tpipe_handle_t TPipe_DistributionGrid_getSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_setDurableStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t store_handle);
int TPipe_DistributionGrid_setRegistryMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t metadata_handle);
tpipe_handle_t TPipe_DistributionGrid_getRegistryMetadataMethodHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_setTrustVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t verifier_handle);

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

int TPipe_PipeTimeoutManager_startTracking(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t timeout_ms);
int TPipe_PipeTimeoutManager_stopTracking(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_isTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_clearTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_getRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_incrementRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_clearRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_getStallRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_incrementStallRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_clearStallRetryCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PipeTimeoutManager_shutdown(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_PipeTimeoutManager_handleTimeoutSignal(graal_isolatethread_t* thread, tpipe_handle_t pipe_handle, tpipe_handle_t content_handle);
/* throwable_handle must remain live for this call (for example, inside its C callback).
 * The returned content handle owns a releasable reference, even when it aliases content_handle. */
tpipe_handle_t TPipe_PipeTimeoutManager_handleExceptionSignal(graal_isolatethread_t* thread, tpipe_handle_t pipe_handle, tpipe_handle_t content_handle, tpipe_handle_t throwable_handle);
tpipe_handle_t TPipe_PipeTimeoutManager_handleStallSignal(graal_isolatethread_t* thread, tpipe_handle_t pipe_handle, tpipe_handle_t content_handle, const char* event_json);

/*============================================= Pipe killSwitch (Cycle 26) ==================================*/
/*  Pipe.killSwitch is a @Serializable KillSwitch data class. JSON covers  */
/*  the token limits; bind onTripped separately with the generic           */
/*  P2PInterface callback-token entrypoint below.                          */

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
int64_t TPipe_Pipe_getPipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setPipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value_ms);
int TPipe_Pipe_getEnablePipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setEnablePipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_Pipe_getApplyTimeoutRecursively(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setApplyTimeoutRecursively(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_Pipe_setStreamingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_Pipe_getStreamingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int TPipe_PumpStation_getMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PumpStation_clearMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_pullMetaPageKeysIntoPumpStationMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_PumpStation_enableSafePruneStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* strategy_name);
int TPipe_PumpStation_disableSafePruneStrategy(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* strategy_name);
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
int TPipe_PumpStation_setPreInitAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setPathSafetyAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setJudgeAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setDispatchAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setInterventionAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setHealthAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setLorebookAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setGoalAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
int TPipe_PumpStation_setPostGoalAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);
tpipe_handle_t TPipe_PumpStation_getJudgeAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getDispatchAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int64_t TPipe_Splitter_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);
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

int TPipe_Pipe_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_Pipeline_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_Manifold_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_Junction_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_DistributionGrid_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_Connector_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_MultiConnector_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_Splitter_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_PumpStation_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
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
 *  The binaryEncoder field (BpeEncoder interface) is bound through the
 *  callback-token entry points below; the adapter preserves the original
 *  Dictionary.countBinaryTokens contract. */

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
/* LoreBookTokenAccounting: 0=ValueOnly, 1=SerializedEntry, 2=FullContextSerialized. Invalid ordinals return -5. */
int TPipe_TruncationSettings_getLoreBookTokenAccounting(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setLoreBookTokenAccounting(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_TruncationSettings_getBinaryTokenEstimation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setBinaryTokenEstimation(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

int TPipe_TruncationSettings_getDictionaryLocale(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationSettings_setDictionaryLocale(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TruncationSettings_getDictionaryPath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TruncationSettings_setDictionaryPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

int TPipe_TruncationSettings_getBinaryEncoderThresholdBytes(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setBinaryEncoderThresholdBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
/* BPE encoder callbacks return the token count for each UTF-8 chunk. */
int TPipe_TruncationSettings_hasBinaryEncoder(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TruncationSettings_setBinaryEncoderCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_TruncationSettings_clearBinaryEncoderCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int TPipe_Content_getMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_setMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Content_clearMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Content_getCurrentPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_setCurrentPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pipe_handle);
int TPipe_Content_addText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Content_terminate(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_interupt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_repeat(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_isEmpty(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_hasBinaryContent(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_shouldTerminate(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_skipToNextPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_skipReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_terminateAndPassPipeline(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_jumpToPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* pipe_name);
int TPipe_Content_getJumpToPipe(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Content_clearJumpToPipe(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Content_copyMultimodal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_saveSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Content_getSnapshotHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_deleteSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Content_merge(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t other_handle);
int TPipe_Content_setTodoTaskNumber(graal_isolatethread_t* thread, tpipe_handle_t handle, int task_number);
int TPipe_Content_setDistributionGridDirectiveHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t directive_handle);
/* Returns a retained handle for the live directive. Every non-zero result
 * must be released by the caller with TPipe_DistributionGridDirective_release. */
tpipe_handle_t TPipe_Content_getDistributionGridDirectiveHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int TPipe_DistributionGrid_setRpcTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t millis);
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
int TPipe_ContextBank_emplaceModeJson(graal_isolatethread_t* thread, const char* key, const char* context_json, int mode_ordinal, int skip_remote);
int TPipe_ContextBank_todoListExists(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_deleteTodoList(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextBank_getPagedTodoListJson(graal_isolatethread_t* thread, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_emplaceTodoListModeJson(graal_isolatethread_t* thread, const char* key, const char* todo_list_json, int mode_ordinal, int allow_updates_only, int allow_completions_only, int skip_remote);
int TPipe_ContextBank_getBankedContextWindowJsonWithCopy(graal_isolatethread_t* thread, int copy, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_ContextBank_getBankedContextReferenceHandle(graal_isolatethread_t* thread);
int TPipe_ContextBank_enableRemoteHosting(graal_isolatethread_t* thread, int port);
int TPipe_ContextBank_connectToRemoteMemory(graal_isolatethread_t* thread, const char* url, const char* token, int use_globally);
int TPipe_ContextBank_fetchMergeSaveRemoteContextJson(graal_isolatethread_t* thread, const char* key, const char* local_context_json, char* buffer, int* buffer_size);
int TPipe_ContextBank_emplaceWithMutexModeJson(graal_isolatethread_t* thread, const char* key, const char* context_json, int mode_ordinal, int skip_remote);
int TPipe_ContextBank_copyBankedContextWindowJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ContextBank_emplaceSuspendModeJson(graal_isolatethread_t* thread, const char* key, const char* context_json, int mode_ordinal, int skip_remote, int use_write_back);
int TPipe_ContextBank_emplaceWithMutexJson(graal_isolatethread_t* thread, const char* key, const char* context_json, int persist_to_disk, int skip_remote);
int TPipe_ContextBank_deletePersistingBankKeySuspend(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextBank_updateBankedContextSuspendJson(graal_isolatethread_t* thread, const char* context_json);
int TPipe_ContextBank_swapBankSuspend(graal_isolatethread_t* thread, const char* key, int copy);
int TPipe_ContextBank_getContextFromBankSuspendJson(graal_isolatethread_t* thread, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_getPagedTodoListSuspendJson(graal_isolatethread_t* thread, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_emplaceTodoListSuspendJson(graal_isolatethread_t* thread, const char* key, const char* todo_list_json, int mode_ordinal, int allow_updates_only, int allow_completions_only, int skip_remote);
int TPipe_ContextBank_getPageKeysJsonWithSkipRemote(graal_isolatethread_t* thread, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_getTodoListKeysJsonWithSkipRemote(graal_isolatethread_t* thread, int skip_remote, char* buffer, int* buffer_size);
/* ContextAccess root-scope issuance and metadata administration are trusted-host APIs.
 * Do not make them available to agent-callable or PCP-exposed functions. Scope handles
 * are immutable and must be released with TPipe_ContextAccess_releaseScope. */
tpipe_handle_t TPipe_ContextAccess_issueRootScopeJson(graal_isolatethread_t* thread, const char* principal_id, const char* rights_json, int enforcement_mode_ordinal);
tpipe_handle_t TPipe_ContextAccess_attenuateScopeJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* requested_rights_json);
/* Resource-aware attenuation calls the trusted host callback synchronously as
 * int32_t fn(uint64_t user_data, const char* resource_id, size_t resource_len,
 *            const char* boundary_id, size_t boundary_len) (kind 28).
 * Unknown/error callback results are denied. The callback is not retained. */
tpipe_handle_t TPipe_ContextAccess_attenuateScopeForResourcesJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* requested_rights_json, tpipe_callback_token_t resolver_callback_token);
int TPipe_ContextAccess_getScopeJson(graal_isolatethread_t* thread, tpipe_handle_t scope, char* buffer, int* buffer_size);
int TPipe_ContextAccess_releaseScope(graal_isolatethread_t* thread, tpipe_handle_t scope);
int TPipe_ContextAccess_setUnscopedPolicy(graal_isolatethread_t* thread, int policy_ordinal);
int TPipe_ContextAccess_getUnscopedPolicy(graal_isolatethread_t* thread);
/* Local saved-page handles pin one root directory. A null root selects
 * TPipeConfig's LoreBook directory. Relative page paths are checked against
 * that root by the existing JVM implementation, including symlink and
 * revision validation. Read/list/metadata operations return JSON and use the
 * standard null-buffer size-query protocol. Mutation operations execute once
 * and return TPIPE_SAVED_PAGE_*; replace writes the new 64-character revision
 * plus NUL to a caller-provided 65-byte buffer. Invalid/failure diagnostics are
 * available through TPipe_getLastError. Releasing a handle never deletes files. */
tpipe_handle_t TPipe_LocalContextPersistence_create(graal_isolatethread_t* thread, const char* root_path);
int TPipe_LocalContextPersistence_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LocalContextPersistence_getNamespaceRoot(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LocalContextPersistence_listSavedPagesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LocalContextPersistence_listSavedPagesPageJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* query, int page, int page_size, char* buffer, int* buffer_size);
int TPipe_LocalContextPersistence_metadataForSavedPageJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* relative_path, char* buffer, int* buffer_size);
int TPipe_LocalContextPersistence_readSavedPageJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* relative_path, char* buffer, int* buffer_size);
int TPipe_LocalContextPersistence_revisionForSavedPageJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* relative_path, char* buffer, int* buffer_size);
int TPipe_LocalContextPersistence_replaceSavedPage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* relative_path, const char* expected_revision, const char* raw_json, char new_revision[TPIPE_SAVED_PAGE_REVISION_BUFFER_SIZE]);
int TPipe_LocalContextPersistence_deleteSavedPage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* relative_path, const char* expected_revision);
/* Optional capabilities accepted by setBackendCallbackWithCapabilities. The
 * original setBackendCallback entrypoint remains base-interface only. */
#define TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_RESOURCE_METADATA (1u << 0)
#define TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_QUERY             (1u << 1)
#define TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_LOCK              (1u << 2)
#define TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_ALL \
    (TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_RESOURCE_METADATA | \
     TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_QUERY | \
     TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_LOCK)

/* Install an optional process-wide ContextPersistenceBackend implemented by
 * a host STRING_STRING_CALLBACK (kind 11). The token remains owned by the C
 * host; clear/replace the backend before unregistering its callback. Each call
 * synchronously passes one UTF-8 JSON request and expects a malloc-owned UTF-8
 * JSON response (released with the callback registration's result deallocator).
 * Base requests cover get/put/delete/list for ContextWindow and TodoList. Key
 * operations include "key"; puts include serialized "value". Successful
 * responses use {"ok":true,"result":...}; failures use
 * {"ok":false,"error":"message"}. Null, malformed, or mistyped results
 * throw through the normal TPipe persistence path rather than becoming misses.
 * Optional metadata calls use enum-name "kind" and "key"; put adds "value";
 * resourceExists returns boolean or null (unknown). Query requests include
 * key/query/minWeight/requiredKeys/aliasKeys/extractRegex, or key/text for
 * trigger simulation. Lock calls include key, lockState, or serialized
 * LockRequest in "request". Opt-in results retain their JVM shapes: metadata
 * object/null, bool/null for existence, query-result/string arrays, booleans,
 * and null for void methods. Unknown capability bits are rejected. Backend id
 * is UTF-8 and may be empty. getBackendIdJson writes JSON string or null with
 * the standard size-query protocol. All routes are in the memory feature group. */
int TPipe_ContextPersistenceRegistry_setBackendCallback(graal_isolatethread_t* thread, tpipe_callback_token_t callback_token, const char* backend_id);
int TPipe_ContextPersistenceRegistry_setBackendCallbackWithCapabilities(graal_isolatethread_t* thread, tpipe_callback_token_t callback_token, const char* backend_id, int capability_flags);
int TPipe_ContextPersistenceRegistry_getBackendIdJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ContextPersistenceRegistry_clearBackend(graal_isolatethread_t* thread);
/* Rights JSON fields: readableResources, writableResources, creatableResources,
 * deletableResources, enumerableResources (arrays of {"resource":"id"} or
 * {"boundary":"id"}), plus optional boolean delegable. */
int TPipe_ContextBank_registerResourceMetadataJson(graal_isolatethread_t* thread, const char* key, const char* metadata_json);
int TPipe_ContextBank_getResourceMetadataJson(graal_isolatethread_t* thread, const char* key, int resource_kind_ordinal, char* buffer, int* buffer_size);
int TPipe_ContextBank_deleteResourceMetadata(graal_isolatethread_t* thread, const char* key, int resource_kind_ordinal);
int TPipe_ContextBank_getContextFromBankScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_getBankedContextScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, int copy, char* buffer, int* buffer_size);
int TPipe_ContextBank_updateBankedContextScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* context_json);
int TPipe_ContextBank_swapBankScoped(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, int copy);
int TPipe_ContextBank_createContextWindowScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, const char* metadata_json, const char* context_json, int mode_ordinal, int skip_remote);
int TPipe_ContextBank_emplaceSuspendModeScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, const char* context_json, int mode_ordinal, int skip_remote, int use_write_back);
int TPipe_ContextBank_deleteContextWindowScoped(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, int skip_remote);
int TPipe_ContextBank_getPageKeysScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_getPagedTodoListScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_emplaceTodoListSuspendScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, const char* todo_list_json, int mode_ordinal, int allow_updates_only, int allow_completions_only, int skip_remote);
int TPipe_ContextBank_createTodoListScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, const char* metadata_json, const char* todo_list_json, int mode_ordinal, int skip_remote);
int TPipe_ContextBank_deleteTodoListScoped(graal_isolatethread_t* thread, tpipe_handle_t scope, const char* key, int skip_remote);
int TPipe_ContextBank_getTodoListKeysScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope, int skip_remote, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_ContextBank_getSwapMutexHandle(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_ContextBank_getBankMutexHandle(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_ContextBank_getTodoMutexHandle(graal_isolatethread_t* thread);
int TPipe_ContextBankMutex_isLocked(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ContextBankMutex_tryLock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_ContextBankMutex_lock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_ContextBankMutex_unlock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_ContextBankMutex_holdsLock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_ContextBankMutex_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ContextBank_deletePersistingBankKeyWithMutex(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextBank_evictFromMemoryWithMutex(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_evictAllFromMemoryWithMutex(graal_isolatethread_t* thread);
int TPipe_ContextBank_configureCachePolicySuspendJson(graal_isolatethread_t* thread, const char* cache_policy_json);
int TPipe_ContextBank_clearCacheSuspend(graal_isolatethread_t* thread);
int TPipe_ContextBank_setStorageModeWithMutex(graal_isolatethread_t* thread, const char* key, int mode_ordinal);
int TPipe_ContextBank_updateBankedContextWithMutexJson(graal_isolatethread_t* thread, const char* context_json);
int TPipe_ContextBank_swapBankWithMutex(graal_isolatethread_t* thread, const char* key, int copy);
int TPipe_ContextBank_getContextFromBankWithMutexJson(graal_isolatethread_t* thread, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_getPagedTodoListWithMutexJson(graal_isolatethread_t* thread, const char* key, int copy, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_getPageKeysSuspendJson(graal_isolatethread_t* thread, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_getTodoListKeysSuspendJson(graal_isolatethread_t* thread, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextBank_evictTodoListFromMemoryWithMutex(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_evictAllTodoListsFromMemoryWithMutex(graal_isolatethread_t* thread);
/* ContextWindow mutation callbacks use HANDLE_VOID_CALLBACK (kind 24). The
 * callback receives a transient CONTEXT_WINDOW handle valid for the duration
 * of the callback; JVM ContextBank locking, copying, persistence, and remote
 * behavior remain authoritative. */
int TPipe_ContextBank_withContextWindowReference(graal_isolatethread_t* thread, const char* key, int skip_remote, uint64_t token);
int TPipe_ContextBank_mutateContextWindow(graal_isolatethread_t* thread, const char* key, int mode_ordinal, int skip_remote, uint64_t token);
int TPipe_ContextBank_emplaceWithMutexTodoListJson(graal_isolatethread_t* thread, const char* key, const char* todo_list_json, int allow_updates_only, int allow_completions_only, int persist_to_disk, int skip_remote);
/* ContextBank callback bridge. Retrieval uses STRING_STRING_CALLBACK (kind 11)
 * and returns ContextWindow JSON. Write-back uses BOOL_STRING_CALLBACK (kind 8)
 * and receives {"key":"...","context":<ContextWindow JSON>}. */
int TPipe_ContextBank_registerRetrievalFunction(graal_isolatethread_t* thread, const char* key, uint64_t token);
int TPipe_ContextBank_removeRetrievalFunction(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_clearRetrievalFunctions(graal_isolatethread_t* thread);
int TPipe_ContextBank_registerWriteBackFunction(graal_isolatethread_t* thread, const char* key, uint64_t token);
int TPipe_ContextBank_removeWriteBackFunction(graal_isolatethread_t* thread, const char* key);
int TPipe_ContextBank_clearWriteBackFunctions(graal_isolatethread_t* thread);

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
int TPipe_PumpStation_setMemoryUpdateTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value);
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
int64_t TPipe_PumpStation_getMemoryUpdateTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
/*
 * Each direct agentHandle in the JSON is the raw 64-bit value of a shared,
 * interned typed handle; it adds no retain/reference count. Duplicate raw
 * values are one handle and must be released at most once after all uses end.
 * The JSON encodes the raw bits as a signed decimal integer when bit 63 is
 * set; parse without losing the 64-bit pattern before using it as a handle.
 * Returns -6 with no JSON output and no newly allocated handles if the full
 * slot list cannot fit the live handle table; returns -5 with the size output
 * cleared and no newly allocated handles if the JSON exceeds maxStringLength.
 */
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

/* Complete ContextLock overloads and live lockMutex property. */
int TPipe_ContextLock_addLockFull(graal_isolatethread_t* thread, const char* key, const char* page_keys, int is_page_key, int lock_state, uint64_t callback_token, int skip_remote);
int TPipe_ContextLock_addLockSuspend(graal_isolatethread_t* thread, const char* key, const char* page_keys, int is_page_key, int lock_state, uint64_t callback_token, int skip_remote);
int TPipe_ContextLock_addLockWithMutex(graal_isolatethread_t* thread, const char* key, const char* page_keys, int is_page_key, int lock_state, uint64_t callback_token, int skip_remote);
int TPipe_ContextLock_removeLockWithSkipRemote(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextLock_removeLockSuspend(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextLock_removeLockWithMutex(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextLock_setKeyBundleState(graal_isolatethread_t* thread, const char* key, int locked, int skip_remote);
int TPipe_ContextLock_setKeyBundleStateSuspend(graal_isolatethread_t* thread, const char* key, int locked, int skip_remote);
int TPipe_ContextLock_setKeyBundleStateWithMutex(graal_isolatethread_t* thread, const char* key, int locked, int skip_remote);
int TPipe_ContextLock_isKeyLockedSuspend(graal_isolatethread_t* thread, const char* key, int skip_remote);
int TPipe_ContextLock_isPageLockedSuspend(graal_isolatethread_t* thread, const char* page_key, int skip_remote);
int TPipe_ContextLock_getLockedKeysForContextJson(graal_isolatethread_t* thread, tpipe_handle_t context_handle, const char* page_key, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextLock_getLockKeysJsonWithSkipRemote(graal_isolatethread_t* thread, int skip_remote, char* buffer, int* buffer_size);
int TPipe_ContextLock_getLockKeysSuspendJson(graal_isolatethread_t* thread, int skip_remote, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_ContextLock_getLockMutexHandle(graal_isolatethread_t* thread);
int TPipe_ContextLockMutex_isLocked(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ContextLockMutex_tryLock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_ContextLockMutex_lock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_ContextLockMutex_unlock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_ContextLockMutex_holdsLock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_ContextLockMutex_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*============================================= MetadataBank ================================================*/
/* Process-singleton arbitrary metadata pages. JSON is transport only; the
 * JVM MetadataBank remains authoritative for map mutation and inspection. */
int TPipe_MetadataBank_setMetaJson(graal_isolatethread_t* thread, const char* key, const char* value_json);
int TPipe_MetadataBank_setMetaSuspendJson(graal_isolatethread_t* thread, const char* key, const char* value_json);
int TPipe_MetadataBank_getMetaJson(graal_isolatethread_t* thread, const char* key, char* buffer, int* buffer_size);
int TPipe_MetadataBank_getMetaSuspendJson(graal_isolatethread_t* thread, const char* key, char* buffer, int* buffer_size);
int TPipe_MetadataBank_emplaceJson(graal_isolatethread_t* thread, const char* key, const char* value_json);
int TPipe_MetadataBank_emplaceSuspendJson(graal_isolatethread_t* thread, const char* key, const char* value_json);
int TPipe_MetadataBank_delete(graal_isolatethread_t* thread, const char* key);
int TPipe_MetadataBank_deleteSuspend(graal_isolatethread_t* thread, const char* key);
int TPipe_MetadataBank_exists(graal_isolatethread_t* thread, const char* key);
int TPipe_MetadataBank_existsSuspend(graal_isolatethread_t* thread, const char* key);
int TPipe_MetadataBank_clear(graal_isolatethread_t* thread);
int TPipe_MetadataBank_clearSuspend(graal_isolatethread_t* thread);
int TPipe_MetadataBank_swapMeta(graal_isolatethread_t* thread, const char* key);
int TPipe_MetadataBank_swapMetaSuspend(graal_isolatethread_t* thread, const char* key);
int TPipe_MetadataBank_getActiveMetaJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_MetadataBank_getActiveMetaSuspendJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_MetadataBank_pullMetaPageKeysIntoJson(graal_isolatethread_t* thread, const char* request, char* buffer, int* buffer_size);
int TPipe_MetadataBank_pullMetaPageKeysIntoSuspendJson(graal_isolatethread_t* thread, const char* request, char* buffer, int* buffer_size);
int TPipe_MetadataBank_keysJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_MetadataBank_keysSuspendJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_MetadataBank_debugSnapshotJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_MetadataBank_debugSnapshotSuspendJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MetadataBank_getSwapMutexHandle(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_MetadataBank_getBankMutexHandle(graal_isolatethread_t* thread);
int TPipe_MetadataBankMutex_isLocked(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MetadataBankMutex_tryLock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_MetadataBankMutex_lock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_MetadataBankMutex_unlock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_MetadataBankMutex_holdsLock(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t owner_token);
int TPipe_MetadataBankMutex_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
/* Returns 1 when any known ContextBank key uses REMOTE mode; otherwise 0. */
int TPipe_ContextBank_hasRemoteStorageMode(graal_isolatethread_t* thread);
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
 *  callback is bound separately through the generic P2PInterface
 *  callback-token entrypoint. The two token limit fields are nullable Int,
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
tpipe_handle_t TPipe_PcpContext_createWithCinit(graal_isolatethread_t* thread, int cinit);
int TPipe_PcpContext_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PcpContext_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

/* ABI callback-backed PCP functions (including Pipe and PathObject bindings)
 * share FunctionRegistry's process-wide name namespace. A name already owned
 * by another ABI callback scope is rejected with -5; unbind it before binding
 * the name in a different scope. Rebinding within the same scope is supported.
 * The callback receives a JSON object of converted named parameters. Use
 * STRING_STRING (11) for textual/object-JSON results, returning malloc-owned
 * UTF-8 text; TPipe copies and releases it before dispatch returns. For a
 * signature returning com.TTT.Pipe.MultimodalContent, use STRING_CONTENT (36)
 * and return a live CONTENT handle whose ownership transfers to TPipe. TPipe
 * consumes that handle after retaining the Kotlin object. */
int TPipe_PcpContext_bindCallbackFunction(graal_isolatethread_t* thread, tpipe_handle_t context_handle, const char* name, const char* signature_json, tpipe_callback_token_t callback_token);
/* Dynamic callback input is a callback-scoped JSON object of validated string
 * arguments; copy it if retaining. The callback returns the already formatted
 * PCP result as a malloc-owned UTF-8 string, which TPipe frees before dispatch
 * returns. An empty string is a successful empty result; NULL is failure.
 * Keep the token registered until the binding is unbound/unregistered. */
int TPipe_PcpContext_bindDynamicCallbackFunction(graal_isolatethread_t* thread, tpipe_handle_t context_handle, const char* name, const char* signature_json, tpipe_callback_token_t callback_token);
int TPipe_PcpContext_unbindCallbackFunction(graal_isolatethread_t* thread, tpipe_handle_t context_handle, const char* name);
int TPipe_FunctionRegistry_invokeJson(graal_isolatethread_t* thread, const char* name, const char* arguments_json, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_registerCallbackJson(graal_isolatethread_t* thread, const char* name, const char* signature_json, tpipe_callback_token_t callback_token);
int TPipe_FunctionRegistry_registerDynamicCallbackJson(graal_isolatethread_t* thread, const char* name, const char* signature_json, tpipe_callback_token_t callback_token);
int TPipe_FunctionRegistry_registerLambdaJson(graal_isolatethread_t* thread, const char* name, const char* signature_json, tpipe_callback_token_t callback_token);
int TPipe_FunctionRegistry_unregisterCallback(graal_isolatethread_t* thread, const char* name);
int TPipe_FunctionRegistry_registerKFunctionJson(graal_isolatethread_t* thread, const char* name, const char* owner_class, const char* method_name, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_registerBoundKFunctionJson(graal_isolatethread_t* thread, tpipe_handle_t receiver_handle, const char* name, const char* method_name, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_registerBoundKFunctionWithSignatureJson(graal_isolatethread_t* thread, tpipe_handle_t receiver_handle, const char* name, const char* method_name, const char* parameter_types_json, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_unregisterFunction(graal_isolatethread_t* thread, const char* name);
int TPipe_FunctionRegistry_getFunctionNamesJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_getSignatureJson(graal_isolatethread_t* thread, const char* name, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_listFunctionsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_validateAllJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_getTypeConverterCount(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_FunctionRegistry_getTypeConverterHandle(graal_isolatethread_t* thread, int index);
int TPipe_FunctionRegistry_typeConverterCanConvert(graal_isolatethread_t* thread, tpipe_handle_t handle, int from_ordinal, const char* target_type);
int TPipe_FunctionRegistry_typeConverterConvertJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value_json, const char* target_type, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_typeConverterConvertBackJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value_json, int source_ordinal, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_releaseTypeConverter(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_FunctionRegistry_getFunctionHandle(graal_isolatethread_t* thread, const char* name);
int TPipe_FunctionRegistry_functionGetSignatureJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_functionIsValid(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_FunctionRegistry_functionInvokeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* arguments_json, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_releaseFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_FunctionRegistry_clear(graal_isolatethread_t* thread);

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
tpipe_handle_t TPipe_StdioContextOptions_createWithCinit(graal_isolatethread_t* thread, int cinit);
int TPipe_StdioContextOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StdioContextOptions_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_StdioContextOptions_getMergeStderr(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setMergeStderr(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getAppendNewline(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setAppendNewline(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getRawInput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setRawInput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_StdioContextOptions_getAllowShellInput(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StdioContextOptions_setAllowShellInput(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TPipeContextOptions_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_TPipeContextOptions_createWithCinit(graal_isolatethread_t* thread, int cinit);
int TPipe_TPipeContextOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TPipeContextOptions_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_TPipeContextOptions_getFunctionName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TPipeContextOptions_setFunctionName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TPipeContextOptions_getDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TPipeContextOptions_setDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TPipeContextOptions_getParams(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TPipeContextOptions_setParams(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_HttpContextOptions_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_HttpContextOptions_createWithCinit(graal_isolatethread_t* thread, int cinit);
int TPipe_HttpContextOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HttpContextOptions_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
 *  TokenUsage (9 var fields, get+set), TruncationPreview (val fields,
 *  get only), BudgetAllocations (val fields, get only). */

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
tpipe_handle_t TPipe_AgentRequest_buildP2PRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t template_handle);
tpipe_handle_t TPipe_AgentRequest_buildRequestFromRegistry(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* template_ref);
tpipe_handle_t TPipe_AgentRequest_buildRequestFromRegistryKeyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t key_handle);

tpipe_handle_t TPipe_CustomJsonSchema_create(graal_isolatethread_t* thread);
int TPipe_CustomJsonSchema_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_CustomJsonSchema_getSchemaContainer(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CustomJsonSchema_setSchemaContainer(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_CustomJsonSchema_addFromHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* pipe_name, const char* description, tpipe_handle_t json_object_handle);
tpipe_handle_t TPipe_CustomJsonSchema_newSchemaFromHandle(graal_isolatethread_t* thread, const char* pipe_name, const char* description, tpipe_handle_t json_object_handle);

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
int TPipe_P2PHostedRegistryResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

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


/*  Exposes 3 hosted-registry HandleKinds: P2PHostedRegistryInfo (whose
 *  earlier routes are functional now that its HandleKind exists),
 *  P2PHostedRegistryQuery (24 fields), and
 *  P2PHostedRegistryQueryResult (4 simple fields plus results).
 *  Also exposes the FacetRequest.query nested handle pair. The current
 *  group contains 64 exports including the QueryResult.results pair. */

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
tpipe_handle_t TPipe_P2PAgentListing_getContainerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PAgentListing_setContainerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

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
int TPipe_P2PTrustedRegistrySource_setAdmissionFilterCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_P2PTrustedRegistrySource_clearAdmissionFilterCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
/*  Exposes the already-implemented DistributionGridRegistryQueryResult
 *  (4 fields: 3 simple + 1 List<DistributionGridNodeAdvertisement>) and
 *  DistributionGridRpcMessage (7 fields: 5 simple + 1 enum + 1 nested
 *  HandleKind + 1 NESTED NULLABLE). The candidates list uses the explicit
 *  typed JSON path and the nullable nested field uses the nullable setter. */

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
/*  Original cycle 127 added 26 exports for the 11 simple fields and the
 *  truncationSettings nested handle pair. Follow-on routes expose the
 *  transient summarizer callback (cycle 147) and summaryAgent handle pair;
 *  neither changes the JVM policy model or its summarization semantics. */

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
tpipe_handle_t TPipe_DistributionGridMemoryPolicy_getSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridMemoryPolicy_setSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);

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
int TPipe_P2PRegistry_clearGlobalAuthMechanismCallback(graal_isolatethread_t* thread);

/* Cycle 280: JVM-owned P2PRegistry.agentListMutex. Owner token zero uses
 * the original null-owner semantics; nonzero tokens map to stable JVM owner
 * identities for holdsLock/unlock validation. The Mutex itself is never closed
 * by releasing this ABI handle. */
tpipe_handle_t TPipe_P2PRegistry_getAgentListMutexHandle(graal_isolatethread_t* thread);
int TPipe_P2PRegistry_agentListMutexIsLocked(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PRegistry_agentListMutexTryLock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_P2PRegistry_agentListMutexLock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_P2PRegistry_agentListMutexUnlock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_P2PRegistry_agentListMutexHoldsLock(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t owner_token);
int TPipe_P2PRegistry_agentListMutexRelease(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

int64_t TPipe_DistributionGrid_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_DistributionGrid_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_DistributionGrid_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_DistributionGrid_getRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_DistributionGrid_getMemoryPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_DistributionGrid_getRegistryMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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

int64_t TPipe_Junction_getModeratorBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Junction_getPlannerBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Junction_getActorBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Junction_getVerifierBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Junction_getAdjusterBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Junction_getOutputBindingHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionBinding_getRoleNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_JunctionBinding_getComponentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionBinding_getKindOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
double TPipe_JunctionBinding_getWeight(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_JunctionBinding_getDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_JunctionBinding_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_JunctionBinding_getRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 192: 7 new TPipe_DistributionGrid_setHook* entry points
 *  for the 7 simple DistributionGrid hook lambdas (Envelope → Envelope).
 *  The 8th — outcomeTransformationHook (MMC, Envelope) → MMC — is
 *  deferred to cycle 193.
 *
 *  All 7 reuse existing STRING_STRING_CALLBACK (kind 11). The
 *  envelope is serialized to JSON before invoking the C function.
 *  C function signature:
 *    const char* fn(uint64_t user_data, const char* envelope_json, size_t json_len)
 *  The C side returns a malloc-allocated C string (or NULL to keep the envelope
 *  unchanged). TPipe copies and frees it before synchronous dispatch returns.
 *  token = 0 clears the field.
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
int TPipe_DistributionGrid_clearBeforeRouteHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearBeforeLocalWorkerHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearAfterLocalWorkerHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearBeforePeerDispatchHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearAfterPeerResponseHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearOutboundMemoryHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_clearFailureHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_DistributionGrid_clearOutcomeTransformationHookCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 194: 14 new TPipe_PumpStation_* entry points for
 *  PumpStation's private fields that were not previously
 *  exposed. All are read-only accessors.
 *
 *   - TPipe_PumpStation_getRunsInBackground (bool)
 *   - TPipe_PumpStation_getSuppressHistoryEmit (bool)
 *   - TPipe_PumpStation_getMaxConcurrentBackgroundAgents (int)
 *   - TPipe_PumpStation_getMaxConcurrentForegroundAgents (int)
 *   - TPipe_PumpStation_getForegroundTurnInterval (int)
 *   - TPipe_PumpStation_getBackgroundTurnInterval (int)
 *   - TPipe_PumpStation_getStopHarnessOnInvalidPathRequest (bool)
 *   - TPipe_PumpStation_getRequirePathSelectionRationale (bool)
 *   - TPipe_PumpStation_getHarnessIsReady (bool)
 *   - TPipe_PumpStation_getRunStartElapsedMs (int64_t)
 *   - TPipe_PumpStation_getAccumulatedInputTokens (int)
 *   - TPipe_PumpStation_getAccumulatedOutputTokens (int)
 *   - TPipe_PumpStation_getCompactionThreshold (double)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

int TPipe_PumpStation_getRunsInBackground(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getSuppressHistoryEmit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getHarnessIsReady(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_PumpStation_getRunStartElapsedMs(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 195: 2 new TPipe_Splitter_* entry points for the
 *  private activatorKeys map (MutableMap<Any, ActivatorValue>):
 *   - TPipe_Splitter_getActivatorKeyCount (int)
 *   - TPipe_Splitter_getActivatorKeysJson (JSON array of keys)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when
 *  PIPELINE feature is disabled. */

int TPipe_Splitter_getActivatorKeyCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_getActivatorKeysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/* Execute an attached PathObject through PumpStation's normal path funnel.
 * The returned content handle is newly-owned when the path returns a new
 * object. Callback-provided temporary handles are valid only during the
 * callback. Returns -2 for invalid handles, -7 when PIPELINE is disabled. */
tpipe_handle_t TPipe_PumpStation_executePathLocal(graal_isolatethread_t* thread, tpipe_handle_t station_handle, tpipe_handle_t path_handle, tpipe_handle_t content_handle);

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

int64_t TPipe_DistributionGrid_getDurableStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_DistributionGrid_getTrustVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
 *   - TPipe_Pipe_getLastErrorTimestamp (int64_t)
 *
 *  Returns 0 on success, -2 on invalid handle / no lastError,
 *  -5 on missing field, -7 when PIPE feature is disabled. */

int TPipe_Pipe_getLastErrorEventTypeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getLastErrorPhaseOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getLastErrorPipeNameJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getLastErrorPipeIdJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_Pipe_getLastErrorTimestamp(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_PumpStation_clearInterventionAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setHealthAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearHealthAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setLorebookAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearLorebookAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setSummaryAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearSummaryAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setJudgeAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearJudgeAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setDispatchAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearDispatchAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setGoalAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearGoalAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPostGoalAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPostGoalAgentBuilderFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 209: PumpStation content-transformation callbacks. Each callback
 *  uses STRING_STRING_CALLBACK (kind 11), receives a JSON object containing
 *  contentHandle, stationHandle, and serialized content, and returns either
 *  a content handle or serialized MultimodalContent JSON. */

int TPipe_PumpStation_setPreInitFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPreInitFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPostJudgeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPostJudgeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPostGoalFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPostGoalFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPathTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPathTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPostMemoryFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPostMemoryFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 331: remaining public PumpStation DITL callbacks. STRING_STRING
 *  callbacks carry temporary typed handles and serialized values; Boolean
 *  routes use BOOL_STRING_CALLBACK and truncation uses BOOL_INT_VOID_CALLBACK.
 *  Each token-zero setter clears and restores any prior JVM callback. */
int TPipe_PumpStation_setPreValidationJudgeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPreValidationJudgeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPreValidationDispatchFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPreValidationDispatchFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPreInvokeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPreInvokeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPathSafetyFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPathSafetyFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPostGenerateFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPostGenerateFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPathValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPathValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPreCompactionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPreCompactionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPostCompactionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPostCompactionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setOnContextTruncatedCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearOnContextTruncatedCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPathLimitExceededFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearPathLimitExceededFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

/*  Cycle 208: complete the public PumpStation harness-agent slot surface.
 *  Direct agents use an existing P2P-interface handle. Builder callbacks
 *  receive {"stationHandle":<handle>} and return a decimal P2P-interface
 *  handle through STRING_STRING_CALLBACK (kind 11). The concurrency value
 *  is the PumpStationConcurrencyMode ordinal.
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on invalid agent/token or
 *  concurrency ordinal, and -7 when the relevant feature is disabled. */

int TPipe_PumpStation_addHarnessAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle, int concurrency_ordinal);
int TPipe_PumpStation_addHarnessAgentBuilderCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token, int concurrency_ordinal);
int TPipe_PumpStation_clearHarnessAgents(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_clearHarnessAgentBuilders(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_PumpStation_clearPrePruneTransformCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setCompactionRolledBackFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PumpStation_clearCompactionRolledBackFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 147: 1 new TPipe_* export. Binds a C function pointer to the
 *  summarizer field on DistributionGridMemoryPolicy (String -> String).
 *  C function signature: const char* fn(uint64_t user_data, const char* arg, size_t arg_len)
 *  The C side returns a malloc-allocated C string. TPipe copies and frees it
 *  before synchronous dispatch returns. */

int TPipe_DistributionGridMemoryPolicy_setSummarizerCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_DistributionGridMemoryPolicy_clearSummarizerCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

/* Pipe string getter buffers are writable UTF-8 outputs; a NULL buffer queries the required size. */
int TPipe_Pipe_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getUser(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setUser(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getRawSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setRawSystemPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getContextInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setContextInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getMiddlePromptInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setMiddlePromptInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getJsonInputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setJsonInputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getJsonOutputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setJsonOutputInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getMergedPcpJsonInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getMetaPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_setMetaPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_getP2pAgentRequestsDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_getPcpDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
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
 *  KeyBundle (5 var; passthroughFunction callback),
 *  StorageMetadata (5 val + 1 var version),
 *  TodoListTask (4 var), TodoTaskArray (1 var: tasks: List).
 *  Plus 2 retro for TodoList.tasks (cycle 143 deferred).
 *  37 new exports total. CLOSES the entire Context value-type family. */

tpipe_handle_t TPipe_KeyBundle_create(graal_isolatethread_t* thread);
int TPipe_KeyBundle_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_KeyBundle_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_KeyBundle_setPassthroughFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_KeyBundle_clearPassthroughFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
tpipe_handle_t TPipe_StorageMetadata_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StorageMetadata_getKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getStorageMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getLastAccessed(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getAccessCount(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getSizeBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_StorageMetadata_setVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TodoListTask_create(graal_isolatethread_t* thread);
int TPipe_TodoListTask_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TodoListTask_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
tpipe_handle_t TPipe_TodoTaskArray_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TodoTaskArray_getTasks(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoTaskArray_setTasks(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TodoList_getTasksHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TodoList_setTasksHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

/*  Adds 4 new HandleKinds (all with var fields): LoreBook (4 var),
 *  ConverseData (2 var: role enum + content nested),
 *  MemoryErrorResponse (2 var: errorType enum + message),
 *  TodoList (3 var: workHistory nested, version, tasks).
 *  Plus 2 retro for LoreBookQueryResult.entry.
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
int TPipe_LoreBook_getCinit(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LoreBook_combineValue(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t other_handle);
int TPipe_LoreBook_toMap(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_LoreBook_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_LoreBookQueryResult_getEntryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LoreBookQueryResult_setEntryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);

tpipe_handle_t TPipe_ConverseData_create(graal_isolatethread_t* thread);
int TPipe_ConverseData_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_ConverseData_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ConverseData_getRole(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ConverseData_setRole(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_ConverseData_getContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ConverseData_setContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_ConverseData_setUUID(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ConverseData_getUUID(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_MemoryErrorResponse_create(graal_isolatethread_t* thread);
int TPipe_MemoryErrorResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MemoryErrorResponse_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MemoryErrorResponse_getErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MemoryErrorResponse_setErrorType(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MemoryErrorResponse_getMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MemoryErrorResponse_setMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

tpipe_handle_t TPipe_TodoList_create(graal_isolatethread_t* thread);
int TPipe_TodoList_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TodoList_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TodoList_getWorkHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TodoList_setWorkHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_TodoList_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoList_setVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TodoList_isEmpty(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TodoList_find(graal_isolatethread_t* thread, tpipe_handle_t handle, int task_number);
int TPipe_TodoList_setTodoTaskNumber(graal_isolatethread_t* thread, tpipe_handle_t handle, int task_number, tpipe_handle_t content_handle);


/*  Adds 6 new HandleKinds from com.TTT.Context (all val-only,
 *  get only): CacheConfig (3), CacheStatistics (4),
 *  ContextElementSearchResult (2), LockRequest (4),
 *  LoreBookQueryResult (entry: LoreBook plus extraction),
 *  MemorySearchResult (2 Lists; AOT-stripped serializer
 *  hand-built in get path). 28 new exports total. */

tpipe_handle_t TPipe_CacheConfig_create(graal_isolatethread_t* thread);
int TPipe_CacheConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_CacheConfig_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CacheConfig_getMaxMemoryBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheConfig_getMaxEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheConfig_getEvictionPolicy(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_CacheStatistics_create(graal_isolatethread_t* thread);
int TPipe_CacheStatistics_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_CacheStatistics_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CacheStatistics_getMemoryEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheStatistics_getDiskOnlyEntries(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheStatistics_getTotalMemoryBytes(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CacheStatistics_getCacheHitRate(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_ContextElementSearchResult_create(graal_isolatethread_t* thread);
int TPipe_ContextElementSearchResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_ContextElementSearchResult_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ContextElementSearchResult_getElement(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_ContextElementSearchResult_getExtraction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_LockRequest_create(graal_isolatethread_t* thread);
int TPipe_LockRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_LockRequest_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LockRequest_getKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LockRequest_getPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LockRequest_getIsPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_LockRequest_getLockState(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_LoreBookQueryResult_create(graal_isolatethread_t* thread);
int TPipe_LoreBookQueryResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_LoreBookQueryResult_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_LoreBookQueryResult_getExtraction(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

tpipe_handle_t TPipe_MemorySearchResult_create(graal_isolatethread_t* thread);
int TPipe_MemorySearchResult_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MemorySearchResult_copy(graal_isolatethread_t* thread, tpipe_handle_t handle);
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

/*  ABI-modern fluent Pipe mutators. These call the original JVM methods so
 *  delimiter parsing, prompt-injection setup, relationship propagation, and
 *  nullable/enum semantics remain identical on both ABI and JVM sides. */

int TPipe_Pipe_setPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_setStopSequencesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_setContextWindowSettings(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Pipe_setSeed(graal_isolatethread_t* thread, tpipe_handle_t handle, int seed, int has_seed);
int TPipe_Pipe_setRepetitionControl(graal_isolatethread_t* thread, tpipe_handle_t handle, double penalty);
int TPipe_Pipe_enableDeterministicGeneration(graal_isolatethread_t* thread, tpipe_handle_t handle, int seed, int has_seed);
int TPipe_Pipe_disableReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableComprehensiveTokenTracking(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_disableComprehensiveTokenTracking(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setMultimodalInputHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
int TPipe_Pipe_setTodoListPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_enableMaxTokenOverflow(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setSystemContextInjectionPoint(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Pipe_setPcpDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_setMergedPcpJsonInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_setP2pDescription(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_setPipelineRef(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pipeline_handle);
int TPipe_Pipe_setValidatorPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_Pipe_setTransformationPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_Pipe_setBranchPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_Pipe_setReasoningPipeHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_Pipe_setPcpContextHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t context_handle);
int TPipe_Pipe_bindCallbackFunction(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* signature_json, tpipe_callback_token_t callback_token);
int TPipe_Pipe_unbindCallbackFunction(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_Pipe_enableMemoryIntrospection(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t config_handle);
int TPipe_Pipe_getSystemPromptForTest(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_pullGlobalContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_pullBankedContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableDynamicSizeFill(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableDynamicFill(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableTextMatchingPreservation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_disableTextMatchingPreservation(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_appendContextInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_requireJsonPromptInjection(graal_isolatethread_t* thread, tpipe_handle_t handle, int strip_external_text);
int TPipe_Pipe_enableHarnessMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableImmutableLoreBook(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableAppendLoreBookScheme(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getLorebookSchemeJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_pullPipelineContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_pullParentPipeContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_pullPumpStationContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableLoreBookFillMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_enableLoreBookFillAndSplitMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_pullMetaPageKeysIntoPipeMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_hasMetaPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_disableDeterministicGeneration(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setLogitBiasJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_Pipe_clearLogitBias(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setProviderOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int provider_ordinal);
int TPipe_Pipe_setReasoning(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setReasoningTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int tokens);
int TPipe_Pipe_setReasoningCustomJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* custom_json);
int TPipe_Pipe_wrapContentWithConverseOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int role_ordinal);
int TPipe_Pipe_autoInjectContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* instruction);
int TPipe_Pipe_autoTruncateContext(graal_isolatethread_t* thread, tpipe_handle_t handle, int fill_mode, int fill_and_split_mode);
int TPipe_Pipe_banWordsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* words_json);
int TPipe_Pipe_encourageWordsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* words_json, double bias);
int TPipe_Pipe_compressPromptJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, const char* settings_json, char* buffer, int* buffer_size);
int TPipe_Pipe_createLogitBiasForTokensJson(graal_isolatethread_t* thread, const char* tokens_json, char* buffer, int* buffer_size);
int TPipe_Pipe_createTokenBanListJson(graal_isolatethread_t* thread, const char* tokens_json, char* buffer, int* buffer_size);
int TPipe_Pipe_createTokenEncourageListJson(graal_isolatethread_t* thread, const char* tokens_json, double bias, char* buffer, int* buffer_size);
int TPipe_Pipe_clearError(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getErrorMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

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
int TPipe_Pipe_setP2pAgentDescriptorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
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
 *  receives (uint64_t user_data, int64_t mmc_handle) where mmc_handle is
 *  a tpipe_handle_t of HandleKind.CONTENT, valid only for the
 *  duration of the call. */

int TPipe_Pipe_setPreInitFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPostGenerateFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setFinalCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPreInvokeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setValidatorFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_clearPreInitFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearPostGenerateFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearFinalCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearPreInvokeFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearValidatorFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 151: 6 new TPipe_Pipe_setXxxCallback entry points for the
 *  multi-arg lambda fields on Pipe. The C function signatures:
 *
 *    - setOnFailureCallback                  (MMC, MMC) -> MMC
 *      C: int64_t fn(uint64_t user_data, int64_t orig_mmc, int64_t proc_mmc)
 *    - setReasoningCaptureFunctionCallback  (MMC, String) -> Unit
 *      C: void fn(uint64_t user_data, int64_t mmc, const char* text, size_t len)
 *    - setOnContextTruncatedCallback         (Boolean, Int) -> Unit
 *      C: void fn(uint64_t user_data, int was_truncated, int remaining)
 *    - setPreValidationFunctionCallback      (CW, MMC?) -> CW
 *      C: int64_t fn(uint64_t user_data, int64_t cw_in, int64_t mmc)
 *    - setPreValidationMiniBankFunctionCallback (MB, MMC?) -> MB
 *      C: int64_t fn(uint64_t user_data, int64_t mb_in, int64_t mmc)
 *    - setPipeRetryFunctionCallback          (Pipe, MMC) -> Boolean
 *      C: int fn(uint64_t user_data, int64_t pipe_in, int64_t mmc)
 *
 *  The exceptionFunction field (MMC, Throwable) -> Unit uses the stable
 *  class/message/first-stack-frame text contract. */

int TPipe_Pipe_setOnFailureCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setReasoningCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setOnContextTruncatedCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPreValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPreValidationMiniBankFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setPipeRetryFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_clearOnFailureCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearReasoningCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearOnContextTruncatedCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearPreValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearPreValidationMiniBankFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearPipeRetryFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_Pipe_setExceptionFunctionThrowableCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_clearExceptionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_clearExceptionFunctionThrowableCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipe_getMultimodalInputHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* The Throwable-preserving callback passes a temporary THROWABLE handle that
 * is valid only during the callback. Cause handles returned by getCauseHandle
 * are retained and must be released explicitly. */
int TPipe_Throwable_getClassName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Throwable_getMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Throwable_getStackTraceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_Throwable_getCauseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Throwable_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 377: 3 legacy string-lambda setters. The setters retain the
 *  original JVM adapters in Pipe.kt and use callback kinds:
 *    - setStringValidatorFunctionCallback: BOOL_STRING_CALLBACK (8)
 *    - setStringTransformationFunctionCallback: STRING_STRING_CALLBACK (11)
 *    - setStringOnFailureCallback: TWO_STRING_BOOL_CALLBACK (28),
 *      int32_t fn(uint64_t user_data, const char* original, size_t original_len,
 *                 const char* processed, size_t processed_len)
 *  token = 0 clears the corresponding JVM lambda. */

int TPipe_Pipe_setStringValidatorFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setStringTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setStringOnFailureCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_setStallCallbackCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipe_clearStallCallbackCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_propagateStallDetection(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json, tpipe_callback_token_t token);
int TPipe_Pipe_propagatePipeTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_propagateAbortRecursively(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 152: 14 new TPipe_Pipeline_* exports. Closes 14 missing fields
 *  on com.TTT.Pipeline.Pipeline. */

int TPipe_Pipeline_getPipelineName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setPipelineName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_Pipeline_getContentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getContextHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getMiniBankHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Pipeline_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_getPipeMetaDataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipeline_setConditionalPauseFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPauseCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setResumeCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPipeCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPipelineCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_setPreValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Pipeline_clearConditionalPauseFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_clearPauseCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_clearResumeCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_clearPipeCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_clearPipelineCompletionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_clearPreValidationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 153: 23 new TPipe_Manifold_* exports. Closes 23 of the missing
 *  fields on com.TTT.Pipeline.Manifold. */

tpipe_handle_t TPipe_Manifold_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getWorkingContentObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_Manifold_getContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setSummaryModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_Manifold_getRunningSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Manifold_setRunningSummary(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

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

int TPipe_Manifold_getWorkerComponentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Manifold_getIsPaused(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setIsPaused(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Manifold_getTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_setTracingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
// (TPipe_Manifold_setMaxLoopIterations already defined as 4-arg version - removed duplicate)
// (TPipe_Manifold_getLoopIterationCount already defined - removed duplicate)
int TPipe_Manifold_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Manifold_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_getAgentPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

/*  Cycle 154: 5 new TPipe_Manifold_setXxxCallback entry points for the
 *  function-typed callback fields on com.TTT.Pipeline.Manifold. The
 *  C function signatures vary by field:
 *
 *    - setManifoldInitFunctionRefCallback    (MMC, Manifold?) -> Bool
 *      C: int fn(uint64_t user_data, int64_t mmc, int64_t manifold)
 *    - setContextTruncationFunctionCallback  (MMC) -> Unit
 *      C: void fn(uint64_t user_data, int64_t mmc)
 *    - setWorkerValidatorFunctionCallback    (MMC, P2PIface, Manifold) -> Bool
 *      C: int fn(uint64_t user_data, int64_t mmc, int64_t agent, int64_t manifold)
 *    - setFailureFunctionCallback            (MMC, P2PIface, Manifold) -> Bool
 *      C: int fn(uint64_t user_data, int64_t mmc, int64_t agent, int64_t manifold)
 *    - setTransformationFunctionCallback     (MMC) -> MMC
 *      C: int64_t fn(uint64_t user_data, int64_t mmc)
 */

int TPipe_Manifold_setManifoldInitFunctionRefCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setContextTruncationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setWorkerValidatorFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setFailureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_setTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_Manifold_clearManifoldInitFunctionRefCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_clearContextTruncationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_clearWorkerValidatorFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_clearFailureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_clearTransformationFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 155: 5 new TPipe_Junction_* exports. The other ~8
 *  fields (workflowRecipe, tracingEnabled, isPaused,
 *  moderatorInterventionEnabled) were already covered by earlier
 *  cycles. Cycle 155 adds the 4 read-only/int fields below. */

int TPipe_Junction_setDefaultMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_Junction_getDefaultMaxNestedDepth(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 185: 3 new TPipe_Connector_getKillSwitch* entry points for
 *  Connector's private killSwitch accumulators. Same pattern as
 *  cycle 180 Splitter, cycle 183 DistributionGrid, cycle 184 Junction.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. */

int TPipe_Connector_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Connector_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 186: 2 new TPipe_Junction_* entry points for Junction's
 *  private fields that were not previously exposed:
 *   - killSwitch: KillSwitch? → cross-handle
 *   - junctionId: String → JSON get (val)
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

int64_t TPipe_Junction_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
 *   - killSwitchExecutionStartTime: Long → int64_t getter
 *
 *  Returns 0 on success, -2 on invalid handle, -5 on missing
 *  field, -7 when PIPELINE feature is disabled. */

int64_t TPipe_MultiConnector_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_MultiConnector_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_MultiConnector_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_MultiConnector_getContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_MultiConnector_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_getKillSwitchInputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_getKillSwitchOutputAccumulator(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_MultiConnector_getKillSwitchExecutionStartTime(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

int64_t TPipe_Connector_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Connector_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Connector_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Connector_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Connector_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

int64_t TPipe_Pipe_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Pipe_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Pipe_getP2PRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Pipe_getContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_Pipe_getParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
 *   - 1 cross-handle getter (summaryAgent: P2PInterface? → shared handle
 *     using the existing handle or the target's concrete ABI kind)
 *
 *  The summarizer field is a function-typed (String) -> String? —
 *  exposed in cycle 171 through a STRING_STRING callback setter.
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

/* Follow-on setter exposes the transient summaryAgent field directly through
 * a standalone JunctionMemoryPolicy handle. Zero clears; nonzero requires a
 * live P2P-interface handle. */
int TPipe_JunctionMemoryPolicy_setSummaryAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t agent_handle);

/*  Cycle 171: 1 new TPipe_JunctionMemoryPolicy_setSummarizerCallback
 *  entry point closing the deferred summarizer field.
 *
 *  summarizer: ((String) -> String)?
 *    Reuses existing STRING_STRING_CALLBACK (kind 11). C signature:
 *      const char* fn(uint64_t user_data, const char* text, size_t text_len)
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when PIPELINE
 *  feature is disabled. token = 0 clears the field. */

int TPipe_JunctionMemoryPolicy_setSummarizerCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_JunctionMemoryPolicy_clearSummarizerCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
 *      tpipe_handle_t fn(uint64_t user_data) — for () -> Handle lambdas
 *
 *  The C function returns a handle. The bridge looks up the
 *  handle in HandleRegistry to get the actual P2PInterface.
 *
 *  Returns 0 on success, -2 on invalid handle, -7 when P2P
 *  feature is disabled. token = 0 clears the field. */

int TPipe_P2PAgentListing_setFactoryCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_P2PAgentListing_clearFactoryCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

/*  Cycle 176: 16 new TPipe_Junction discussion-decision get/set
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
int TPipe_P2PRequirements_clearAuthMechanismCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
 *      TPipe_BedrockCallMetadata_getLatencyMs (int64_t)
 *      TPipe_BedrockCallMetadata_getCacheReadInputTokens (int64_t)
 *      TPipe_BedrockCallMetadata_getCacheWriteInputTokens (int64_t)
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
int64_t TPipe_BedrockPipe_getReadTimeoutSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_setReadTimeoutSeconds(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value);
tpipe_handle_t TPipe_BedrockPipe_getLastCallMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_clearLastCallMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockCallMetadata_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_BedrockCallMetadata_getLatencyMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_BedrockCallMetadata_getCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_BedrockCallMetadata_getCacheWriteInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int TPipe_GenericOpenAIPipe_setBedrockMantle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* region, const char* model_id);
int TPipe_GenericOpenAIPipe_setBedrockMantleWithResponses(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* region, const char* model_id);
int TPipe_GenericOpenAIPipe_setBedrockMantleAuthJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_setApiKeyDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_setBaseUrlDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_setStreamingTimeouts(graal_isolatethread_t* thread, tpipe_handle_t handle, int connect_timeout_ms, int read_timeout_ms);
int TPipe_GenericOpenAIPipe_setFrequencyPenaltyDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_GenericOpenAIPipe_setToolsDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_setToolChoiceDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_setParallelToolCallsDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_GenericOpenAIPipe_setResponseFormatDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* type, const char* schema, int has_schema);
int TPipe_GenericOpenAIPipe_setStructuredOutputsDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_GenericOpenAIPipe_setModalitiesDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_setReasoningConfigDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIPipe_setStreamingEnabledDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_GenericOpenAIPipe_setCacheControlDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* type, int has_type, const char* ttl, int has_ttl);
int TPipe_GenericOpenAIPipe_setApiModeDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_GenericOpenAIPipe_setEndpointProfileJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
/* Access-profile JSON keys: profileName, headers, headersCallbackToken,
 * recoveryCallbackToken, responsesWirePolicy. Header callbacks use kind 11
 * (STRING_STRING_CALLBACK) with {method,url,body} JSON input and a JSON map
 * result. Recovery callbacks use kind 8 (BOOL_STRING_CALLBACK) with observed
 * headers JSON. Pass has_value=0 to clear the profile. */
int TPipe_GenericOpenAIPipe_setAccessProfileJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_setStreamingFinishReasonDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAI_BedrockMantleAuth_headersJson(graal_isolatethread_t* thread, const char* auth_json, const char* method, const char* url, const char* body, int body_length, const char* headers_json, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_BedrockMantleAuth_streamingSignChunk(graal_isolatethread_t* thread, const char* access_key_id, const char* secret_access_key, const char* session_token, int has_session_token, const char* region, const char* service, int64_t decoded_content_length, const char* previous_signature, const char* chunk_bytes, int chunk_length, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_BedrockMantleAuth_json(graal_isolatethread_t* thread, const char* auth_json, char* buffer, int* buffer_size);
/* Direct BedrockMantleAuth companion factories: 0=bearer, 1=sigV4,
 * 2=sigV4FromEnv, 3=streaming, 4=streamingFromEnv. Null optional pointers
 * preserve Kotlin defaults; environment factories return the JSON value null
 * when credentials cannot be resolved. */
int TPipe_GenericOpenAI_BedrockMantleAuth_factoryJson(graal_isolatethread_t* thread, int factory_ordinal, const char* api_key, const char* access_key_id, const char* secret_access_key, const char* session_token, int has_session_token, const char* region, const char* service, const char* region_override, int has_region_override, int64_t decoded_content_length, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_Mantle_supportsGpt56Caching(graal_isolatethread_t* thread, const char* model, int api_mode_ordinal);
int TPipe_GenericOpenAI_Mantle_requireGpt56Caching(graal_isolatethread_t* thread, const char* model, int api_mode_ordinal);
int TPipe_GenericOpenAI_Mantle_promptCacheMetadataJson(graal_isolatethread_t* thread, const char* mode, const char* ttl, int boundary_ordinal, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_Mantle_promptCacheMetadataKey(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_Mantle_enableGpt56Caching(graal_isolatethread_t* thread, tpipe_handle_t handle, int boundary_ordinal, const char* ttl);
/* request_json is provider-serializable GenericOpenAIChatRequest JSON;
 * options_json may include metadata and a Responses wirePolicy object. */
int TPipe_GenericOpenAI_RequestSerializer_serializeJson(graal_isolatethread_t* thread, const char* request_json, int api_mode_ordinal, const char* options_json, int has_options, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ResponseParser_parseJson(graal_isolatethread_t* thread, const char* response, int api_mode_ordinal, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_GenericOpenAI_ResponseParser_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_GenericOpenAI_ResponseParser_parseHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* response, int api_mode_ordinal);
int TPipe_GenericOpenAI_ResponseParser_getResponseJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ResponseParser_getResponseFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ResponseParser_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAI_ResponseParser_releaseResponse(graal_isolatethread_t* thread, tpipe_handle_t handle);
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

/*  Cycle 443: public JSON-RPC companion factories.  These routes invoke the
 *  original TPipe-MCP companion methods and retain the resulting V2 envelope
 *  handles.  `has_data`/`has_result`/`has_id` preserve nullable Kotlin inputs. */
tpipe_handle_t TPipe_MCP_createJsonRpcParseError(graal_isolatethread_t* thread, const char* message, const char* data_json, int has_data);
tpipe_handle_t TPipe_MCP_createJsonRpcInvalidRequest(graal_isolatethread_t* thread, const char* message, const char* data_json, int has_data);
tpipe_handle_t TPipe_MCP_createJsonRpcMethodNotFound(graal_isolatethread_t* thread, const char* message, const char* data_json, int has_data);
tpipe_handle_t TPipe_MCP_createJsonRpcInvalidParams(graal_isolatethread_t* thread, const char* message, const char* data_json, int has_data);
tpipe_handle_t TPipe_MCP_createJsonRpcInternalError(graal_isolatethread_t* thread, const char* message, const char* data_json, int has_data);
tpipe_handle_t TPipe_MCP_createJsonRpcServerError(graal_isolatethread_t* thread, int code, const char* message, const char* data_json, int has_data);
tpipe_handle_t TPipe_MCP_parseJsonRpcRequestElement(graal_isolatethread_t* thread, const char* value);
tpipe_handle_t TPipe_MCP_createJsonRpcResponseSuccess(graal_isolatethread_t* thread, const char* id_json, const char* result_json, int has_result);
tpipe_handle_t TPipe_MCP_createJsonRpcResponseError(graal_isolatethread_t* thread, const char* id_json, int has_id, tpipe_handle_t error_handle);
tpipe_handle_t TPipe_MCP_parseJsonRpcBatchRequest(graal_isolatethread_t* thread, const char* value);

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
tpipe_handle_t TPipe_TracePayload_createJson(graal_isolatethread_t* thread, const char* json);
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

/* Dictionary utility surface: provider-authoritative tokenization,
 * truncation, chunking, and dictionary inspection. Request arguments for
 * the JSON routes are UTF-8 JSON objects; result arrays/objects are returned
 * through the normal size-query string protocol. */
int TPipe_Dictionary_getWordsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Dictionary_getDefaultInstanceJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Dictionary_resolveJson(graal_isolatethread_t* thread, tpipe_handle_t settings_handle, char* buffer, int* buffer_size);
int TPipe_Dictionary_countTokens(graal_isolatethread_t* thread, const char* text, tpipe_handle_t settings_handle);
int TPipe_Dictionary_countBinaryTokens(graal_isolatethread_t* thread, const char* request, tpipe_handle_t settings_handle);
int TPipe_Dictionary_truncateTextJson(graal_isolatethread_t* thread, const char* request, char* buffer, int* buffer_size);
int TPipe_Dictionary_truncateMessagesJson(graal_isolatethread_t* thread, const char* request, char* buffer, int* buffer_size);
int TPipe_Dictionary_truncateWithSettingsJson(graal_isolatethread_t* thread, const char* request, char* buffer, int* buffer_size);
int TPipe_Dictionary_chunkByTokensJson(graal_isolatethread_t* thread, const char* request, char* buffer, int* buffer_size);
int TPipe_Dictionary_chunkByTokensWithSettingsJson(graal_isolatethread_t* thread, const char* request, char* buffer, int* buffer_size);

/*  Cycle 216/377: 3 TPipe_Tuner* entry points.
 *
 *  - TPipe_Tuner_getDefaultTestString: returns the canonical
 *    test string used by the TPipe-Tuner CLI tool.
 *  - TPipe_Tuner_countTokens: wraps
 *    com.TTT.Context.Dictionary.countTokens(text, tsHandle).
 *
 *  - TPipe_Tuner_runJson: runs the provider JVM search and
 *    returns its complete TruncationSettings JSON result. */

int TPipe_Tuner_getDefaultTestString(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_Tuner_countTokens(graal_isolatethread_t* thread, const char* text, tpipe_handle_t ts_handle);
int TPipe_Tuner_runJson(graal_isolatethread_t* thread, const char* text, int expected_tokens, char* buffer, int* buffer_size);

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
int TPipe_OllamaPipe_getVersionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaPipe_getRunningModelsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaPipe_listModelsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaPipe_serve(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_enableStreaming(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t token, int show_reasoning, int stream_reasoning);
int TPipe_BedrockPipe_disableStreaming(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* Cycle 328: direct bindings for public BedrockPipe fluent methods. A null
 * control/version pointer requests the corresponding JVM default. */
int TPipe_BedrockPipe_useConverseApi(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_enableCaching(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* control);
int TPipe_BedrockPipe_setGuardrail(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* identifier, const char* version, int enable_trace);
int TPipe_BedrockPipe_setToolsDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_setToolChoiceDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_setServiceTierDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_BedrockPipe_enableFullGuardrailTrace(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterEnv_setApiKey(graal_isolatethread_t* thread, const char* value);
int TPipe_OpenRouterEnv_getApiKey(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OpenRouterEnv_getApiKeyFromEnv(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OpenRouterEnv_resolveApiKey(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OpenRouterEnv_hasApiKey(graal_isolatethread_t* thread);
int TPipe_OpenRouterEnv_clearApiKey(graal_isolatethread_t* thread);
int TPipe_GenericOpenAIEnv_setApiKey(graal_isolatethread_t* thread, const char* value);
int TPipe_GenericOpenAIEnv_getApiKey(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIEnv_getApiKeyFromEnv(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIEnv_resolveApiKey(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIEnv_hasApiKey(graal_isolatethread_t* thread);
int TPipe_GenericOpenAIEnv_clearApiKey(graal_isolatethread_t* thread);
int TPipe_BedrockEnv_setKeys(graal_isolatethread_t* thread, const char* public_key, const char* secret_key);
int TPipe_BedrockEnv_getKeys(graal_isolatethread_t* thread, char* public_buffer, int* public_size, char* secret_buffer, int* secret_size);
int TPipe_BedrockEnv_setInferenceConfigFile(graal_isolatethread_t* thread, const char* path);
int TPipe_BedrockEnv_resetInferenceConfig(graal_isolatethread_t* thread);
int TPipe_BedrockEnv_loadInferenceConfig(graal_isolatethread_t* thread);
int TPipe_BedrockEnv_getInferenceProfileId(graal_isolatethread_t* thread, const char* model_id, char* buffer, int* buffer_size);
int TPipe_BedrockEnv_searchModels(graal_isolatethread_t* thread, const char* query, char* buffer, int* buffer_size);
int TPipe_BedrockEnv_getModelsByProvider(graal_isolatethread_t* thread, const char* provider, char* buffer, int* buffer_size);
int TPipe_BedrockEnv_getAllModels(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_BedrockEnv_searchModelsAdvanced(graal_isolatethread_t* thread, const char* region, const char* provider, const char* exact_model, char* buffer, int* buffer_size);
int TPipe_BedrockEnv_bindInferenceProfile(graal_isolatethread_t* thread, const char* model_id, const char* profile_id);
int TPipe_BedrockMantleEnv_setAccessKeyId(graal_isolatethread_t* thread, const char* value);
int TPipe_BedrockMantleEnv_clearAccessKeyId(graal_isolatethread_t* thread);
int TPipe_BedrockMantleEnv_setSecretAccessKey(graal_isolatethread_t* thread, const char* value);
int TPipe_BedrockMantleEnv_clearSecretAccessKey(graal_isolatethread_t* thread);
int TPipe_BedrockMantleEnv_setSessionToken(graal_isolatethread_t* thread, const char* value, int has_value);
int TPipe_BedrockMantleEnv_clearSessionToken(graal_isolatethread_t* thread);
int TPipe_BedrockMantleEnv_setRegion(graal_isolatethread_t* thread, const char* value);
int TPipe_BedrockMantleEnv_clearRegion(graal_isolatethread_t* thread);
int TPipe_BedrockMantleEnv_resolveAccessKeyId(graal_isolatethread_t* thread, char* buffer, int* buffer_size, int* has_value);
int TPipe_BedrockMantleEnv_resolveSecretAccessKey(graal_isolatethread_t* thread, char* buffer, int* buffer_size, int* has_value);
int TPipe_BedrockMantleEnv_resolveSessionToken(graal_isolatethread_t* thread, char* buffer, int* buffer_size, int* has_value);
int TPipe_BedrockMantleEnv_resolveRegion(graal_isolatethread_t* thread, char* buffer, int* buffer_size, int* has_value);
int TPipe_BedrockMantleEnv_hasCredentials(graal_isolatethread_t* thread);
int TPipe_OllamaEndpoints_init(graal_isolatethread_t* thread, const char* ip, int port);
int TPipe_OllamaEndpoints_getGenerate(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getChat(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getPull(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getPush(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getCreate(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getDelete(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getCopy(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getList(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getRunning(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getShow(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getEmbeddings(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEndpoints_getVersion(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_GenericSse_parseLineJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_GenericSse_parseChunkJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
int TPipe_GenericSse_extractContentFromLine(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
int TPipe_OpenRouterSse_parseLineJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_OpenRouterSse_parseChunkJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
int TPipe_OpenRouterSse_extractContentFromLine(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
int TPipe_AnthropicSse_parseLineJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_AnthropicSse_parseChunkJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
int TPipe_AnthropicSse_extractContentFromLine(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
/* Retained provider chunk handles preserve the public extractContent(chunk)
 * overload and expose the complete provider chunk fields to C callers. */
tpipe_handle_t TPipe_GenericSse_parseChunkHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_GenericSse_extractContent(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericSse_getChunkJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericSse_getChunkFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_GenericSse_releaseChunk(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenRouterSse_parseChunkHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OpenRouterSse_extractContent(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterSse_getChunkJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterSse_getChunkFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OpenRouterSse_releaseChunk(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenRouterRequestBuilderFactory_getBuilder(graal_isolatethread_t* thread, const char* model);
int TPipe_OpenRouterModelBuilder_canHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model);
int TPipe_OpenRouterModelBuilder_buildRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* input, char* buffer, int* buffer_size);
int TPipe_OpenRouterModelBuilder_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenRouterChatResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OpenRouterChatResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterChatResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OpenRouterChatResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenRouterErrorResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OpenRouterErrorResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterErrorResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OpenRouterErrorResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_GenericOpenAI_ErrorResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_GenericOpenAI_ErrorResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ErrorResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ErrorResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_GenericOpenAI_ChatResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_GenericOpenAI_ChatResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ChatResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ChatResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenRouterChatRequest_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OpenRouterChatRequest_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterChatRequest_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OpenRouterChatRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_GenericOpenAI_ChatRequest_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_GenericOpenAI_ChatRequest_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ChatRequest_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ChatRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAI_RequestSerializer_fromGenericOpenAIJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_AnthropicMessagesRequest_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_AnthropicMessagesRequest_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AnthropicMessagesRequest_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_AnthropicMessagesRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_AnthropicMessagesResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_AnthropicMessagesResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AnthropicMessagesResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_AnthropicMessagesResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenAIResponsesRequest_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OpenAIResponsesRequest_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesRequest_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OpenAIResponsesResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OpenAIResponsesResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_AnthropicSse_parseChunkHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_AnthropicSse_extractContent(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AnthropicSse_getChunkJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_AnthropicSse_getChunkFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_AnthropicSse_releaseChunk(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericSse_iterateLines(graal_isolatethread_t* thread, const char* input, tpipe_callback_token_t chunk_token, tpipe_callback_token_t done_token, char* buffer, int* buffer_size);
int TPipe_OpenRouterSse_iterateLines(graal_isolatethread_t* thread, const char* input, tpipe_callback_token_t chunk_token, tpipe_callback_token_t done_token, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesSse_parseLineJson(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesSse_extractTextDeltaFromLine(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
int TPipe_OpenAIResponsesSse_extractContentDeltaFromLine(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size, int* has_value);
tpipe_handle_t TPipe_OpenAIResponsesSse_parseLineHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OpenAIResponsesSse_extractTextDelta(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* has_value);
int TPipe_OpenAIResponsesSse_extractContentDelta(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* has_value);
int TPipe_OpenAIResponsesSse_isTerminal(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenAIResponsesSse_getEventJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesSse_getEventFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OpenAIResponsesSse_releaseEvent(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAI_ResponseShape_stripThinkTags(graal_isolatethread_t* thread, const char* input, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_uriEncode(graal_isolatethread_t* thread, const char* input, int encode_slash, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_canonicalUri(graal_isolatethread_t* thread, const char* input, int has_input, int re_encode, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_canonicalQueryString(graal_isolatethread_t* thread, const char* input, int has_input, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_formatAmzDate(graal_isolatethread_t* thread, int64_t epoch_millis, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_sha256Hex(graal_isolatethread_t* thread, const char* payload, int payload_length, char* buffer, int* buffer_size);
/* Raw HMAC output is exactly 32 bytes and is not NUL-terminated. */
int TPipe_GenericOpenAI_SigV4_hmacSha256(graal_isolatethread_t* thread, const char* key, int key_length, const char* data, int data_length, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_hmacSha256Hex(graal_isolatethread_t* thread, const char* key, int key_length, const char* data, int data_length, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_signRequest(graal_isolatethread_t* thread, const char* access_key_id, const char* secret_access_key, const char* session_token, int has_session_token, const char* region, const char* service, const char* method, const char* url, const char* headers_json, const char* body, int body_length, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_SigV4_signStreamingRequest(graal_isolatethread_t* thread, const char* access_key_id, const char* secret_access_key, const char* session_token, int has_session_token, const char* region, const char* service, const char* method, const char* url, const char* headers_json, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_ChunkedSigV4_signChunk(graal_isolatethread_t* thread, const char* access_key_id, const char* secret_access_key, const char* session_token, int has_session_token, const char* region, const char* service, const char* previous_signature, const char* chunk_bytes, int chunk_length, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_BedrockMantleConfiguration_endpoint(graal_isolatethread_t* thread, const char* region, const char* model_id, int responses, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_BedrockMantleConfiguration_json(graal_isolatethread_t* thread, const char* region, const char* model_id, int responses, char* buffer, int* buffer_size);
int TPipe_GenericOpenAI_BedrockMantleConfiguration_field(graal_isolatethread_t* thread, const char* region, const char* model_id, int responses, int field, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_enableStreaming(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/*  Cycle 288: 20 public OllamaPipe fluent-builder entry points. These
 *  call the provider methods so inherited state and endpoint side effects
 *  retain their JVM semantics. Nullable Kotlin parameters use has_value. */

int TPipe_OllamaPipe_useLegacyApi(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_useChatApi(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_enableStreaming(graal_isolatethread_t* thread, tpipe_handle_t handle, int show_reasoning, int stream_reasoning);
int TPipe_OllamaPipe_disableStreaming(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_enableThink(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_setMinPBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, float value);
int TPipe_OllamaPipe_setTypicalPBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, float value);
int TPipe_OllamaPipe_setMirostatBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int mode, float eta, int has_eta, float tau, int has_tau);
int TPipe_OllamaPipe_setRepeatLastNBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setPresencePenaltyBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, float value);
int TPipe_OllamaPipe_setPresencePenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, float value);
int TPipe_OllamaPipe_setFrequencyPenaltyBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, float value);
int TPipe_OllamaPipe_setGpuSettingsBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int num_gpu, int main_gpu, int has_main_gpu);
int TPipe_OllamaPipe_setNumThreadBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setBatchSizeBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setNumaBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setNumCtxBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setLowVramBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setVocabOnlyBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setUseMmapBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setUseMlockBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_setPenalizeNewlineBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);

/* Cycle 289: provider streaming callback bindings. The callback token must
 * have been registered with TPipe_RegisterLambda using kind 1 or 2. */
int TPipe_BedrockPipe_setStreamingCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token, int propagate_to_children, int propagate_to_reasoning);
int TPipe_OllamaPipe_setStreamingCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_OllamaPipe_enableStreamingWithCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token, int show_reasoning, int stream_reasoning);
int TPipe_OpenRouterPipe_setStreamingCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_GenericOpenAIPipe_setStreamingCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token, int propagate_to_children, int propagate_to_reasoning);

/*  Cycle 220: 14 new TPipe_OllamaConfig* entry points for
 *  the OllamaConfiguration data class from TPipe-Defaults.
 *   - 1 factory:    TPipe_OllamaConfig_create
 *  - 1 release:    TPipe_OllamaConfig_release
 *  - 2 model:      TPipe_OllamaConfig_getModel/setModel
 *  - 2 pipeCount:  TPipe_OllamaConfig_getPipeCount/setPipeCount
 *  - 2 host:       TPipe_OllamaConfig_getHost/setHost
 *  - 2 port:       TPipe_OllamaConfig_getPort/setPort
 *  - 2 timeout:    TPipe_OllamaConfig_getTimeout (int64_t) /setTimeout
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
int64_t TPipe_OllamaConfig_getTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaConfig_setTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value);
int TPipe_OllamaConfig_getUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaConfig_setUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaConfig_validate(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_OpenRouterPipe_getRepetitionPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_OpenRouterPipe_setRepetitionPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_OpenRouterPipe_getToolChoice(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setToolChoice(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getResponseFormatJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setResponseFormatJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getReasoningConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setReasoningConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getCacheControlJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setCacheControlJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getProviderPreferencesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setProviderPreferencesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getPluginsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setPluginsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterPipe_getModalitiesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterPipe_setModalitiesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);

/* Cycle 335: direct bindings for OpenRouterPipe's complex public builders.
 * These invoke the provider methods themselves; JSON is only the C transport
 * for provider-owned value objects. */
int TPipe_OpenRouterPipe_setToolsDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setToolChoiceDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setReasoningConfigDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setReasoningEffortDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setProviderPreferencesDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setCacheControlDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setPluginsDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setResponseFormatDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* type, const char* schema, int has_schema);
int TPipe_OpenRouterPipe_setApiKeyDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setBaseUrlDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setHttpRefererDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setOpenRouterTitleDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setStreamingEnabledDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OpenRouterPipe_setServiceTierDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setSessionIdDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setFrequencyPenaltyDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_OpenRouterPipe_setLogprobsDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OpenRouterPipe_setTopLogprobsDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OpenRouterPipe_setMinPDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_OpenRouterPipe_setTopADirect(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_OpenRouterPipe_setOpenRouterTopKDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OpenRouterPipe_setOpenRouterRepetitionPenaltyDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, double value);
int TPipe_OpenRouterPipe_setParallelToolCallsDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OpenRouterPipe_setStructuredOutputsDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OpenRouterPipe_setModalitiesDirectJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setVerbosityDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OpenRouterPipe_setOpenRouterUserDirect(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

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

/* Codex OAuth Defaults configuration. Nullable path getters encode null as "null";
 * nullable setters use has_value=0 to restore null and has_value=1 to set value. */
tpipe_handle_t TPipe_CodexConfig_create(graal_isolatethread_t* thread, const char* model);
int TPipe_CodexConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CodexConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CodexConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_CodexConfig_getPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CodexConfig_setPipeCount(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_CodexConfig_getCredentialStorePath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CodexConfig_setCredentialStorePath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_CodexConfig_getImportCodexCliCredentialsIfMissing(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CodexConfig_setImportCodexCliCredentialsIfMissing(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_CodexConfig_getCliAuthFile(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_CodexConfig_setCliAuthFile(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_CodexConfig_validate(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_CodexConfig_getManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CodexConfig_setManifoldMemoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t memory_handle);

/* Codex OAuth credentials are secret-bearing typed handles; JSON uses the original Kotlin serializer. */
tpipe_handle_t TPipe_CodexOAuthCredentials_createFromJson(graal_isolatethread_t* thread, const char* json);
int TPipe_CodexOAuthCredentials_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, int encode_defaults, char* buffer, int* buffer_size);
int TPipe_CodexOAuthCredentials_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Explicit-path Codex credential persistence. createForPath does not read the path;
 * load returns 0 when no profile exists. Credentials handles may contain bearer secrets.
 * delete returns 1 when a file was deleted, 0 when absent, or a negative error. */
tpipe_handle_t TPipe_CodexCredentialStore_createForPath(graal_isolatethread_t* thread, const char* path);
int TPipe_CodexCredentialStore_getPath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_CodexCredentialStore_load(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CodexCredentialStore_save(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t credentials_handle);
int TPipe_CodexCredentialStore_delete(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CodexCredentialStore_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* CodexAuthManager uses the selected CodexConfiguration's path/import defaults. */
tpipe_handle_t TPipe_CodexAuthManager_createFromConfig(graal_isolatethread_t* thread, tpipe_handle_t configuration);
int TPipe_CodexAuthManager_getCurrentAccountJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
/* Contains a bearer token; never log or persist this JSON without secret handling. */
int TPipe_CodexAuthManager_getAuthorizationHeadersJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_CodexAuthManager_getCredentialStore(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* Returns 1 when a refresh occurred, 0 when credentials were already current, or a negative error. */
int TPipe_CodexAuthManager_refreshIfNeeded(graal_isolatethread_t* thread, tpipe_handle_t handle, int force);
/* Logout returns 1 when a profile was deleted, 0 when absent, or a negative error. */
int TPipe_CodexAuthManager_logout(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* Request returns a typed opaque challenge handle; it holds the session ID needed for completion. */
tpipe_handle_t TPipe_CodexAuthManager_requestDeviceCode(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* Display JSON contains verificationUrl and userCode only, never the opaque session ID. */
int TPipe_CodexDeviceCode_getDisplayJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
/* Polls/exchanges the challenge and returns non-secret account metadata as JSON. */
int TPipe_CodexAuthManager_completeDeviceLogin(
    graal_isolatethread_t* thread,
    tpipe_handle_t auth_manager,
    tpipe_handle_t device_code,
    char* buffer,
    int* buffer_size);
int TPipe_CodexDeviceCode_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* The HTTP client is retained until TPipe_shutdown/TPipe_finalize even after handle release. */
int TPipe_CodexAuthManager_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Catalog refresh is explicit so C size-query/readback calls never repeat network requests.
 * Empty base_url/client_version selects the JVM Codex defaults. */
tpipe_handle_t TPipe_CodexModelCatalog_createFromAuthManager(
    graal_isolatethread_t* thread,
    tpipe_handle_t auth_manager,
    const char* base_url,
    const char* client_version);
int TPipe_CodexModelCatalog_refreshModels(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    int force_refresh);
/* JSON is null until a successful refresh; otherwise it contains every normalized model field. */
int TPipe_CodexModelCatalog_getModelsJson(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    char* buffer,
    int* buffer_size);
/* Includes models, ETag, and fetchedAtMillis; JSON is null before the first successful refresh. */
int TPipe_CodexModelCatalog_getLastCatalogJson(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    char* buffer,
    int* buffer_size);
int TPipe_CodexModelCatalog_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Codex_Values_normalize(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);

/* AgentCore's memory codec operations delegate to the selected-main Kotlin object.
 * Chunks are exposed as a count plus indexed string reads; an out-of-range index
 * returns TPIPE_ERR_INVALID_ARGUMENT. */
int TPipe_AgentCore_MemoryCodec_getMaxPayloadChars(graal_isolatethread_t* thread);
int TPipe_AgentCore_MemoryCodec_encode(
    graal_isolatethread_t* thread,
    const char* serialized,
    char* buffer,
    int* buffer_size);
int TPipe_AgentCore_MemoryCodec_decode(
    graal_isolatethread_t* thread,
    const char* encoded,
    char* buffer,
    int* buffer_size);
int TPipe_AgentCore_MemoryCodec_checksum(
    graal_isolatethread_t* thread,
    const char* serialized,
    char* buffer,
    int* buffer_size);
int TPipe_AgentCore_MemoryCodec_chunkCount(graal_isolatethread_t* thread, const char* encoded);
int TPipe_AgentCore_MemoryCodec_chunkAt(
    graal_isolatethread_t* thread,
    const char* encoded,
    int index,
    char* buffer,
    int* buffer_size);

/* Namespace expansion delegates validation and precedence to AgentCore's public Kotlin types.
 * variables_json and overrides_json are optional JSON objects whose values must all be strings.
 * Configuration strategies use {"name":{"template":"...","variables":{...}}}. */
int TPipe_AgentCore_MemoryNamespaceTemplate_expand(
    graal_isolatethread_t* thread,
    const char* template,
    const char* variables_json,
    const char* overrides_json,
    char* buffer,
    int* buffer_size);
int TPipe_AgentCore_MemoryNamespaceConfiguration_expand(
    graal_isolatethread_t* thread,
    const char* strategies_json,
    const char* strategy_name,
    const char* overrides_json,
    char* buffer,
    int* buffer_size);
/* These stateless JSON projections invoke AgentCore's JVM data-class constructors and getters.
 * MemoryConfig resolves omitted Kotlin constructor defaults; MemoryManifest includes its schema/codec defaults. */
int TPipe_AgentCore_MemoryConfig_resolve(
    graal_isolatethread_t* thread,
    const char* config_json,
    char* buffer,
    int* buffer_size);
int TPipe_AgentCore_MemoryManifest_resolve(
    graal_isolatethread_t* thread,
    const char* manifest_json,
    char* buffer,
    int* buffer_size);

/* AgentCore root-handle routes expose the configured client bundle that the memory
 * cluster above builds on. Config resolves the JSON document, createFromJson retains
 * the clients as a handle, getRegion/getConfigJson project their values, close tears
 * the clients down while keeping the handle, and release drops the handle. Handles
 * are 0 when the feature is compiled out or the document is null; every route returns
 * TPIPE_ERR_FEATURE_DISABLED while the AgentCore feature is disabled. */
int TPipe_AgentCore_Config_resolve(
    graal_isolatethread_t* thread,
    const char* config_json,
    char* buffer,
    int* buffer_size);
tpipe_handle_t TPipe_AgentCore_Clients_createFromJson(
    graal_isolatethread_t* thread,
    const char* config_json);
int TPipe_AgentCore_Clients_getRegion(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    char* buffer,
    int* buffer_size);
int TPipe_AgentCore_Clients_getConfigJson(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    char* buffer,
    int* buffer_size);
int TPipe_AgentCore_Clients_close(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_AgentCore_Clients_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* AgentCore runtime wire-JSON codec: the JVM's exact wire protocol for the runtime host. */
int TPipe_AgentCore_RuntimeJson_decodeRequest(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_encodeRequest(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_decodeResponse(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_decodePing(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_decodeStreamEvent(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_encodeResponse(
    graal_isolatethread_t* thread, const char* json, int include_session_id, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_encodeError(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_encodePing(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeJson_encodeStreamEvent(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_ShellFrame_decode(
    graal_isolatethread_t* thread, const char* hex, char* buffer, int* buffer_size);
int TPipe_AgentCore_ShellStatus_decode(
    graal_isolatethread_t* thread, const char* payload, char* buffer, int* buffer_size);
int TPipe_AgentCore_AgUi_encodeEvent(
    graal_isolatethread_t* thread, const char* json, const char* format, char* buffer, int* buffer_size);
int TPipe_AgentCore_AgUi_mapEvents(
    graal_isolatethread_t* thread, const char* json, const char* phase, const char* phase_argument,
    char* buffer, int* buffer_size);
int TPipe_AgentCore_AgUi_decodeInput(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_AgUi_mapToP2P(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_LegacyAgUi_encodeSse(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);

/* AgentCore policy / observability / gateway-credentials (pure, offline-testable). */
int TPipe_AgentCore_TraceAttr_isSensitive(
    graal_isolatethread_t* thread, const char* key);
int TPipe_AgentCore_TraceAttr_filterMetadata(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_TraceAttr_keys(
    graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_AgentCore_Policy_evaluate(
    graal_isolatethread_t* thread, const char* action, const char* arguments_json);
int TPipe_AgentCore_PolicySession_header(
    graal_isolatethread_t* thread, const char* session_id, char* buffer, int* buffer_size);
int TPipe_AgentCore_PolicyToolSession_normalize(
    graal_isolatethread_t* thread, const char* doc_json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RuntimeValue_normalize(
    graal_isolatethread_t* thread, const char* doc_json, char* buffer, int* buffer_size);
int TPipe_AgentCore_ConfigValues_normalize(
    graal_isolatethread_t* thread, const char* doc_json, char* buffer, int* buffer_size);
int TPipe_AgentCore_EvalMemoryValues_normalize(
    graal_isolatethread_t* thread, const char* doc_json, char* buffer, int* buffer_size);
int TPipe_AgentCore_ShellCodec(
    graal_isolatethread_t* thread, const char* doc_json, char* buffer, int* buffer_size);
int TPipe_AgentCore_ParsePaymentChallenge(
    graal_isolatethread_t* thread, const char* challenge, char* buffer, int* buffer_size);
int TPipe_AgentCore_Identity_value(
    graal_isolatethread_t* thread, const char* op_json, char* buffer, int* buffer_size);
int TPipe_AgentCore_GatewayConfig_toMcp(
    graal_isolatethread_t* thread, const char* config_json, char* buffer, int* buffer_size);
int TPipe_AgentCore_GatewaySigV4_sign(
    graal_isolatethread_t* thread, const char* doc_json, const char* body, int body_length, char* buffer, int* buffer_size);
int TPipe_AgentCore_EvalTrace_toRecords(
    graal_isolatethread_t* thread, const char* events_json, int include_content, char* buffer, int* buffer_size);
int TPipe_AgentCore_GatewayCreds_normalize(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_RegistryBatchGet_normalize(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_DatasetResult_normalize(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_EvalInsights_build(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_AgentCore_MemoryException_normalize(
    graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);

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

/* Extended nullable fields of OpenRouterConfiguration. */
int TPipe_OpenRouterConfig_getReasoningEffort(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setReasoningEffort(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getCacheControl(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setCacheControl(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getVerbosity(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setVerbosity(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getUser(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setUser(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterConfig_getParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterConfig_getStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterConfig_getTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterConfig_getTopK(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setTopK(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_OpenRouterConfig_getMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setMinP(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_OpenRouterConfig_getTopA(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setTopA(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);
int TPipe_OpenRouterConfig_getRepetitionPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double* out_value, int* out_has_value);
int TPipe_OpenRouterConfig_setRepetitionPenalty(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);

/* Complex provider-owned OpenRouterConfiguration fields, transported as JSON. */
int TPipe_OpenRouterConfig_getProviderPreferencesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setProviderPreferencesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getPluginsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setPluginsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_getResponseFormatJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterConfig_setResponseFormatJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_OpenRouterConfig_validate(graal_isolatethread_t* thread, tpipe_handle_t handle);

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

int TPipe_GenericOpenAIPipe_getStreamingFinishReason(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setStreamingFinishReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_getResponseFormatJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setResponseFormatJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_getReasoningConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setReasoningConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_getCacheControlJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setCacheControlJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_getToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIPipe_getModalitiesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setModalitiesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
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
int TPipe_GenericOpenAIConfig_getAppTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setAppTitle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_GenericOpenAIConfig_getSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIConfig_getVerbosity(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setVerbosity(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIConfig_getReasoningEffort(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIConfig_setReasoningEffort(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_GenericOpenAIConfig_getParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_GenericOpenAIConfig_setParallelToolCalls(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_GenericOpenAIConfig_getStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_GenericOpenAIConfig_setStructuredOutputs(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_GenericOpenAIConfig_validate(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
 *   - 1 ts:         TPipe_TraceEvent_getTs (int64_t)
 *   - 1 type:       TPipe_TraceEvent_getType
 *   - 1 payload:    TPipe_TraceEvent_getPayloadJson (JsonElement)
 *
 *  TraceSummary (5 per-field + 2 lifecycle = 7):
 *   - 1 factory:    TPipe_TraceSummary_create
 *   - 1 release:    TPipe_TraceSummary_release
 *   - 1 id:         TPipe_TraceSummary_getId
 *   - 1 timestamp:  TPipe_TraceSummary_getTimestamp (int64_t)
 *   - 1 name:       TPipe_TraceSummary_getName
 *   - 1 status:     TPipe_TraceSummary_getStatus
 *   - 1 kind:       TPipe_TraceSummary_getKind (nullable) */

tpipe_handle_t TPipe_TraceEvent_create(graal_isolatethread_t* thread, const char* event_id, int64_t ts, const char* type, const char* payload_json);
int TPipe_TraceEvent_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceEvent_getEventId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_TraceEvent_getTs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceEvent_getType(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceEvent_getPayloadJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_TraceSummary_create(graal_isolatethread_t* thread, const char* id, int64_t timestamp, const char* name, const char* status);
tpipe_handle_t TPipe_TraceSummary_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceSummary_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceSummary_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_TraceSummary_getTimestamp(graal_isolatethread_t* thread, tpipe_handle_t handle);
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

/*  Cycle 293: public BedrockPipe standalone guardrail operations. The
 *  provider-owned suspend methods execute unchanged; AWS SDK responses are
 *  exposed as structured JSON through the size-query protocol. */

int TPipe_BedrockPipe_applyGuardrailStandaloneJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* content, const char* source, int full_output, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_applyGuardrailPrecheckJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* content_json, char* buffer, int* buffer_size);

/*  Cycle 291: concrete Nova provider pipes. NovaPipe and NovaCanvasPipe
 *  use the BEDROCK_PIPE handle kind, so inherited Bedrock/Pipe accessors
 *  remain available. NovaCanvas enum setters use the declaration order:
 *  TaskType TEXT_IMAGE, IMAGE_VARIATION, COLOR_GUIDED_GENERATION,
 *  BACKGROUND_REMOVAL; ControlMode CANNY_EDGE, SEGMENTATION. */

tpipe_handle_t TPipe_NovaPipe_create(graal_isolatethread_t* thread);
int TPipe_NovaPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_NovaCanvasPipe_create(graal_isolatethread_t* thread);
int TPipe_NovaCanvasPipe_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_NovaCanvasPipe_setTaskTypeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_NovaCanvasPipe_setImageDimensions(graal_isolatethread_t* thread, tpipe_handle_t handle, int width, int height);
int TPipe_NovaCanvasPipe_setNumberOfImages(graal_isolatethread_t* thread, tpipe_handle_t handle, int count);
int TPipe_NovaCanvasPipe_setCfgScale(graal_isolatethread_t* thread, tpipe_handle_t handle, double scale);
int TPipe_NovaCanvasPipe_setNegativeText(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_NovaCanvasPipe_setSimilarityStrength(graal_isolatethread_t* thread, tpipe_handle_t handle, double strength);
int TPipe_NovaCanvasPipe_setControlModeOrdinal(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_NovaCanvasPipe_setColorsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*  Cycle 292: public BedrockPipe request JSON builders. Each builder keeps
 *  the JVM provider implementation authoritative for model-specific request
 *  shape, prompt/context injection, tools, caching, guardrails, and inference
 *  settings. Results use the standard size-query string protocol. */

int TPipe_BedrockPipe_buildNovaRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_buildMiniMaxRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_buildClaudeRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_buildGptOssRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_buildGlmRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_buildQwenRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_buildGenericRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* prompt, char* buffer, int* buffer_size);

/* Cycle 294: opaque Bedrock Converse content-block/request objects.
 * method_ordinal selects the public builder in this order:
 * GPT-OSS, GLM, DeepSeek, Claude, Nova, MiniMax, Kimi, Titan,
 * AI21, Cohere, Llama, Mistral, generic, Qwen. */
int64_t TPipe_BedrockContentBlock_createText(graal_isolatethread_t* thread, const char* text);
int64_t TPipe_BedrockContentBlock_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_BedrockContentBlock_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockContentBlock_getText(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockContentBlock_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_BedrockPipe_buildConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, int method_ordinal, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildGptOssConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildGlmConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildDeepSeekConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildClaudeConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildNovaConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildMiniMaxConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildKimiConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildTitanConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildAI21ConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildCohereConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildLlamaConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildMistralConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildGenericConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int64_t TPipe_BedrockPipe_buildQwenConverseRequestHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, const char* content_block_handles_json);
int TPipe_Bedrock_streamOutputToTerminal(graal_isolatethread_t* thread, const char* pipe_handles_json);
int TPipe_Bedrock_streamPipelineOutputToTerminal(graal_isolatethread_t* thread, tpipe_handle_t pipeline_handle);
int TPipe_BedrockConverseRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockConverseRequest_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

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

/* Cycle 411: public MCP converter, builder, and parser entrypoints. */
tpipe_handle_t TPipe_MCP_createPcpBuilder(graal_isolatethread_t* thread);
int TPipe_MCP_releasePcpBuilder(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_pcpBuilderBuildPcpContext(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_pcpBuilderAddTPipeFunction(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* description, const char* params_json);
int TPipe_MCP_pcpBuilderAddStdioCommand(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* command, const char* args_json, const char* permissions_json);
int TPipe_MCP_promptProviderListPromptsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_promptProviderGetPromptJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* arguments_json, char* buffer, int* buffer_size);
int TPipe_MCP_toolRegistryListToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_toolRegistryCallToolJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* arguments_json, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createCapabilityConfig(graal_isolatethread_t* thread, int tools_enabled, int resources_enabled, int prompts_enabled, int logging_enabled, int completions_enabled);
int TPipe_MCP_releaseCapabilityConfig(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_capabilityConfigGetFlag(graal_isolatethread_t* thread, tpipe_handle_t handle, int flag_ordinal);
tpipe_handle_t TPipe_MCP_capabilityConfigBuildServerCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_serverCapabilitiesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_releaseServerCapabilities(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_createServerHost(graal_isolatethread_t* thread, tpipe_handle_t pcp_context_handle, tpipe_handle_t capabilities_handle, const char* server_info_json, int has_server_info);
int TPipe_MCP_releaseServerHost(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_serverHostGetPcpContextHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_serverHostGetServerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_serverHostRunOnce(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_serverHostRunLoop(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_serverHostShutdown(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_createSessionManager(graal_isolatethread_t* thread, tpipe_handle_t server_handle, tpipe_handle_t pcp_context_handle, int concurrency_mode_ordinal);
int TPipe_MCP_releaseSessionManager(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_sessionManagerGetActiveSessionIdsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_sessionManagerGetSessionCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_sessionManagerGetContextForSession(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* session_id);
int TPipe_MCP_sessionManagerGetClientInfoForSession(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* session_id, char* buffer, int* buffer_size);
int TPipe_MCP_sessionManagerRegisterLifecycleCallbacks(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t connect_token, uint64_t disconnect_token);
int TPipe_MCP_sessionManagerRemoveSessionContext(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* session_id);
int TPipe_MCP_sessionManagerClearAllContexts(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_sessionManagerGetSessionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_sessionManagerGetSessionHandlesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_serverSessionGetSessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_serverSessionGetClientVersionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_serverSessionGetClientCapabilitiesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_serverSessionRequestJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
/* Sends a request with RequestOptions JSON:
 * {"relatedRequestId":<json id>,"resumptionToken":"...","timeoutMs":1234}.
 * progress_token and resumption_token use VOID_STRING_CALLBACK (kind 9). */
int TPipe_MCP_serverSessionRequestJsonWithOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json,
                                                  const char* options_json, uint64_t progress_token, uint64_t resumption_token,
                                                  char* buffer, int* buffer_size);
int TPipe_MCP_serverSessionNotificationJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* notification_json, const char* related_request_id_json, int has_related_request_id);
int TPipe_MCP_serverSessionClose(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_serverSessionRegisterLifecycleCallbacks(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t initialized_token, uint64_t close_token);
int TPipe_MCP_releaseServerSession(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_resourceProviderListResourcesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_resourceProviderReadResourceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* uri, char* buffer, int* buffer_size);
int TPipe_MCP_rootsProviderListRootsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_pipeSetContextJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_MCP_pipeConvertAndApplyMcp(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_MCP_pipeExportToMcpJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_pipeConvertPcpToMcp(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_createBridgeServerHost(graal_isolatethread_t* thread, const char* value);
int TPipe_MCP_releaseBridgeServerHost(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_bridgeServerHostGetPcpContextHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_bridgeServerHostGetServerHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_releaseServer(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_bridgeServerHostGetState(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_bridgeServerHostHandleRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
int TPipe_MCP_bridgeServerHostShutdown(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_createSamplingHandler(graal_isolatethread_t* thread, tpipe_handle_t pipe_handle);
int TPipe_MCP_releaseSamplingHandler(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_samplingHandlerHandleSamplingCreate(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_createResourceSubscriptionManager(graal_isolatethread_t* thread, tpipe_handle_t host_handle);
int TPipe_MCP_releaseResourceSubscriptionManager(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_resourceSubscriptionManagerSubscribe(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* uri, char* buffer, int* buffer_size);
int TPipe_MCP_resourceSubscriptionManagerUnsubscribe(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* subscription_id);
int TPipe_MCP_resourceSubscriptionManagerList(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_resourceSubscriptionManagerClose(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_resourceSubscriptionManagerSetChangedCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_MCP_bridgeMainRun(graal_isolatethread_t* thread, const char* args_json);
int TPipe_MCP_bridgeMainDispatch(graal_isolatethread_t* thread, const char* args_json);
int TPipe_MCP_httpHostRun(graal_isolatethread_t* thread, int port, const char* auth_key, int has_auth_key, const char* bind_address);
int TPipe_MCP_stdioHostRunOnce(graal_isolatethread_t* thread);
int TPipe_MCP_stdioHostRunLoop(graal_isolatethread_t* thread);
int TPipe_MCP_rootHttpHostRun(graal_isolatethread_t* thread, int port, const char* auth_key, int has_auth_key, const char* bind_address);
int TPipe_MCP_rootHttpHostRunWithCapabilities(graal_isolatethread_t* thread, int port, tpipe_handle_t capabilities_handle, const char* auth_key, int has_auth_key, const char* bind_address);
int TPipe_MCP_rootStdioHostRunOnce(graal_isolatethread_t* thread);
int TPipe_MCP_rootStdioHostRunLoop(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_MCP_createProtocolHandler(graal_isolatethread_t* thread, tpipe_handle_t pcp_context_handle);
int TPipe_MCP_releaseProtocolHandler(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_protocolHandlerGetState(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_protocolHandlerRoute(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request_json, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_pcpToMcpConvert(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_mcpToPcpConvert(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_buildMcpJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_buildMcpJsonFromPcp(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_MCP_parseJson(graal_isolatethread_t* thread, const char* value);
int TPipe_MCP_validateJson(graal_isolatethread_t* thread, const char* value);
int TPipe_MCP_extractToolsJson(graal_isolatethread_t* thread, const char* value, char* buffer, int* buffer_size);
int TPipe_MCP_extractResourcesJson(graal_isolatethread_t* thread, const char* value, char* buffer, int* buffer_size);
int TPipe_MCP_extractResourceTemplatesJson(graal_isolatethread_t* thread, const char* value, char* buffer, int* buffer_size);
int TPipe_MCP_extractPromptsJson(graal_isolatethread_t* thread, const char* value, char* buffer, int* buffer_size);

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
 *  McpJsonRpcResponse is declared in the following cycle-234 block;
 *  its nested error handle pair is added in cycle 249 below.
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
tpipe_handle_t TPipe_TraceAuthRequest_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceAuthRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceAuthRequest_getKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthRequest_getUsername(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthRequest_getPassword(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_TraceAuthResponse_create(graal_isolatethread_t* thread, const char* token);
tpipe_handle_t TPipe_TraceAuthResponse_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceAuthResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceAuthResponse_getToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthResponse_getRefreshToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceAuthResponse_getExpiresInMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t* out_value, int* out_has_value);
tpipe_handle_t TPipe_TraceRefreshRequest_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_TraceRefreshRequest_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceRefreshRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceRefreshRequest_getRefreshToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_TraceRefreshResponse_create(graal_isolatethread_t* thread, const char* token, const char* refresh_token, int64_t expires_in_ms);
int TPipe_TraceRefreshResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceRefreshResponse_getToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceRefreshResponse_getRefreshToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_TraceRefreshResponse_getExpiresInMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
 *   - 2 inference:  TPipe_BedrockGridConfig_getInferenceProfile, _setInferenceProfile
 *   - 1 useConverse: TPipe_BedrockGridConfig_getUseConverseApi (read-only)
 *
 *  OllamaGridConfiguration:
 *   - 1 factory:    TPipe_OllamaGridConfig_create
 *   - 1 release:    TPipe_OllamaGridConfig_release
 *   - 2 model:      TPipe_OllamaGridConfig_getModel, _setModel
 *   - 2 host:       TPipe_OllamaGridConfig_getHost, _setHost
 *   - 2 port:       TPipe_OllamaGridConfig_getPort, _setPort
 *   - 2 timeout:    TPipe_OllamaGridConfig_getTimeout (Long), _setTimeout
 *   - 2 useHttps:   TPipe_OllamaGridConfig_getUseHttps, _setUseHttps
 *
 *  The 4 nullable credential String fields on BedrockGridConfiguration
 *  (accessKey, secretKey, sessionToken, profileName) and the
 *  bearerToken String field on OllamaGridConfiguration are deferred
 *  to a follow-up cycle (full nullable String setters). */

tpipe_handle_t TPipe_BedrockGridConfig_create(graal_isolatethread_t* thread, const char* region, const char* model);
int TPipe_BedrockGridConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_BedrockGridConfig_getGridDefaultsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockGridConfig_setGridDefaultsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_BedrockGridConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockGridConfig_getRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setRegion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockGridConfig_getInferenceProfile(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setInferenceProfile(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockGridConfig_getUseConverseApi(graal_isolatethread_t* thread, tpipe_handle_t handle);

tpipe_handle_t TPipe_OllamaGridConfig_create(graal_isolatethread_t* thread, const char* model);
int TPipe_OllamaGridConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_OllamaGridConfig_getGridDefaultsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_getModel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaGridConfig_setModel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaGridConfig_getHost(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaGridConfig_setHost(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_OllamaGridConfig_getPort(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_setPort(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int64_t TPipe_OllamaGridConfig_getTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_setTimeout(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value);
int TPipe_OllamaGridConfig_getUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaGridConfig_setUseHttps(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaGridConfig_validate(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int TPipe_BedrockConfig_validate(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockConfig_make(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* region, const char* model);

int TPipe_BedrockGridConfig_getAccessKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setAccessKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockGridConfig_getSecretKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setSecretKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockGridConfig_getSessionToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setSessionToken(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockGridConfig_getProfileName(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockGridConfig_setProfileName(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockGridConfig_validate(graal_isolatethread_t* thread, tpipe_handle_t handle);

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
int64_t TPipe_DistributionGridRoleSeed_getDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridRoleSeed_setDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridRoleSeed_getRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int TPipe_HealthStoreInfo_getTtlMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t* out_value, int* out_has_value);
int TPipe_HealthStoreInfo_setTtlMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value, int has_value);
int TPipe_HealthStoreInfo_getPerTenantQuota(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_HealthStoreInfo_setPerTenantQuota(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

tpipe_handle_t TPipe_TraceListEnvelope_create(graal_isolatethread_t* thread, int total, int limit, int offset);
tpipe_handle_t TPipe_TraceListEnvelope_createJson(graal_isolatethread_t* thread, const char* json);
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

tpipe_handle_t TPipe_HealthEnvelope_create(graal_isolatethread_t* thread, const char* status, int64_t uptime_ms, const char* version);
int TPipe_HealthEnvelope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_getStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HealthEnvelope_setStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int64_t TPipe_HealthEnvelope_getUptimeMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_setUptimeMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value);
int64_t TPipe_HealthEnvelope_getTracesHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HealthEnvelope_setTracesHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_HealthEnvelope_getVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HealthEnvelope_setVersion(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int64_t TPipe_HealthEnvelope_getStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int64_t TPipe_DistributionGridBootstrapCatalog_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int64_t TPipe_HostedRegistryConfig_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_HostedRegistryConfig_setTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_HostedRegistryConfig_getStoreMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HostedRegistryConfig_setStoreMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_HostedRegistryConfig_getDurableFilePath(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_HostedRegistryConfig_setDurableFilePath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int64_t TPipe_HostedRegistryConfig_getPolicySettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int64_t TPipe_TrustedRegistrySource_getTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int64_t TPipe_TrustedRegistrySource_getAdmissionPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TrustedRegistrySource_setAdmissionPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_TrustedRegistrySource_getRequireVerificationEvidence(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_TrustedRegistrySource_setRequireVerificationEvidence(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_TrustedRegistrySource_getMinimumRemainingLeaseMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t* out_value, int* out_has_value);
int TPipe_TrustedRegistrySource_setMinimumRemainingLeaseMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value, int has_value);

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
int64_t TPipe_DistributionGridDefaults_getP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setP2pDescriptorHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridDefaults_getP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridDefaults_getRouterSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setRouterSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridDefaults_getWorkerSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setWorkerSeedHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridDefaults_getRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setRoutingPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridDefaults_getMemoryPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setMemoryPolicyHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridDefaults_getTraceConfigHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setTraceConfigHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_DistributionGridDefaults_getDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_DistributionGridDefaults_setDiscoveryMode(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_DistributionGridDefaults_getMaxHops(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_DistributionGridDefaults_setMaxHops(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_DistributionGridDefaults_getRpcTimeoutMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t* out_value, int* out_has_value);
int TPipe_DistributionGridDefaults_setRpcTimeoutMillis(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value, int has_value);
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
int64_t TPipe_DistributionGridDefaults_getRegistryMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setRegistryMetadataHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int64_t TPipe_DistributionGridDefaults_getTrustVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setTrustVerifierHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);
int TPipe_DistributionGridDefaults_getBootstrapRegistriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_DistributionGridDefaults_setBootstrapRegistriesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int64_t TPipe_DistributionGridDefaults_getDurableStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridDefaults_setDurableStoreHandle(graal_isolatethread_t* thread, tpipe_handle_t parent_handle, tpipe_handle_t child_handle);

/*  Cycle 249: 2 new TPipe_MCP_* entry points for the
 *  cross-handle `error` field on McpJsonRpcResponse.
 *
 *   - 1 getter:  TPipe_MCP_getMcpJsonRpcResponseErrorHandle
 *                (returns MCP_JSON_RPC_ERROR_V2 handle, 0 if null)
 *   - 1 setter:  TPipe_MCP_setMcpJsonRpcResponseErrorHandle
 *                (child_handle=0 clears the field) */

int64_t TPipe_MCP_getMcpJsonRpcResponseErrorHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
/* Cycle 280: remaining BedrockPipe configuration controls. Nullable string
 * getters return the literal "null" when the JVM field is null. Performance
 * latency uses the SDK values "standard" or "optimized". */
int TPipe_BedrockPipe_getCachingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_setCachingEnabled(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_BedrockPipe_getCacheControl(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setCacheControl(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_BedrockPipe_clearCaching(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_BedrockPipe_getPerformanceConfigLatency(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_getPerformanceConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setPerformanceConfigLatency(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
/* Invokes the provider's public setPerformanceConfig method; value is the
 * SDK wire spelling of PerformanceConfigLatency. */
int TPipe_BedrockPipe_setPerformanceConfig(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_getGuardrailTrace(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_setGuardrailTrace(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockPipe_getToolsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockPipe_getToolChoice(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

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
 *  - 1 icons getter:   TPipe_MCP_getMcpToolIconsHandle (returns int64_t, 0 if null/empty)
 *  - 1 icons setter:   TPipe_MCP_setMcpToolIconsHandle (parent_handle, child_handle; 0 clears)
 *  - 1 annot getter:   TPipe_MCP_getMcpToolAnnotationsHandle (returns int64_t, 0 if null)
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
 *   - 2 annotations:   TPipe_MCP_getMcpResourceAnnotationsHandle (returns int64_t, 0 if null)
 *                      TPipe_MCP_setMcpResourceAnnotationsHandle (parent, child; 0 clears)
 *
 *  McpPrompt (6):
 *   - 2 name:          TPipe_MCP_setMcpPromptName (String)
 *   - 2 description:   TPipe_MCP_setMcpPromptDescription (String, nullable)
 *   - 2 arguments:     TPipe_MCP_getMcpPromptArgumentsHandle (returns int64_t, 0 if null/empty)
 *                      TPipe_MCP_setMcpPromptArgumentsHandle (parent, child; 0 clears)
 *   - 2 annotations:   TPipe_MCP_getMcpPromptAnnotationsHandle (returns int64_t, 0 if null)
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
 *  - 3 nullable Long setters take (thread, handle, int64_t value, int has_value)
 *  - 1 nullable String setter takes (thread, handle, const char* value, int has_value)
 *  - 1 nullable enum ordinal setter takes (thread, handle, int value, int has_value)
 *  - The factory takes (thread) and returns a tpipe_handle_t.
 *
 *  Returns: 0 on success, -2 on invalid handle, -5 on
 *  out-of-range enum ordinal, -7 when PIPE feature is disabled. */

tpipe_handle_t TPipe_BedrockCallMetadata_create(graal_isolatethread_t* thread);
int TPipe_BedrockCallMetadata_setLatencyMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value, int has_value);
int TPipe_BedrockCallMetadata_setCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value, int has_value);
int TPipe_BedrockCallMetadata_setCacheWriteInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t value, int has_value);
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
 *   - 1 annotations:    TPipe_MCP_getMcpResourceTemplateAnnotationsHandle (returns int64_t, 0 if null)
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
int TPipe_MCP_setMcpAnnotationsAudienceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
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

/* MCP client roles (ABI-009): the consumer side of MCP. A native host could
 * already SERVE MCP through the server/bridge families above but had no way to
 * CONSUME a remote HTTP MCP server or a local stdio MCP server. Each route
 * delegates to com.TTT.Native.NativeBridgeKt and then to the unmodified
 * com.TTT.MCP.Client implementations.
 *
 * Handle-returning routes use the shared sentinel contract of this ABI:
 *   -7L  the PIPE feature group is compiled out,
 *   -6L  the handle registry is at capacity,
 *   -2L  the supplied handle is null or of the wrong kind,
 *   -1L  the operation failed and setLastError() carries the cause.
 * Int-returning routes use: 0 success, -7 FEATURE_DISABLED, -3 null argument,
 * -2 wrong/missing handle kind, -4 buffer too small, -1 failure.
 * Config _create routes parse a JSON document; callTool takes the tool name and
 * an arguments JSON object; the namespaced bind/_toPcpContext forms take an
 * optional namespace_prefix guarded by has_namespace_prefix. */

tpipe_handle_t TPipe_MCP_remoteClientConfig_create(graal_isolatethread_t* thread, const char* config_json);
int TPipe_MCP_remoteClientConfig_toJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_remoteClientConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_stdioClientConfig_create(graal_isolatethread_t* thread, const char* config_json);
int TPipe_MCP_stdioClientConfig_toJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_stdioClientConfig_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_remoteClient_create(graal_isolatethread_t* thread, tpipe_handle_t config_handle);
int TPipe_MCP_remoteClient_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_remoteClient_connect(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_remoteClient_sessionId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_remoteClient_listTools(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_remoteClient_listResources(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_remoteClient_listPrompts(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_remoteClient_callTool(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* arguments_json, char* buffer, int* buffer_size);
int TPipe_MCP_remoteClient_bindToolsToPcp(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pcp_context_handle);
int TPipe_MCP_remoteClient_bindToolsToPcpNamespaced(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pcp_context_handle, const char* namespace_prefix, int has_namespace_prefix);
tpipe_handle_t TPipe_MCP_remoteClient_toPcpContext(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* namespace_prefix, int has_namespace_prefix);
int TPipe_MCP_remoteClient_close(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_MCP_stdioClient_create(graal_isolatethread_t* thread, tpipe_handle_t config_handle);
int TPipe_MCP_stdioClient_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_stdioClient_connect(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_stdioClient_listTools(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_stdioClient_callTool(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* arguments_json, char* buffer, int* buffer_size);
int TPipe_MCP_stdioClient_close(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Cycle 353: programmatic TraceServer lifecycle. The Ktor engine is opaque
 * and must be stopped before its handle is released. Port 0 requests an
 * ephemeral HTTP port; wait should normally be 0 for a native host. */
tpipe_handle_t TPipe_TraceServer_start(graal_isolatethread_t* thread, int port, const char* host, int wait);
int TPipe_TraceServer_stop(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t grace_ms);
int TPipe_TraceServer_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Cycle 354: provider-owned TraceServer registry operations. JSON getters
 * preserve the registry DTO shape; session tokens are opaque UTF-8 strings. */
int TPipe_TraceServerRegistry_useInMemoryStore(graal_isolatethread_t* thread, int max_traces);
int TPipe_TraceServerRegistry_registerTrace(graal_isolatethread_t* thread, tpipe_handle_t payload_handle);
int TPipe_TraceServerRegistry_getAllSummariesJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TraceServerRegistry_createSession(graal_isolatethread_t* thread, const char* tenant, int64_t ttl_ms, int has_ttl, char* buffer, int* buffer_size);
int TPipe_TraceServerRegistry_createSessionPairJson(graal_isolatethread_t* thread, const char* tenant, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_TraceServerRegistry_tenantRateBucket(graal_isolatethread_t* thread, const char* tenant);
int TPipe_TraceServerRateBucket_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerRateBucket_size(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerRateBucket_add(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t timestamp);
int TPipe_TraceServerRateBucket_removeAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_TraceServerRateBucket_clear(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerRateBucket_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
/* Cycle 369: provider-owned registry collection surfaces. Collection handles
 * retain the JVM map/set; JSON is transport and WebSocket members are opaque
 * session handles. */
tpipe_handle_t TPipe_TraceServerRegistry_sessionsFor(graal_isolatethread_t* thread, const char* tenant);
tpipe_handle_t TPipe_TraceServerRegistry_clientSessions(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_TraceServerRegistry_defaultSessions(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_TraceServerSessionMap_getHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_TraceServerSessionMap_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_TraceServerSessionMap_getAllJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerSessionMap_keysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerSessionMap_size(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerSessionMap_containsKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_TraceServerSessionMap_putJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, const char* value);
int TPipe_TraceServerSessionMap_remove(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_TraceServerSessionMap_clear(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerSessionMap_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerClientSessions_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, char* buffer, int* buffer_size);
int TPipe_TraceServerClientSessions_getAllJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerClientSessions_keysJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerClientSessions_size(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerClientSessions_containsKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_TraceServerClientSessions_put(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key, int64_t expires_at);
int TPipe_TraceServerClientSessions_remove(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_TraceServerClientSessions_clear(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerClientSessions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TraceServerClientSessions_getHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
tpipe_handle_t TPipe_TraceClientSession_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceClientSession_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceClientSession_getTenant(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceClientSession_getKind(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceClientSession_getParentToken(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int64_t TPipe_TraceClientSession_getExpiresAt(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TraceServerRegistry_connectionsFor(graal_isolatethread_t* thread, const char* tenant);
tpipe_handle_t TPipe_TraceServerRegistry_subscribersFor(graal_isolatethread_t* thread, const char* pipeline_id, const char* tenant);
int TPipe_TraceServerWebSocketSet_size(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TraceServerWebSocketSet_getAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_TraceServerWebSocketSet_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketSet_contains(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t session_handle);
int TPipe_TraceServerWebSocketSet_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerRegistry_validateSession(graal_isolatethread_t* thread, const char* token, const char* tenant);
int TPipe_TraceServerRegistry_lookupSessionJson(graal_isolatethread_t* thread, const char* token, const char* tenant, char* buffer, int* buffer_size);
int TPipe_TraceServerRegistry_rotateRefreshJson(graal_isolatethread_t* thread, const char* refresh_token, const char* tenant, char* buffer, int* buffer_size);
int TPipe_TraceServerRegistry_clearTenantRateBuckets(graal_isolatethread_t* thread);
int TPipe_TraceServerRegistry_purgeExpired(graal_isolatethread_t* thread);
int TPipe_TraceServerRegistry_shutdown(graal_isolatethread_t* thread);
/* Cycle 370: provider registry authentication/configuration state. Callback
 * setters preserve nullable-vs-empty auth headers; JSON AuthConfig uses TTL
 * millisecond fields so it round-trips through the provider parser. */
int TPipe_TraceServerRegistry_getAgentAuthMechanismCallback(graal_isolatethread_t* thread);
int TPipe_TraceServerRegistry_setAgentAuthMechanismCallback(graal_isolatethread_t* thread, uint64_t token);
int TPipe_TraceServerRegistry_clearAgentAuthMechanismCallback(graal_isolatethread_t* thread);
int TPipe_TraceServerRegistry_getClientAuthMechanismCallback(graal_isolatethread_t* thread);
int TPipe_TraceServerRegistry_setClientAuthMechanismCallback(graal_isolatethread_t* thread, uint64_t token);
int TPipe_TraceServerRegistry_clearClientAuthMechanismCallback(graal_isolatethread_t* thread);
int TPipe_TraceServerRegistry_getAuthMode(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TraceServerRegistry_setAuthMode(graal_isolatethread_t* thread, const char* value);
int TPipe_TraceServerRegistry_getAuthConfigJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TraceServerRegistry_setAuthConfigJson(graal_isolatethread_t* thread, const char* json);
tpipe_handle_t TPipe_TraceServerRegistry_getStore(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_TraceServerRegistry_getPasswordHasher(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_TraceServerRegistry_getBroadcastScope(graal_isolatethread_t* thread);
int TPipe_TraceServerRegistry_getTraces(graal_isolatethread_t* thread);
/* Deferred provider store resolution. initializeStoreFromDirectory installs a
 * file-backed TraceStore over a directory and returns its handle (0 when the
 * PIPE feature is disabled or the store cannot be created);
 * getStoreInitializationFailure reports the recorded failure text, or an empty
 * string when none was recorded. */
tpipe_handle_t TPipe_TraceServerRegistry_initializeStoreFromDirectory(
    graal_isolatethread_t* thread,
    const char* directory);
int TPipe_TraceServerRegistry_getStoreInitializationFailure(
    graal_isolatethread_t* thread,
    char* buffer,
    int* buffer_size);
int TPipe_TraceServerCoroutineScope_isActive(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerCoroutineScope_cancel(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TraceServerCoroutineScope_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* Cycle 355: provider-owned TraceStore handles. Stores retain their original
 * persistence, filtering, event, and close semantics; JSON is transport only. */
tpipe_handle_t TPipe_TraceStore_createInMemory(graal_isolatethread_t* thread, int max_traces);
tpipe_handle_t TPipe_TraceStore_createFileBacked(graal_isolatethread_t* thread, const char* directory, int max_traces, int64_t ttl_ms, int has_ttl, int per_tenant_quota, int has_per_tenant_quota);
tpipe_handle_t TPipe_FileBackedTraceStore_at(graal_isolatethread_t* thread, const char* directory, int max_traces, int64_t ttl_ms, int has_ttl, int per_tenant_quota, int has_per_tenant_quota);
int TPipe_TraceStore_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_CorsConfig_isWildcardJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TlsConfig_isValidJson(graal_isolatethread_t* thread, const char* json);
tpipe_handle_t TPipe_StoreConfig_resolveStoreJson(graal_isolatethread_t* thread, const char* json);
tpipe_handle_t TPipe_TraceServerConfigBridge_legacy(graal_isolatethread_t* thread);
int TPipe_TraceServerConfigLegacy_getPort(graal_isolatethread_t* thread);
int TPipe_TraceServerConfigLegacy_setPort(graal_isolatethread_t* thread, int value);
int TPipe_TraceServerConfigLegacy_getHost(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TraceServerConfigLegacy_setHost(graal_isolatethread_t* thread, const char* value);
int TPipe_TraceServerRegistry_configureStore(graal_isolatethread_t* thread, tpipe_handle_t store_handle);
int TPipe_TraceStore_put(graal_isolatethread_t* thread, tpipe_handle_t store_handle, tpipe_handle_t payload_handle, const char* tenant);
tpipe_handle_t TPipe_TraceStore_get(graal_isolatethread_t* thread, tpipe_handle_t store_handle, const char* pipeline_id, const char* tenant);
int TPipe_TraceStore_delete(graal_isolatethread_t* thread, tpipe_handle_t store_handle, const char* pipeline_id, const char* tenant);
int TPipe_TraceStore_listSummariesJson(graal_isolatethread_t* thread, tpipe_handle_t store_handle, const char* filter_json, char* buffer, int* buffer_size);
int TPipe_TraceStore_count(graal_isolatethread_t* thread, tpipe_handle_t store_handle, const char* tenant);
int TPipe_TraceStore_tenantNamesJson(graal_isolatethread_t* thread, tpipe_handle_t store_handle, char* buffer, int* buffer_size);
int TPipe_FileBackedTraceStore_directoryPath(graal_isolatethread_t* thread, tpipe_handle_t store_handle, char* buffer, int* buffer_size);
int TPipe_FileBackedTraceStore_maxTracesValue(graal_isolatethread_t* thread, tpipe_handle_t store_handle);
int64_t TPipe_FileBackedTraceStore_ttlMs(graal_isolatethread_t* thread, tpipe_handle_t store_handle, int* has_value);
int TPipe_FileBackedTraceStore_perTenantQuotaValue(graal_isolatethread_t* thread, tpipe_handle_t store_handle, int* has_value);
int TPipe_InMemoryTraceStore_maxTracesValue(graal_isolatethread_t* thread, tpipe_handle_t store_handle);
int TPipe_InMemoryTraceStore_maxLimit(graal_isolatethread_t* thread);
int TPipe_FileBackedTraceStore_logFile(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_FileBackedTraceStore_indexFile(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_FileBackedTraceStore_eventsDir(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TracePasswordHasher_algorithm(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TraceStore_defaultTenant(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_TraceStore_appendEvent(graal_isolatethread_t* thread, tpipe_handle_t store_handle, const char* pipeline_id, tpipe_handle_t event_handle, const char* tenant);
int TPipe_TraceStore_getEventsJson(graal_isolatethread_t* thread, tpipe_handle_t store_handle, const char* pipeline_id, const char* tenant, char* buffer, int* buffer_size);
int TPipe_TraceStore_close(graal_isolatethread_t* thread, tpipe_handle_t store_handle);

/* Cycle 356: provider-owned PBKDF2 password hashing. HashedPassword remains
 * the provider DTO; plaintext is UTF-8 and an optional salt is provider-format
 * base64-url text. */
tpipe_handle_t TPipe_TracePasswordHasher_create(graal_isolatethread_t* thread, int iterations, int key_length_bits);
tpipe_handle_t TPipe_TracePasswordHasher_createCallbacks(graal_isolatethread_t* thread, int64_t hash_token, int64_t verify_token, int default_iterations);
int TPipe_TracePasswordHasher_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_TracePasswordHasher_getDefaultIterations(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_TracePasswordHasher_hash(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* plaintext, const char* salt_base64, int has_salt);
int TPipe_TracePasswordHasher_verify(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* plaintext, tpipe_handle_t password_handle);
int TPipe_TraceServerRegistry_setPasswordHasher(graal_isolatethread_t* thread, tpipe_handle_t hasher_handle);
int TPipe_HashedPassword_randomSalt(graal_isolatethread_t* thread, int bytes, char* buffer, int* buffer_size);
int TPipe_HashedPassword_encodeHash(graal_isolatethread_t* thread, const unsigned char* raw, int raw_length, char* buffer, int* buffer_size);
int TPipe_HashedPassword_decode(graal_isolatethread_t* thread, const char* encoded, unsigned char* buffer, int* buffer_size);
int64_t TPipe_TraceServerConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceServerConfig_getJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
/* Cycle 362: typed TraceServer configuration DTO handles.  These preserve
 * individual provider fields in addition to the aggregate JSON transport. */
int64_t TPipe_TlsConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TlsConfig_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TlsConfig_getEnabled(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TlsConfig_getKeyStorePath(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TlsConfig_getKeyStorePassword(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TlsConfig_getKeyAlias(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TlsConfig_getKeyPassword(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TlsConfig_getTrustStorePath(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TlsConfig_getTrustStorePassword(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TlsConfig_getProtocolsJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TlsConfig_getMutualTls(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TlsConfig_isValid(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_CorsConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_CorsConfig_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_CorsConfig_getAllowedHostsJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_CorsConfig_getAllowedMethodsJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_CorsConfig_getAllowedHeadersJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_CorsConfig_getAllowCredentials(graal_isolatethread_t* thread, int64_t handle);
int TPipe_CorsConfig_isWildcard(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_StoreConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_StoreConfig_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_StoreConfig_getType(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_StoreConfig_getDirectory(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_StoreConfig_getMaxTraces(graal_isolatethread_t* thread, int64_t handle);
int TPipe_StoreConfig_getTtlMillis(graal_isolatethread_t* thread, int64_t handle, int64_t* out_value, int* out_has_value);
int TPipe_StoreConfig_getPerTenantQuota(graal_isolatethread_t* thread, int64_t handle, int* out_value, int* out_has_value);
int64_t TPipe_StoreConfig_resolveStore(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_AuthConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_AuthConfig_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_AuthConfig_getPasswordHasherEnabled(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_AuthConfig_getAccessTokenTtlMillis(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_AuthConfig_getRefreshTokenTtlMillis(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_AuthConfig_getExpectedHashHandle(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_RateLimitConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_RateLimitConfig_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_RateLimitConfig_getEnabled(graal_isolatethread_t* thread, int64_t handle);
int TPipe_RateLimitConfig_getPerIpWrites(graal_isolatethread_t* thread, int64_t handle);
int TPipe_RateLimitConfig_getPerTenantWrites(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_RateLimitConfig_getWindowMillis(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_CompressionConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_CompressionConfig_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_CompressionConfig_getEnabled(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_CompressionConfig_getMinSize(graal_isolatethread_t* thread, int64_t handle);
int TPipe_CompressionConfig_getGzip(graal_isolatethread_t* thread, int64_t handle);
int TPipe_CompressionConfig_getDeflate(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_MetricsConfig_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_MetricsConfig_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_MetricsConfig_getEnabled(graal_isolatethread_t* thread, int64_t handle);
int TPipe_MetricsConfig_getPath(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerConfig_getPort(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceServerConfig_getHost(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerConfig_getTlsPort(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerConfig_getTlsHandle(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerConfig_getCorsHandle(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerConfig_getStoreHandle(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceServerConfig_getAuthMode(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int64_t TPipe_TraceServerConfig_getAuthHandle(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerConfig_getRateLimitHandle(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerConfig_getCompressionHandle(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerConfig_getMetricsHandle(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerConfig_getMaxPayloadBytes(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceServerConfig_getVersion(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerConfig_getDefaultTenant(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerConfig_release(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServer_startConfig(graal_isolatethread_t* thread, int64_t config_handle, int wait);
int64_t TPipe_TraceServerConfig_parseArgsJson(graal_isolatethread_t* thread, const char* args_json, int64_t base_handle);
int64_t TPipe_TraceServerWebSocketEnvelope_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceServerWebSocketEnvelope_getJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getOp(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getPipelineId(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getName(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getStatus(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getEventId(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getType(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getPayloadJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceServerWebSocketEnvelope_getMessage(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int64_t TPipe_TraceServerWebSocketEnvelope_getTimestamp(graal_isolatethread_t* thread, int64_t handle);
int64_t TPipe_TraceServerWebSocketEnvelope_getTs(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceServerWebSocketEnvelope_release(graal_isolatethread_t* thread, int64_t handle);
tpipe_handle_t TPipe_TraceFilter_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceFilter_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceFilter_getTenant(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceFilter_getStatus(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceFilter_getQuery(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceFilter_getTag(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceFilter_getTagsByIdJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceFilter_getSinceMs(graal_isolatethread_t* thread, int64_t handle, int64_t* out_value, int* out_has_value);
int TPipe_TraceFilter_getLimit(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceFilter_getOffset(graal_isolatethread_t* thread, int64_t handle);
tpipe_handle_t TPipe_TraceListResult_createJson(graal_isolatethread_t* thread, const char* json);
int TPipe_TraceListResult_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceListResult_getItemsCount(graal_isolatethread_t* thread, int64_t handle);
tpipe_handle_t TPipe_TraceListResult_getItemHandleAt(graal_isolatethread_t* thread, int64_t handle, int index);
int TPipe_TraceListResult_getItemsJson(graal_isolatethread_t* thread, int64_t handle, char* buffer, int* buffer_size);
int TPipe_TraceListResult_getTotal(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceListResult_getLimit(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceListResult_getOffset(graal_isolatethread_t* thread, int64_t handle);
tpipe_handle_t TPipe_TraceServerWebSocketSession_create(graal_isolatethread_t* thread);
int TPipe_TraceServerWebSocketSession_release(graal_isolatethread_t* thread, int64_t handle);
int TPipe_TraceServerRegistry_addConnection(graal_isolatethread_t* thread, int64_t session_handle, const char* tenant);
int TPipe_TraceServerRegistry_removeConnection(graal_isolatethread_t* thread, int64_t session_handle, const char* tenant);
int TPipe_TraceServerRegistry_connectionCount(graal_isolatethread_t* thread, const char* tenant);
int TPipe_TraceServerRegistry_subscribe(graal_isolatethread_t* thread, int64_t session_handle, const char* pipeline_id, const char* tenant);
int TPipe_TraceServerRegistry_unsubscribe(graal_isolatethread_t* thread, int64_t session_handle, const char* pipeline_id, const char* tenant);
int TPipe_TraceServerRegistry_subscriberCount(graal_isolatethread_t* thread, const char* pipeline_id, const char* tenant);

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
int TPipe_PathObject_bindCallbackFunction(graal_isolatethread_t* thread, tpipe_handle_t path_handle, const char* name, const char* signature_json, tpipe_callback_token_t callback_token);
int TPipe_PathObject_unbindCallbackFunction(graal_isolatethread_t* thread, tpipe_handle_t path_handle, const char* name);
int TPipe_PathObject_setOutputCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PathObject_clearOutputCaptureFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_setInternalAgentHandle(graal_isolatethread_t* thread, tpipe_handle_t path_handle, tpipe_handle_t agent_handle);
int TPipe_PathObject_setExecutionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_PathObject_clearExecutionFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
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
int TPipe_PathObject_getPathMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_setPathMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_PathObject_clearPathMetadata(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_initJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_getTokenUsageJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_getLegacyTokenUsageJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathObject_isInternalAgentSet(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_isExecutionFunctionSet(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PathObject_getPcpSchemaHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_setPcpSchemaHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t child_handle);
int TPipe_PathObject_addToPumpStation(graal_isolatethread_t* thread, tpipe_handle_t path_handle, tpipe_handle_t pump_station_handle);
int TPipe_PathObject_addToPumpStationReserve(graal_isolatethread_t* thread, tpipe_handle_t path_handle, tpipe_handle_t pump_station_handle);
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
int TPipe_MCP_setMcpJsonRpcResponseJsonrpc(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* ------------------------------------------------------------------ *
 *  Cycle 273: standalone P2PInterface state accessors.
 *
 *  The factory handle now exposes the three P2PInterface descriptor,
 *  transport, and requirements slots as JSON get/set/clear operations.
 *  Passing the literal JSON value null clears a slot. */

int TPipe_P2PInterface_getP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PInterface_setP2pDescriptionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PInterface_getP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PInterface_setP2pTransportJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PInterface_getP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PInterface_setP2pRequirementsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/*
 * Generic P2P contract handle getters return shared, interned handles for a
 * target's concrete ABI kind. No retain/reference count is added when a
 * getter returns a handle that already exists. If the same raw handle is
 * observed through a factory, setter/getter, or another aliasing getter, it
 * is one registry entry: release that raw value at most once, and only after
 * all users are done. Releasing it invalidates every alias and performs the
 * ordinary typed-release cleanup. A getter may create the first registry
 * entry for a target; callers must likewise release that unique raw handle
 * once all uses are finished. Error sentinels are not handles.
 */
/* These handles preserve live descriptor/transport/requirements references. */
tpipe_handle_t TPipe_P2PInterface_getP2pDescriptionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_setP2pDescriptionHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t description_handle);
tpipe_handle_t TPipe_P2PInterface_getP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_setP2pTransportHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t transport_handle);
tpipe_handle_t TPipe_P2PInterface_getP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_setP2pRequirementsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t requirements_handle);

/*  Cycle 274: generic P2PInterface contract entrypoints.                */
/*  These operate on any live handle whose target implements              */
/*  P2PInterface, including the standalone factory handle.                */

int TPipe_P2PInterface_setTokenBudgetRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t budget_handle);
tpipe_handle_t TPipe_P2PInterface_getTokenBudgetSettingsHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_getPipelinesFromInterfaceJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_P2PInterface_getPipelineCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PInterface_getPipelineHandleAt(graal_isolatethread_t* thread, tpipe_handle_t handle, int index);
int TPipe_P2PInterface_setParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t parent_handle);
tpipe_handle_t TPipe_P2PInterface_getParentP2PInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PInterface_getTopLevelParentInterfaceHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PInterface_getNearestPumpStationParentHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PInterface_executeP2PRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t request_handle);
int TPipe_P2PInterface_init(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_getPaths(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_P2PInterface_getContextWindowHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_P2PInterface_getMiniBankHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_setPipeSettingsRecursivelyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_P2PInterface_setContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t container_handle);
tpipe_handle_t TPipe_P2PInterface_getContainerObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*  Cycle 276: remaining recursive P2PInterface contracts.               */
/*  Streaming callbacks use kind STREAMING_TEXT/REASONING; stall events  */
/*  use kind VOID_STRING and are delivered as reflection-free JSON.       */
int TPipe_P2PInterface_setStreamingCallbackRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
/*  Sweep-gap closure: the removal trio of the recursive streaming contract.  */
/*  remove/clear invoke the original JVM methods; remove reuses the stable   */
/*  per-token binding installed by setStreamingCallbackRecursive so          */
/*  callback-specific removal can match the installed object.               */
int TPipe_P2PInterface_removeStreamingCallbackRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);
int TPipe_P2PInterface_clearStreamingCallbacksRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_supportsStreamingCallbackRemoval(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_enableStallDetectorRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* config_json, tpipe_callback_token_t token);
int TPipe_P2PInterface_abortRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_enablePipeTimeoutRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int apply_recursively, int64_t duration_ms, int auto_retry, int retry_limit);
int TPipe_P2PInterface_setConverseRoleRecursive(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
tpipe_handle_t TPipe_P2PInterface_executeLocal(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t content_handle);
tpipe_handle_t TPipe_P2PInterface_getKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_setKillSwitchHandle(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t kill_switch_handle);
int TPipe_P2PInterface_clearKillSwitch(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_P2PInterface_setKillSwitchCallbackToken(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token);

/* Cycle 279: JVM-owned Pipeline DSL builder factories and lifecycle.         */
/* Builder configuration remains JVM-authoritative; staged build entrypoints  */
/* preserve the original type-safe builder implementation.                    */
tpipe_handle_t TPipe_ManifoldBuilder_create(graal_isolatethread_t* thread);
int TPipe_ManifoldBuilder_defaultsBedrock(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t configuration_handle);
int TPipe_ManifoldBuilder_defaultsOllama(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_ManifoldBuilder_build(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_ManifoldBuilder_buildSuspend(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_ManifoldBuilder_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_JunctionBuilder_create(graal_isolatethread_t* thread);
tpipe_handle_t TPipe_JunctionBuilder_build(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_JunctionBuilder_buildSuspend(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_JunctionBuilder_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_DistributionGridBuilder_create(graal_isolatethread_t* thread);
int TPipe_DistributionGridBuilder_defaultsBedrock(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t configuration_handle);
int TPipe_DistributionGridBuilder_defaultsOllama(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t configuration_handle);
tpipe_handle_t TPipe_DistributionGridBuilder_build(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_DistributionGridBuilder_buildSuspend(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGridBuilder_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStationBuilder_create(graal_isolatethread_t* thread, const char* name);
tpipe_handle_t TPipe_PumpStationBuilder_build(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationBuilder_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PathBuilder_create(graal_isolatethread_t* thread, const char* name);
tpipe_handle_t TPipe_PathBuilder_build(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathBuilder_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PipelineDsl_builderApplyJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* operations_json);
tpipe_handle_t TPipe_PipelineDsl_builderApplyNamedJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* operations_json);

/* Cycle 277: complete the remaining public P2PInterface contracts.         */
/* executeLocal returns the same content handle when the implementation       */
/* preserves the JVM object's identity, or a newly-owned content handle      */
/* when the implementation returns a distinct MultimodalContent object.      */


/* Public Ollama provider DTO handles. JSON field paths expose every DTO field. */
tpipe_handle_t TPipe_OllamaGeneratedRequest_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaGeneratedRequest_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaGeneratedRequest_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaGeneratedRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaGeneratedResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaGeneratedResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaGeneratedResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaGeneratedResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaChatRequest_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaChatRequest_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaChatRequest_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaChatRequest_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaChatResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaChatResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaChatResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaChatResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaVersionResponse_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaVersionResponse_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaVersionResponse_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaVersionResponse_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaInputParams_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaInputParams_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaInputParams_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaInputParams_setFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, const char* value);
int TPipe_OllamaInputParams_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaTool_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaTool_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaTool_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaTool_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaFunctionDefinition_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaFunctionDefinition_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaFunctionDefinition_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaFunctionDefinition_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaOptions_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaOptions_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaOptions_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaOptions_setFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, const char* value);
int TPipe_OllamaOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaModel_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaModel_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaModel_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaModel_setFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, const char* value);
int TPipe_OllamaModel_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaMessage_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaMessage_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaMessage_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaMessage_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaToolCall_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaToolCall_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaToolCall_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaToolCall_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_OllamaFunctionCall_parseHandle(graal_isolatethread_t* thread, const char* input);
int TPipe_OllamaFunctionCall_getJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OllamaFunctionCall_getFieldJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path, char* buffer, int* buffer_size);
int TPipe_OllamaFunctionCall_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

int64_t TPipe_PumpStation_getTurnHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int64_t TPipe_PumpStation_getRawTurnHistoryHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_hasMetaPageKeys(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_getPathLimitExceededPolicy(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPathLimitExceededPolicy(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PumpStation_setHealthAgentTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_setHealthAgentErrorRatioThreshold(graal_isolatethread_t* thread, tpipe_handle_t handle, double value, int has_value);

/* =========================================================================
 * Main 8108b982 Catch-up — Slice A (Core / Pipe / Util / Context / P2P / PCP / Reasoning)
 * ========================================================================= */

int TPipe_Pipe_getTodoInjectionPoint(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_setTodoInjectionPoint(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);

int TPipe_ContextBank_replaceTodoListSuspendJson(graal_isolatethread_t* thread, const char* key, const char* todo_list_json, int mode_ordinal, int skip_remote);
int TPipe_ContextBank_replaceTodoListSuspendScopedJson(graal_isolatethread_t* thread, tpipe_handle_t scope_handle, const char* key, const char* todo_list_json, int mode_ordinal, int skip_remote);

tpipe_handle_t TPipe_StateHashOptions_create(graal_isolatethread_t* thread);
int TPipe_StateHashOptions_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StateHashOptions_getMaxDepth(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StateHashOptions_setMaxDepth(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_StateHashOptions_getMaxObjects(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StateHashOptions_setMaxObjects(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_StateHashOptions_getEncodeFunctionIdentity(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_StateHashOptions_setEncodeFunctionIdentity(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_StateHashOptions_setExcludeCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Util_stateHash(graal_isolatethread_t* thread, tpipe_handle_t target_handle, tpipe_handle_t options_handle, char* buffer, int* buffer_size);
int TPipe_Util_isDirty(graal_isolatethread_t* thread, tpipe_handle_t target_handle, const char* last_hash, tpipe_handle_t options_handle);
int TPipe_Pipe_stateSnapshot(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_Pipe_isDirtySince(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* last_snapshot);

int TPipe_Pipe_setPreExecuteFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Pipe_clearPreExecuteFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_hasPreExecuteFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);

int TPipe_P2PInterface_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_Pipe_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Pipe_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_Pipeline_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Pipeline_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipeline_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_Connector_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Connector_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Connector_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_MultiConnector_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_MultiConnector_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MultiConnector_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_Splitter_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Splitter_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Splitter_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_Manifold_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Manifold_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Manifold_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_Junction_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_Junction_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Junction_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_DistributionGrid_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_DistributionGrid_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_DistributionGrid_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_PumpStation_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_PumpStation_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_PathObject_setMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_PathObject_clearMessageFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_hasMessageFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PathObject_sendMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* message, char* buffer, int* buffer_size, int* out_has_response);

int TPipe_FunctionRegistry_registerAlias(graal_isolatethread_t* thread, const char* alias_name, const char* source_name, char* buffer, int* buffer_size);
int TPipe_FunctionRegistry_registerAliasAndRemoveSource(graal_isolatethread_t* thread, const char* alias_name, const char* source_name, char* buffer, int* buffer_size);

int TPipe_ReasoningStream_getOpenTag(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ReasoningStream_getCloseTag(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_ReasoningStream_splitJson(graal_isolatethread_t* thread, const char* content, char* buffer, int* buffer_size);

int TPipe_SerializedFrameEstimator_estimateTokens(graal_isolatethread_t* thread, tpipe_handle_t window_handle, tpipe_handle_t truncation_settings_handle);
int TPipe_SerializedFrameEstimator_estimateMiniBankTokens(graal_isolatethread_t* thread, tpipe_handle_t mini_bank_handle, tpipe_handle_t truncation_settings_handle);
int TPipe_SerializedFrameEstimator_frameCost(graal_isolatethread_t* thread, tpipe_handle_t window_handle, tpipe_handle_t truncation_settings_handle);
int TPipe_SerializedFrameEstimator_miniBankFrameCost(graal_isolatethread_t* thread, tpipe_handle_t mini_bank_handle, tpipe_handle_t truncation_settings_handle);
int TPipe_SerializedFrameEstimator_contentTokens(graal_isolatethread_t* thread, tpipe_handle_t window_handle, tpipe_handle_t truncation_settings_handle);
int TPipe_SerializedFrameEstimator_miniBankContentTokens(graal_isolatethread_t* thread, tpipe_handle_t mini_bank_handle, tpipe_handle_t truncation_settings_handle);

/* =========================================================================
 * Main 8108b982 Catch-up — Slice B (PumpStation)
 * ========================================================================= */

/* com.TTT.Enums.MemoryWriteKind */
#define TPIPE_MEMORY_WRITE_KIND_LOREBOOK 0
#define TPIPE_MEMORY_WRITE_KIND_SUMMARY  1

/* com.TTT.Enums.PumpStationForceTarget */
#define TPIPE_PUMP_STATION_FORCE_TARGET_JUDGE              0
#define TPIPE_PUMP_STATION_FORCE_TARGET_HEALTH_CHECK       1
#define TPIPE_PUMP_STATION_FORCE_TARGET_LOREBOOK           2
#define TPIPE_PUMP_STATION_FORCE_TARGET_SUMMARY            3
#define TPIPE_PUMP_STATION_FORCE_TARGET_COMPACTION         4
#define TPIPE_PUMP_STATION_FORCE_TARGET_FOREGROUND_AGENTS  5
#define TPIPE_PUMP_STATION_FORCE_TARGET_BACKGROUND_AGENTS  6
#define TPIPE_PUMP_STATION_FORCE_TARGET_SAFE_PRUNE         7

/* com.TTT.Pipeline.PumpStationWaitReason */
#define TPIPE_PUMP_STATION_WAIT_REASON_RESOLVED     0
#define TPIPE_PUMP_STATION_WAIT_REASON_TIMEOUT      1
#define TPIPE_PUMP_STATION_WAIT_REASON_CANCELLED    2
#define TPIPE_PUMP_STATION_WAIT_REASON_FORCE_HALTED 3

/* com.TTT.Enums.PumpStationGatewayHistorySource */
#define TPIPE_GATEWAY_HISTORY_SOURCE_SUMMARIZED 0
#define TPIPE_GATEWAY_HISTORY_SOURCE_FULL       1

/* com.TTT.Enums.PumpStationGatewayPromptPlacement */
#define TPIPE_GATEWAY_PROMPT_PLACEMENT_SYSTEM_PROMPT  0
#define TPIPE_GATEWAY_PROMPT_PLACEMENT_BEFORE_HISTORY 1
#define TPIPE_GATEWAY_PROMPT_PLACEMENT_AFTER_HISTORY  2
#define TPIPE_GATEWAY_PROMPT_PLACEMENT_SUFFIX         3

/* com.TTT.Enums.PumpStationGatewaySetting */
#define TPIPE_GATEWAY_SETTING_FOREGROUND_TURN_INTERVAL        0
#define TPIPE_GATEWAY_SETTING_BACKGROUND_TURN_INTERVAL        1
#define TPIPE_GATEWAY_SETTING_LOREBOOK_TURN_INTERVAL          2
#define TPIPE_GATEWAY_SETTING_SUMMARY_TURN_INTERVAL           3
#define TPIPE_GATEWAY_SETTING_MAX_CONCURRENT_FOREGROUND_AGENTS 4
#define TPIPE_GATEWAY_SETTING_MAX_CONCURRENT_BACKGROUND_AGENTS 5
#define TPIPE_GATEWAY_SETTING_COMPACTION_THRESHOLD            6
#define TPIPE_GATEWAY_SETTING_MAX_TURN_HISTORY_SIZE           7
#define TPIPE_GATEWAY_SETTING_MAX_TURNS                       8

/* B1: Todo Configuration */
int TPipe_PumpStation_setTodoListPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_PumpStation_getTodoListPageKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setTodoInjectionPoint(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal);
int TPipe_PumpStation_getTodoInjectionPoint(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setTodoListInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* instructions);
int TPipe_PumpStation_setJudgeTodoListInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* instructions);
int TPipe_PumpStation_setGoalTodoListInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* instructions);
int TPipe_PumpStation_setSummaryTodoListInstructions(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* instructions);

/* B2: Pre-Memory-Write DITL Hook */
int TPipe_PumpStation_setPreMemoryFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_PumpStation_clearPreMemoryFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_hasPreMemoryFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* B3: Force Trigger */
int TPipe_PumpStation_force(graal_isolatethread_t* thread, tpipe_handle_t handle, int target_ordinal);
int TPipe_PumpStation_isForceArmed(graal_isolatethread_t* thread, tpipe_handle_t handle, int target_ordinal);
int TPipe_PumpStation_clearForces(graal_isolatethread_t* thread, tpipe_handle_t handle, int target_ordinal, int has_target);
int TPipe_PumpStation_consumeForce(graal_isolatethread_t* thread, tpipe_handle_t handle, int target_ordinal);

/* B4: Wait Policy */
int TPipe_PumpStation_setWaitAllPathsOnMultiDispatch(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getWaitAllPathsOnMultiDispatch(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setWaitDefaultTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t timeout_ms, int has_value);
int TPipe_PumpStation_getWaitDefaultTimeoutMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int64_t* out_value, int* out_has_value);
tpipe_handle_t TPipe_PumpStation_requestWaitAllPathsSettled(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* batch_name, int64_t timeout_ms, int has_timeout);
tpipe_handle_t TPipe_PumpStation_requestWaitOnEvent(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* wake_name, uint64_t filter_token, int64_t timeout_ms, int has_timeout);
tpipe_handle_t TPipe_PumpStation_requestWaitOnCondition(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, uint64_t predicate_token, int poll_interval_ms, int64_t timeout_ms, int has_timeout);
int TPipe_PumpStation_releaseWait(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_PumpStation_cancelWait(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_PumpStation_getActiveWaitCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationWaitHandle_getWaitName(graal_isolatethread_t* thread, tpipe_handle_t wait_handle, char* buffer, int* buffer_size);
int TPipe_PumpStationWaitHandle_getSpecLabel(graal_isolatethread_t* thread, tpipe_handle_t wait_handle, char* buffer, int* buffer_size);
int TPipe_PumpStationWaitHandle_getRequestedAtMs(graal_isolatethread_t* thread, tpipe_handle_t wait_handle, int64_t* out_value);
int TPipe_PumpStationWaitHandle_awaitResolutionJson(graal_isolatethread_t* thread, tpipe_handle_t wait_handle, int64_t timeout_ms, int has_timeout, char* buffer, int* buffer_size);
int TPipe_PumpStationWaitHandle_signalRelease(graal_isolatethread_t* thread, tpipe_handle_t wait_handle);
int TPipe_PumpStationWaitHandle_cancel(graal_isolatethread_t* thread, tpipe_handle_t wait_handle);
int TPipe_PumpStationWaitHandle_release(graal_isolatethread_t* thread, tpipe_handle_t wait_handle);

/* B5: SuperPath & Path Visibility Control */
tpipe_handle_t TPipe_SuperPath_create(graal_isolatethread_t* thread);
int TPipe_SuperPath_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_SuperPath_asPathObjectHandle(graal_isolatethread_t* thread, tpipe_handle_t handle);
tpipe_handle_t TPipe_PumpStation_getSuperPathHandle(graal_isolatethread_t* thread, tpipe_handle_t station_handle, const char* name);
int TPipe_SuperPath_addPath(graal_isolatethread_t* thread, tpipe_handle_t super_path_handle, tpipe_handle_t path_handle);
int TPipe_SuperPath_getContainedPathCount(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_SuperPath_getContainedPathNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_SuperPath_getDefaultListingMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_SuperPath_setDefaultListingMessage(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_SuperPath_getStealthHiddenPaths(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_SuperPath_setStealthHiddenPaths(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_SuperPath_getNotifyOnVisibilityChange(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_SuperPath_setNotifyOnVisibilityChange(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_SuperPath_getOmitPathNamesFromSchema(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_SuperPath_setOmitPathNamesFromSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_SuperPath_hasDynamicVisibility(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_SuperPath_hidePath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* reason, int has_reason);
int TPipe_SuperPath_showPath(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name);
int TPipe_SuperPath_setVisiblePathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* names_json, const char* hidden_reason, int has_reason);
int TPipe_SuperPath_setPathHiddenReason(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* reason, int has_reason);
int TPipe_SuperPath_setPathAvailabilityCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, const char* reason_when_hidden, int has_reason, uint64_t token);
int TPipe_SuperPath_setAccessPolicyCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_SuperPath_setVisibilityFilterCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* reason_when_hidden, int has_reason, uint64_t token);
int TPipe_SuperPath_setCustomRouterCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_SuperPath_isPathVisible(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* name, tpipe_handle_t station_handle);
int TPipe_SuperPath_getVisiblePathNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t station_handle, char* buffer, int* buffer_size);
int TPipe_SuperPath_getHiddenPathNamesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t station_handle, char* buffer, int* buffer_size);

/* B6: Gateway Support */
int TPipe_PumpStation_signalGateway(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* gateway_name);
int TPipe_PumpStation_isGatewayRequested(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* gateway_name);
int TPipe_PumpStation_clearGatewayRequests(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_drainGatewayRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_PumpStationGatewayConfig_create(graal_isolatethread_t* thread, const char* name, tpipe_handle_t agent_pipeline_handle, uint64_t builder_token, const char* system_prompt, const char* user_prompt, int user_prompt_placement_ordinal, int history_source_ordinal, const char* todo_page_key, int todo_task_number, int has_todo_task_number);
int TPipe_PumpStationGatewayConfig_release(graal_isolatethread_t* thread, tpipe_handle_t config_handle);
int TPipe_PumpStationGatewayConfig_getSummaryJson(graal_isolatethread_t* thread, tpipe_handle_t config_handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_setGateway(graal_isolatethread_t* thread, tpipe_handle_t station_handle, tpipe_handle_t config_handle);
int TPipe_PumpStation_removeGateway(graal_isolatethread_t* thread, tpipe_handle_t station_handle, const char* name);
int TPipe_PumpStation_getGatewayNamesJson(graal_isolatethread_t* thread, tpipe_handle_t station_handle, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_PumpStationGatewayStage_create(graal_isolatethread_t* thread, const char* name, const char* gateway_name, int gate_blocking);
int TPipe_PumpStationGatewayStage_release(graal_isolatethread_t* thread, tpipe_handle_t stage_handle);
int TPipe_PumpStationGatewayStage_addActionJson(graal_isolatethread_t* thread, tpipe_handle_t stage_handle, const char* action_json);
int TPipe_PumpStationGatewayStage_addCustomActionCallback(graal_isolatethread_t* thread, tpipe_handle_t stage_handle, uint64_t token);
int TPipe_PumpStation_setGatewayStages(graal_isolatethread_t* thread, tpipe_handle_t station_handle, const char* stage_handles_json);
int TPipe_PumpStation_getGatewayStagesJson(graal_isolatethread_t* thread, tpipe_handle_t station_handle, char* buffer, int* buffer_size);
int TPipe_PumpStation_getGatewayStageIndex(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* =========================================================================
 * Main 8108b982 Catch-up — Slice C (Providers: GenericOpenAI / Ollama / OpenRouter)
 * ========================================================================= */

/* genericOpenAIPipe.mantle.MantleServiceTier */
#define TPIPE_MANTLE_SERVICE_TIER_STANDARD 0
#define TPIPE_MANTLE_SERVICE_TIER_PRIORITY 1
#define TPIPE_MANTLE_SERVICE_TIER_FLEX     2

/* C1: TPipe-GenericOpenAI Mantle Service Tier */
int TPipe_GenericOpenAI_mantleServiceTierToWireValue(graal_isolatethread_t* thread, int ordinal, char* buffer, int* buffer_size);
int TPipe_GenericOpenAIPipe_setBedrockMantleServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, int ordinal, int has_value);
int TPipe_GenericOpenAIPipe_getBedrockMantleServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_ordinal, int* out_has_value);
int TPipe_GenericOpenAIPipe_getLastResponseServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_GenericOpenAIPipe_setLastResponseServiceTier(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);

/* C2: TPipe-Ollama OLL-A..I */
int TPipe_OllamaPipe_setThinkLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* level);
int TPipe_OllamaPipe_disableThink(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OllamaPipe_getThinkLevel(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OllamaPipe_setDraftNumPredict(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_OllamaPipe_getDraftNumPredict(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_OllamaPipe_getLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_setTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int count);
int TPipe_OllamaPipe_getTopLogprobs(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_OllamaPipe_embeddingsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* input, int has_input, int dimensions, int has_dimensions, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_OllamaEndpoints_getEmbedEndpoint(graal_isolatethread_t* thread, char* buffer, int* buffer_size);
int TPipe_OllamaEmbedRequest_normalizeJson(graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_OllamaEmbedResponse_normalizeJson(graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);
int TPipe_OllamaChatRequest_normalizeJson(graal_isolatethread_t* thread, const char* json, char* buffer, int* buffer_size);

/* C3: TPipe-OpenRouter OR-A..L */
int TPipe_OpenRouterPipe_setFlatReasoningEffort(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* effort);
int TPipe_OpenRouterPipe_getFlatReasoningEffort(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setStreamOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, int include_usage);
int TPipe_OpenRouterPipe_getStreamOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setImageConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_OpenRouterPipe_getImageConfigJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setPredictionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_OpenRouterPipe_getPredictionJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setPromptCacheKey(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* key);
int TPipe_OpenRouterPipe_getPromptCacheKey(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setPromptCacheOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_OpenRouterPipe_getPromptCacheOptionsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_OpenRouterPipe_getMetadataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setFallbackModelsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* models_json);
int TPipe_OpenRouterPipe_getFallbackModelsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setStopServerToolsWhenJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);
int TPipe_OpenRouterPipe_getStopServerToolsWhenJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_OpenRouterPipe_setResponsesMode(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_OpenRouterPipe_getResponsesMode(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterPipe_setContextLengthFromCatalog(graal_isolatethread_t* thread, tpipe_handle_t handle, int context_length);
int TPipe_OpenRouterPipe_fetchModelCatalogJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_response);
int TPipe_OpenRouterPipe_fetchModelInfoJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* model_id, char* buffer, int* buffer_size, int* out_has_response);
tpipe_handle_t TPipe_OpenRouterToolCallAccumulator_create(graal_isolatethread_t* thread);
int TPipe_OpenRouterToolCallAccumulator_addDeltaJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* delta_json);
int TPipe_OpenRouterToolCallAccumulator_getResultJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_OpenRouterToolCallAccumulator_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_OpenRouterResponses_serializeChatRequestJson(graal_isolatethread_t* thread, const char* chat_request_json, int stream, char* buffer, int* buffer_size);
int TPipe_OpenRouterResponses_parseAndFlattenJson(graal_isolatethread_t* thread, const char* response_json, char* buffer, int* buffer_size);

/*======================================================================
 * Slice E: Remaining 8108b982 Public Symbol Coverage
 *======================================================================*/

/* com.TTT.Pipeline.PumpStationControlTargetMode */
#define TPIPE_PUMP_STATION_CONTROL_TARGET_LOCAL          0
#define TPIPE_PUMP_STATION_CONTROL_TARGET_DEEPEST_ACTIVE 1

/* com.TTT.Pipeline.SuperPath protocol constants */
#define TPIPE_SUPER_PATH_MAX_RECURSION_DEPTH 4
#define TPIPE_SUPER_PATH_OP_LIST             "list"
#define TPIPE_SUPER_PATH_OP_DESCRIBE         "describe"
#define TPIPE_SUPER_PATH_OP_INVOKE           "invoke"
#define TPIPE_SUPER_PATH_SUPER_OP            "op"
#define TPIPE_SUPER_PATH_SUPER_PATH_NAME     "pathName"
#define TPIPE_SUPER_PATH_SUPER_ARGS          "args"
#define TPIPE_SUPER_PATH_RES_SNIFF           "sniff"
#define TPIPE_SUPER_PATH_RES_DISAMBIGUATE    "disambiguate"
#define TPIPE_SUPER_PATH_RES_CUSTOM_ROUTER   "customRouter"
#define TPIPE_SUPER_PATH_RES_DENIED          "denied"
#define TPIPE_SUPER_PATH_RES_UNKNOWN         "unknown"

int TPipe_MultimodalContent_force(graal_isolatethread_t* thread, tpipe_handle_t handle, int target_ordinal);
int TPipe_MultimodalContent_getForceTargetsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MultimodalContent_setForceTargetsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json, int has_value);
int TPipe_MultimodalContent_requestGateway(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* gateway_name);
int TPipe_MultimodalContent_getGatewayRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MultimodalContent_setGatewayRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json, int has_value);

int TPipe_PathRequest_getGatewayRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size, int* out_has_value);
int TPipe_PathRequest_setGatewayRequest(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value, int has_value);
int TPipe_PathRequest_getInputDataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_PathRequest_setInputDataJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* json);

int TPipe_PumpStation_getIncludeRejectedDispatchOutputInRepairPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setIncludeRejectedDispatchOutputInRepairPrompt(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
int TPipe_PumpStation_getRetainRejectedDispatchOutputInTurnHistory(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setRetainRejectedDispatchOutputInTurnHistory(graal_isolatethread_t* thread, tpipe_handle_t handle, int value);
tpipe_handle_t TPipe_PumpStationWaitConfiguration_create(graal_isolatethread_t* thread);
int TPipe_PumpStationWaitConfiguration_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationWaitConfiguration_getDefaultPollIntervalMs(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStationWaitConfiguration_setDefaultPollIntervalMs(graal_isolatethread_t* thread, tpipe_handle_t handle, int interval_ms);
int TPipe_PumpStation_cancelAllWaits(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_waitUntilAllPathsSettledJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* wait_name, const char* batch_name, int has_batch_name, int64_t timeout_ms, int has_timeout_ms, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_PumpStation_addEventObserverCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t callback_token);
int TPipe_PumpStation_removeEventObserverSubscription(graal_isolatethread_t* thread, tpipe_handle_t subscription_handle);
int TPipe_PumpStationInterruptService_enqueueNextBoundary(graal_isolatethread_t* thread, tpipe_handle_t service_handle, tpipe_handle_t content_handle);
int TPipe_PumpStationInterruptService_enqueueNextBoundaryText(graal_isolatethread_t* thread, tpipe_handle_t service_handle, const char* text);
int TPipe_PumpStationSteeringService_enqueueNextBoundary(graal_isolatethread_t* thread, tpipe_handle_t service_handle, tpipe_handle_t content_handle);
int TPipe_PumpStation_getDefaultGatewayPrompt(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

int TPipe_SuperPath_addPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path_handles_json);
int TPipe_SuperPath_getContainedPathHandlesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_SuperPath_setContainedPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* path_handles_json);
int TPipe_SuperPath_hidePathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* names_json, const char* reason, int has_reason);
int TPipe_SuperPath_showPathsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* names_json);
int TPipe_SuperPath_resolveProtocolSchema(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_SuperPath_getProtocolConstantsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

int TPipe_TodoListTask_getId(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoListTask_setId(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TodoListTask_getStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TodoListTask_setStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TodoListTask_effectiveStatus(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

int TPipe_Pipe_isStallAbortInFlight(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_GenericOpenAIPipe_enableStreamingWithOptions(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_callback_token_t token, int show_reasoning, int stream_reasoning);
int TPipe_ContextBank_requireAccessSuspend(graal_isolatethread_t* thread, const char* key, int kind_ordinal, int operation_ordinal, int skip_remote);
int TPipe_ContextBank_requireAccessSuspendScoped(graal_isolatethread_t* thread, tpipe_handle_t scope_handle, const char* key, int kind_ordinal, int operation_ordinal, int skip_remote);

/* =========================================================================
 * Main 1de0d34c ABI Drift Catch-up
 * ========================================================================= */

/* PumpStation KV-cache memory intervals and dispatch failure guard */
int TPipe_PumpStation_getLorebookTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_PumpStation_setLorebookTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_getSummaryTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_PumpStation_setSummaryTurnInterval(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);
int TPipe_PumpStation_getMaxConsecutiveDispatchFailures(graal_isolatethread_t* thread, tpipe_handle_t handle, int* out_value, int* out_has_value);
int TPipe_PumpStation_setMaxConsecutiveDispatchFailures(graal_isolatethread_t* thread, tpipe_handle_t handle, int value, int has_value);

/* PumpStation Health DITL hooks */
int TPipe_PumpStation_setHealthTriggerFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_PumpStation_clearHealthTriggerFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_hasHealthTriggerFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPreHealthContextFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_PumpStation_clearPreHealthContextFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_hasPreHealthContextFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setPostHealthCheckFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle, uint64_t token);
int TPipe_PumpStation_clearPostHealthCheckFunctionCallback(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_hasPostHealthCheckFunction(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* PumpStationGatewayConfig extended constructor with llm_requestable */
tpipe_handle_t TPipe_PumpStationGatewayConfig_createEx(graal_isolatethread_t* thread, const char* name, tpipe_handle_t agent_pipeline_handle, uint64_t builder_token, const char* system_prompt, const char* user_prompt, int user_prompt_placement_ordinal, int history_source_ordinal, const char* todo_page_key, int todo_task_number, int has_todo_task_number, int llm_requestable);

/* SuperPath aliases */
int TPipe_SuperPath_registerAlias(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* alias, const char* target_path_name);
int TPipe_SuperPath_registerAliasesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* target_path_name, const char* aliases_json);
int TPipe_SuperPath_getAliasesForJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* target_path_name, char* buffer, int* buffer_size);

/* PathExecutionStructuredException / PathStructuredError */
tpipe_handle_t TPipe_PathExecutionStructuredException_createFromJson(graal_isolatethread_t* thread, const char* error_json);
int TPipe_PathExecutionStructuredException_getErrorJson(graal_isolatethread_t* thread, tpipe_handle_t throwable_handle, char* buffer, int* buffer_size);

/* TokenUsage cache token fields */
int TPipe_TokenUsage_getCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TokenUsage_getCacheCreationInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setCacheCreationInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TokenUsage_getTotalCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setTotalCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_TokenUsage_getTotalCacheCreationInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_TokenUsage_setTotalCacheCreationInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);

/* Pipe cache token accessors */
int TPipe_Pipe_getCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getCacheCreationInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getTotalCacheReadInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_getTotalCacheCreationInputTokens(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_Pipe_addChildUsageWithCache(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* pipe_name, int input_tokens, int output_tokens, int cache_read_input_tokens, int cache_creation_input_tokens);

/* ConverseHistoryMessageBuilder */
int TPipe_ConverseHistoryMessageBuilder_mapRoleToWire(graal_isolatethread_t* thread, int role_ordinal, char* buffer, int* buffer_size);
int TPipe_ConverseHistoryMessageBuilder_hasStructuredHistory(graal_isolatethread_t* thread, tpipe_handle_t content_handle);
int TPipe_ConverseHistoryMessageBuilder_buildMultiTurnMessagesJson(graal_isolatethread_t* thread, tpipe_handle_t history_handle, const char* current_user_prompt, int strict_alternation, char* buffer, int* buffer_size);

/* =========================================================================
 * Main bdf5d6e8 ABI Catch-up
 * ========================================================================= */

/* PumpStation multi-path attribution & internal control-agent streaming */
int TPipe_PumpStation_setRecordMultiPathCallAttribution(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_PumpStation_isRecordMultiPathCallAttribution(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_PumpStation_setStreamInternalControlAgents(graal_isolatethread_t* thread, tpipe_handle_t handle, int enabled);
int TPipe_PumpStation_isStreamInternalControlAgents(graal_isolatethread_t* thread, tpipe_handle_t handle);

/* MCP stdio tool binding & supported protocol versions */
int TPipe_MCP_stdioClient_bindToolsToPcp(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pcp_context_handle);
int TPipe_MCP_stdioClient_bindToolsToPcpNamespaced(graal_isolatethread_t* thread, tpipe_handle_t handle, tpipe_handle_t pcp_context_handle, const char* namespace_prefix, int has_namespace_prefix);
tpipe_handle_t TPipe_MCP_stdioClient_toPcpContext(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* namespace_prefix, int has_namespace_prefix);
int TPipe_MCP_protocolHandler_getSupportedProtocolVersionsJson(graal_isolatethread_t* thread, char* buffer, int* buffer_size);

/* PCP streaming execution & KotlinScriptOutputReceiver */
int TPipe_PythonExecutor_executeStreamingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, uint64_t on_output_chunk_token, uint64_t on_process_started_token, char* buffer, int* buffer_size);
int TPipe_JavaScriptExecutor_executeStreamingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, uint64_t on_output_chunk_token, uint64_t on_process_started_token, char* buffer, int* buffer_size);
int TPipe_KotlinExecutor_executeStreamingJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* request, tpipe_handle_t context_handle, uint64_t on_output_chunk_token, const char* extra_bindings_json, char* buffer, int* buffer_size);
int TPipe_SubprocessOutputCapture_captureStreamingJson(graal_isolatethread_t* thread, tpipe_handle_t process_handle, int64_t timeout_ms, int max_in_memory_bytes, uint64_t on_output_chunk_token, char* buffer, int* buffer_size);
tpipe_handle_t TPipe_KotlinScriptOutputReceiver_create(graal_isolatethread_t* thread, uint64_t on_output_chunk_token);
int TPipe_KotlinScriptOutputReceiver_release(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_KotlinScriptOutputReceiver_print(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text);
int TPipe_KotlinScriptOutputReceiver_println(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* text, int has_text);
int TPipe_KotlinScriptOutputReceiver_capturedStdout(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);

#ifdef __cplusplus
}
#endif

#endif /* TPIPE_GRAALVM_ABI_H */
