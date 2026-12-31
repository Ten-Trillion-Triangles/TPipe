# TPipe GraalVM Native ABI — C test build
#
# Builds the C smoke test against the .so produced by `./gradlew :TPipe-Native:tpipeAbiSharedLibrary`.
# Usage:
#   make            # builds test_tpipe_abi
#   make test       # builds and runs
#   make clean      # removes the build artifact
#
# Assumes the .so is at $(TPIPE_SO) — adjust if the Gradle build puts it elsewhere.

CC      ?= cc
CFLAGS  ?= -O0 -g -Wall -Wextra -std=c11 -fPIC
LDFLAGS ?=

# Path to the .so. Default: the Gradle build's native-image output.
TPIPE_SO ?= ../../../build/native-image/libtpipe-abi.so

# Reduced-image feature-selection smoke test. The corresponding Gradle build
# must be generated with a matching -PtpipeAbi.include selection first.
FEATURE_TPIPE_SO ?= ../../../build/native-image-reduced-core/libtpipe-abi-reduced.so
# Cross-feature P2P/DistributionGrid boundary; build with
# -PtpipeAbi.include=core,handle,callbacks,distribution_grid,p2p.
P2P_FEATURE_TPIPE_SO ?= ../../../build/native-image-p2p-grid/libtpipe-abi-p2p.so

# The smoke test binary.
BIN     = test_tpipe_abi
SRC     = test_tpipe_abi.c
HDR     = graalvm_abi.h
ISOLATE_HDR = graal_isolate.h
FEATURE_BIN = test_feature_selection
FEATURE_SRC = test_feature_selection.c
P2P_FEATURE_BIN = test_p2p_feature_selection
P2P_FEATURE_SRC = test_p2p_feature_selection.c
GENERIC_OPENAI_PROFILE_BIN ?= ../../../build/abi-modern-openai-access-profile-abi-preserving-20260925/test_generic_openai_access_profile
GENERIC_OPENAI_PROFILE_SRC = test_generic_openai_access_profile.c
P2P_PIPELINE_BIN ?= ../../../build/abi-modern-p2p-pipeline/test_p2p_interface_pipeline_handles
P2P_PIPELINE_SO ?= ../../../build/native-image-p2p-pipeline/libtpipe-abi-p2p-pipeline.so
P2P_PIPELINE_SRC = test_p2p_interface_pipeline_handles.c
P2P_INTERFACE_OBJECT_BIN ?= ../../../build/abi-modern-p2p-interface-objects/test_p2p_interface_object_handles
P2P_INTERFACE_OBJECT_SO ?= ../../../build/native-image-p2p-interface-objects/libtpipe-abi-p2p-interface-objects.so
P2P_INTERFACE_OBJECT_SRC = test_p2p_interface_object_handles.c
REFLECTION_PREFIX_IMAGE_DIR ?= ../../../build/native-image-reflection-prefix
REFLECTION_PREFIX_SO ?= $(REFLECTION_PREFIX_IMAGE_DIR)/libtpipe-abi.so
REFLECTION_PREFIX_BIN ?= ../../../build/abi-modern-reflection-prefix/test_reflection_prefix
REFLECTION_PREFIXES ?= abi.fixture
REFLECTION_PREFIX_SRC = test_reflection_prefix.c
AGENT_DESCRIPTOR_BIN ?= ../../../build/abi-modern-agent-descriptor/test_agent_descriptor
AGENT_DESCRIPTOR_SRC = test_agent_descriptor.c
BEDROCK_CONFIG_BIN ?= ../../../build/abi-modern-bedrock-config/test_bedrock_config_bridge
BEDROCK_CONFIG_SRC = test_bedrock_config_bridge.c
CONTENT_VARIANTS_BIN ?= ../../../build/abi-modern-content-binary/test_content_binary_variants
CONTENT_VARIANTS_SRC = test_content_binary_variants.c
DEEPCOPY_ROOT_BIN ?= ../../../build/abi-modern-deepcopy-root/test_deepcopy_declared_root
DEEPCOPY_ROOT_SRC = test_deepcopy_declared_root.c
OLLAMA_SERVE_BIN ?= ../../../build/abi-modern-ollama-serve/test_ollama_serve_entrypoint
OLLAMA_SERVE_SRC = test_ollama_serve_entrypoint.c
OLLAMA_TYPICALP_BIN ?= ../../../build/abi-modern-ollama-typicalp/test_ollama_typical_p
OLLAMA_TYPICALP_SRC = test_ollama_typical_p.c
OLLAMA_ENDPOINTS_BIN ?= ../../../build/abi-modern-ollama-endpoints/test_ollama_endpoints
OLLAMA_ENDPOINTS_SRC = test_ollama_endpoints.c
OLLAMA_UTILITIES_BIN ?= ../../../build/abi-modern-ollama-utilities/test_ollama_public_utilities
OLLAMA_UTILITIES_SRC = test_ollama_public_utilities.c
OLLAMA_UTILITIES_CUSTOM_DEALLOC_BIN ?= ../../../build/abi-modern-ollama-utilities-custom-deallocator/test_ollama_public_utilities
OPENROUTER_CONFIG_EXTENDED_BIN ?= ../../../build/abi-modern-openrouter-config-extended/test_openrouter_config_extended
OPENROUTER_CONFIG_EXTENDED_SRC = test_openrouter_config_extended.c
PCP_EXECUTION_CONTEXTS_BIN ?= ../../../build/abi-modern-pcp-execution-contexts/test_pcp_execution_contexts
PCP_EXECUTION_CONTEXTS_SRC = test_pcp_execution_contexts.c
MCP_JSON_SURFACE_BIN ?= ../../../build/abi-modern-mcp-json-surface/test_mcp_json_surface
MCP_JSON_SURFACE_SRC = test_mcp_json_surface.c
MCP_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-mcp-remaining-routes/test_mcp_remaining_routes
MCP_REMAINING_ROUTES_SRC = test_mcp_remaining_routes.c
MCP_CLIENT_ROLES_BIN ?= ../../../build/abi-modern-mcp-client-roles/test_mcp_client_roles
MCP_CLIENT_ROLES_SRC = test_mcp_client_roles.c
TRACE_PROVIDER_CONFIGS_BIN ?= ../../../build/abi-modern-trace-provider-configs/test_trace_provider_configs
TRACE_PROVIDER_CONFIGS_SRC = test_trace_provider_configs.c
CODEX_DEFAULTS_BIN ?= ../../../build/abi-modern-codex-defaults/test_codex_defaults
CODEX_DEFAULTS_SRC = test_codex_defaults.c
CODEX_AUTH_MANAGER_BIN ?= ../../../build/abi-modern-codex-auth-manager/test_codex_auth_manager
CODEX_AUTH_MANAGER_SRC = test_codex_auth_manager.c
CODEX_MODEL_CATALOG_BIN ?= ../../../build/abi-modern-codex-model-catalog/test_codex_model_catalog
CODEX_MODEL_CATALOG_SRC = test_codex_model_catalog.c
AGENTCORE_MEMORY_CODEC_BIN ?= ../../../build/abi-modern-agentcore-memory-codec/test_agentcore_memory_codec
AGENTCORE_MEMORY_CODEC_SRC = test_agentcore_memory_codec.c
AGENTCORE_CLIENTS_BIN ?= ../../../build/abi-modern-agentcore-clients/test_agentcore_clients
AGENTCORE_CLIENTS_SRC = test_agentcore_clients.c
AGENTCORE_RUNTIME_CODEC_BIN ?= ../../../build/abi-modern-agentcore-runtime-codec/test_agentcore_runtime_codec
AGENTCORE_RUNTIME_CODEC_SRC = test_agentcore_runtime_codec.c
AGENTCORE_AGUI_CODEC_BIN ?= ../../../build/abi-modern-agentcore-agui-codec/test_agentcore_agui_codec
AGENTCORE_AGUI_CODEC_SRC = test_agentcore_agui_codec.c
AGENTCORE_POLICY_OBS_BIN ?= ../../../build/abi-modern-agentcore-policy-observability/test_agentcore_policy_observability
AGENTCORE_POLICY_OBS_SRC = test_agentcore_policy_observability.c
AGENTCORE_EVAL_TRACE_BIN ?= ../../../build/abi-modern-agentcore-eval-trace/test_agentcore_eval_trace
AGENTCORE_EVAL_TRACE_SRC = test_agentcore_eval_trace.c
AGENTCORE_SIGV4_BIN ?= ../../../build/abi-modern-agentcore-sigv4/test_agentcore_gateway_sigv4
AGENTCORE_SIGV4_SRC = test_agentcore_gateway_sigv4.c
AGENTCORE_GWCONFIG_BIN ?= ../../../build/abi-modern-agentcore-gwconfig/test_agentcore_gateway_config
AGENTCORE_GWCONFIG_SRC = test_agentcore_gateway_config.c
AGENTCORE_IDENTITY_BIN ?= ../../../build/abi-modern-agentcore-identity/test_agentcore_identity
AGENTCORE_IDENTITY_SRC = test_agentcore_identity.c
AGENTCORE_SHELL_BIN ?= ../../../build/abi-modern-agentcore-shell/test_agentcore_shell_codec
AGENTCORE_SHELL_SRC = test_agentcore_shell_codec.c
AGENTCORE_PAYMENT_BIN ?= ../../../build/abi-modern-agentcore-payment/test_agentcore_payment_parser
AGENTCORE_PAYMENT_SRC = test_agentcore_payment_parser.c
AGENTCORE_POLICY_TOOLSESS_BIN ?= ../../../build/abi-modern-agentcore-policy-toolsession/test_agentcore_policy_toolsession
AGENTCORE_POLICY_TOOLSESS_SRC = test_agentcore_policy_toolsession.c
AGENTCORE_RUNTIME_VALUE_BIN ?= ../../../build/abi-modern-agentcore-runtime-value/test_agentcore_runtime_value
AGENTCORE_RUNTIME_VALUE_SRC = test_agentcore_runtime_value.c
AGENTCORE_CONFIG_VALUES_BIN ?= ../../../build/abi-modern-agentcore-config-values/test_agentcore_config_values
AGENTCORE_CONFIG_VALUES_SRC = test_agentcore_config_values.c
AGENTCORE_EVAL_MEMORY_VALUES_BIN ?= ../../../build/abi-modern-agentcore-eval-memory-values/test_agentcore_eval_memory_values
AGENTCORE_EVAL_MEMORY_VALUES_SRC = test_agentcore_eval_memory_values.c
AGENTCORE_REGISTRY_BATCH_GET_BIN ?= ../../../build/abi-modern-agentcore-registry-batch-get/test_agentcore_registry_batch_get
AGENTCORE_REGISTRY_BATCH_GET_SRC = test_agentcore_registry_batch_get.c
AGENTCORE_DATASET_RESULT_BIN ?= ../../../build/abi-modern-agentcore-dataset-result/test_agentcore_dataset_result
AGENTCORE_DATASET_RESULT_SRC = test_agentcore_dataset_result.c
AGENTCORE_EVAL_INSIGHTS_BIN ?= ../../../build/abi-modern-agentcore-eval-insights/test_agentcore_eval_insights
AGENTCORE_EVAL_INSIGHTS_SRC = test_agentcore_eval_insights.c
P2P_HOSTED_REGISTRY_STORE_BIN ?= ../../../build/abi-modern-p2p-hosted-registry-store/test_p2p_hosted_registry_store
P2P_HOSTED_REGISTRY_STORE_SRC = test_p2p_hosted_registry_store.c
TRACE_AUTO_EXPORTER_BIN ?= ../../../build/abi-modern-trace-auto-exporter/test_trace_auto_exporter
TRACE_AUTO_EXPORTER_SRC = test_trace_auto_exporter.c
AGENTCORE_MEMORY_EXCEPTION_BIN ?= ../../../build/abi-modern-agentcore-memory-exception/test_agentcore_memory_exception
AGENTCORE_MEMORY_EXCEPTION_SRC = test_agentcore_memory_exception.c
CODEX_VALUES_BIN ?= ../../../build/abi-modern-codex-values/test_codex_values
CODEX_VALUES_SRC = test_codex_values.c
MCP_SERVER_VALUES_BIN ?= ../../../build/abi-modern-mcp-server-values/test_mcp_server_values
MCP_SERVER_VALUES_SRC = test_mcp_server_values.c
GENERIC_OPENAI_BASEURL_POLICY_BIN ?= ../../../build/abi-modern-generic-openai-baseurl-policy/test_generic_openai_baseurl_policy
GENERIC_OPENAI_BASEURL_POLICY_SRC = test_generic_openai_baseurl_policy.c
TRACE_DEBUG_VALUES_BIN ?= ../../../build/abi-modern-trace-debug-values/test_trace_debug_values
TRACE_DEBUG_VALUES_SRC = test_trace_debug_values.c
PIPE_TRACER_MERGE_EXPORT_BIN ?= ../../../build/abi-modern-pipe-tracer-merge-export/test_pipe_tracer_merge_export
PIPE_TRACER_MERGE_EXPORT_SRC = test_pipe_tracer_merge_export.c
DEFAULTS_REASONING_ENUMS_BIN ?= ../../../build/abi-modern-defaults-reasoning-enums/test_defaults_reasoning_enums
DEFAULTS_REASONING_ENUMS_SRC = test_defaults_reasoning_enums.c
TRACE_SINK_CALLBACK_BIN ?= ../../../build/abi-modern-trace-sink-callback/test_trace_sink_callback
TRACE_SINK_CALLBACK_SRC = test_trace_sink_callback.c
STDIO_BUFFER_ROUTES_BIN ?= ../../../build/abi-modern-stdio-buffer-routes/test_stdio_buffer_routes
STDIO_BUFFER_ROUTES_SRC = test_stdio_buffer_routes.c
STDIO_SESSION_ROUTES_BIN ?= ../../../build/abi-modern-stdio-session-routes/test_stdio_session_routes
STDIO_SESSION_ROUTES_SRC = test_stdio_session_routes.c
CONTEXT_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-context-remaining-routes/test_context_remaining_routes
CONTEXT_REMAINING_ROUTES_SRC = test_context_remaining_routes.c
PIPE_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-pipe-remaining-routes/test_pipe_remaining_routes
PIPE_REMAINING_ROUTES_SRC = test_pipe_remaining_routes.c
PIPE_BUILDER_ROUTES_BIN ?= ../../../build/abi-modern-pipe-builder-routes/test_pipe_builder_routes
PIPE_BUILDER_ROUTES_SRC = test_pipe_builder_routes.c
JUNCTION_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-junction-remaining-routes/test_junction_remaining_routes
JUNCTION_REMAINING_ROUTES_SRC = test_junction_remaining_routes.c
JUNCTION_ROLE_PROMPTS_BIN ?= ../../../build/abi-modern-junction-role-prompts/test_junction_role_prompts
JUNCTION_ROLE_PROMPTS_SRC = test_junction_role_prompts.c
CONTEXT_ACCESS_BIN ?= ../../../build/abi-modern-context-access/test_context_access
CONTEXT_ACCESS_SRC = test_context_access.c
PIPELINE_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-pipeline-remaining-routes/test_pipeline_remaining_routes
PIPELINE_REMAINING_ROUTES_SRC = test_pipeline_remaining_routes.c
JUNCTION_DTO_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-junction-dto-remaining-routes/test_junction_dto_remaining_routes
JUNCTION_DTO_REMAINING_ROUTES_SRC = test_junction_dto_remaining_routes.c
P2P_QUERY_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-p2p-query-remaining-routes/test_p2p_query_remaining_routes
P2P_QUERY_REMAINING_ROUTES_SRC = test_p2p_query_remaining_routes.c
P2P_DTO_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-p2p-distribution-dto-remaining-routes/test_p2p_distribution_dto_remaining_routes
P2P_DTO_REMAINING_ROUTES_SRC = test_p2p_distribution_dto_remaining_routes.c
GRID_STATE_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-distribution-grid-state-remaining-routes/test_distribution_grid_state_remaining_routes
GRID_STATE_REMAINING_ROUTES_SRC = test_distribution_grid_state_remaining_routes.c
GRID_DEFAULTS_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-distribution-grid-defaults-remaining-routes/test_distribution_grid_defaults_remaining_routes
GRID_DEFAULTS_REMAINING_ROUTES_SRC = test_distribution_grid_defaults_remaining_routes.c
DTO_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-dto-remaining-routes/test_dto_remaining_routes
DTO_REMAINING_ROUTES_SRC = test_dto_remaining_routes.c
PATH_OBJECT_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-path-object-remaining-routes/test_path_object_remaining_routes
PATH_OBJECT_REMAINING_ROUTES_SRC = test_path_object_remaining_routes.c
PUMP_STATION_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-pump-station-remaining-routes/test_pump_station_remaining_routes
PUMP_STATION_REMAINING_ROUTES_SRC = test_pump_station_remaining_routes.c
PUMP_STATION_SESSION_BIN ?= ../../../build/abi-modern-pump-station-session/test_pump_station_session
PUMP_STATION_SESSION_SRC = test_pump_station_session.c
UTIL_TYPE_REFLECTION_ROUTES_BIN ?= ../../../build/abi-modern-util-type-reflection-routes/test_util_type_reflection_routes
UTIL_TYPE_REFLECTION_ROUTES_SRC = test_util_type_reflection_routes.c
UTIL_HTTP_ROUTES_BIN ?= ../../../build/abi-modern-util-http-routes/test_util_http_routes
UTIL_HTTP_ROUTES_SRC = test_util_http_routes.c
DTO_STATE_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-dto-state-remaining-routes/test_dto_state_remaining_routes
DTO_STATE_REMAINING_ROUTES_SRC = test_dto_state_remaining_routes.c
CONTEXT_COPY_ROUTES_BIN ?= ../../../build/abi-modern-context-copy-routes/test_context_copy_routes
CONTEXT_COPY_ROUTES_SRC = test_context_copy_routes.c
POLICY_REGISTRY_ROUTES_BIN ?= ../../../build/abi-modern-policy-registry-routes/test_policy_registry_remaining_routes
POLICY_REGISTRY_ROUTES_SRC = test_policy_registry_remaining_routes.c
MUTEX_LOCK_ROUTES_BIN ?= ../../../build/abi-modern-mutex-lock-routes/test_mutex_lock_routes
MUTEX_LOCK_ROUTES_SRC = test_mutex_lock_routes.c
TRACE_STORE_FILE_BACKED_ROUTE_BIN ?= ../../../build/abi-modern-trace-store-file-backed-route/test_trace_store_file_backed_route
TRACE_STORE_FILE_BACKED_ROUTE_SRC = test_trace_store_file_backed_route.c
MANIFOLD_REMAINING_ROUTES_BIN ?= ../../../build/abi-modern-manifold-remaining-routes/test_manifold_remaining_routes
MANIFOLD_REMAINING_ROUTES_SRC = test_manifold_remaining_routes.c
PCP_EXECUTOR_EXECUTE_ROUTES_BIN ?= ../../../build/abi-modern-pcp-executor-execute-routes/test_pcp_executor_execute_routes
PCP_EXECUTOR_EXECUTE_ROUTES_SRC = test_pcp_executor_execute_routes.c
DYNAMIC_FUNCTION_CALLBACK_BIN ?= ../../../build/abi-modern-dynamic-function-callback/test_dynamic_function_callback
DYNAMIC_FUNCTION_CALLBACK_SRC = test_dynamic_function_callback.c
P2P_HOSTED_REGISTRY_CLIENT_TOOLS_BIN ?= ../../../build/abi-modern-p2p-hosted-registry-client-tools/test_p2p_hosted_registry_client_tools
P2P_HOSTED_REGISTRY_CLIENT_TOOLS_SRC = test_p2p_hosted_registry_client_tools.c
CONTAINER_CONTENT_ROUTES_BIN ?= ../../../build/abi-modern-container-content-routes/test_container_content_routes
CONTAINER_CONTENT_ROUTES_SRC = test_container_content_routes.c
CONNECTOR_FEATURE_BIN ?= ../../../build/abi-modern-connector-feature-selection/test_connector_feature_selection
CONNECTOR_FEATURE_SRC = test_connector_feature_selection.c
LOCAL_CONTEXT_PERSISTENCE_BIN ?= ../../../build/abi-modern-local-context-persistence/test_local_context_persistence
LOCAL_CONTEXT_PERSISTENCE_SRC = test_local_context_persistence.c
CONTEXT_PERSISTENCE_BACKEND_BIN ?= ../../../build/abi-modern-context-persistence-backend/test_context_persistence_backend
CONTEXT_PERSISTENCE_BACKEND_SRC = test_context_persistence_backend.c
CONTEXT_REMOTE_ROUTES_BIN ?= ../../../build/abi-modern-context-remote-routes/test_context_remote_routes
CONTEXT_REMOTE_ROUTES_SRC = test_context_remote_routes.c
CONTEXT_LOCK_ISOLATED_BIN ?= ../../../build/abi-modern-context-lock-isolated/test_context_lock_isolated
CONTEXT_LOCK_ISOLATED_SRC = test_context_lock_isolated.c
HOST_ENTRYPOINTS_BIN ?= ../../../build/abi-modern-host-entrypoints/test_host_entrypoints
HOST_ENTRYPOINTS_SRC = test_host_entrypoints.c
HIGHBIT_HANDLE_CYCLE_BIN ?= ../../../build/abi-modern-highbit-handle-cycle/test_highbit_handle_cycle
HIGHBIT_HANDLE_CYCLE_SRC = test_highbit_handle_cycle.c
CONTENT_ACTIONS_BIN ?= ../../../build/abi-modern-content-actions/test_content_actions
CONTENT_ACTIONS_SRC = test_content_actions.c
TRACE_AUTH_CORS_BIN ?= ../../../build/abi-modern-trace-auth-cors/test_trace_auth_cors
TRACE_AUTH_CORS_SRC = test_trace_auth_cors.c
PIPE_FIELD_STRINGS_BIN ?= ../../../build/abi-modern-pipe-field-strings/test_pipe_field_strings
PIPE_FIELD_STRINGS_SRC = test_pipe_field_strings.c
OUTPUT_BUFFER_STAGING_BIN ?= ../../../build/abi-modern-output-buffer-staging/test_output_buffer_staging
OUTPUT_BUFFER_STAGING_SRC = test_output_buffer_staging.c
JUNCTION_WORKFLOW_JSON_BIN ?= ../../../build/abi-modern-junction-workflow-json/test_junction_workflow_json
JUNCTION_WORKFLOW_JSON_SRC = test_junction_workflow_json.c
CONTENT_DEEPCOPY_BIN ?= ../../../build/abi-modern-content-deepcopy/test_tpipe_abi
TRACE_TYPED_CONFIG_BIN ?= ../../../build/abi-modern-trace-typed-config/test_trace_server_typed_config
TRACE_TYPED_CONFIG_SRC = test_trace_server_typed_config.c
CONTEXT_MEMORY_SELECTION_BIN ?= ../../../build/abi-modern-context-memory-selection/test_context_memory_feature_selection
CONTEXT_MEMORY_SELECTION_SRC = test_context_memory_feature_selection.c
THROWABLE_CALLBACK_BIN ?= ../../../build/abi-modern-throwable-callback/test_throwable_callback
THROWABLE_CALLBACK_SRC = test_throwable_callback.c
DECLARED_HANDLE_CALLBACK_STRICT_BIN ?= ../../../build/abi-modern-declared-handle-callback-strict/test_declared_handle_callback_strict
DECLARED_HANDLE_CALLBACK_STRICT_SRC = test_declared_handle_callback_strict.c
# MetadataBank memory-group coverage. Override TPIPE_SO with the memory-only
# image (-PtpipeAbi.include=core,handle,callbacks,memory) to exercise the
# classification fix; a memory-excluded image prunes these symbols, so the
# fixture then fails to link.
METADATA_BANK_MEMORY_GROUP_BIN ?= ../../../build/abi-modern-metadata-bank-memory-group/test_metadata_bank_memory_group
METADATA_BANK_MEMORY_GROUP_SRC = test_metadata_bank_memory_group.c
# ContextBank failure diagnostics (ABI-001). Proves a failing ContextBank call
# always refreshes the thread-local last error while keeping its legacy return
# code, so a C host can name the cause instead of re-reading a stale value.
CONTEXTBANK_ERROR_DIAGNOSTIC_BIN ?= ../../../build/abi-modern-contextbank-error-diagnostic/test_contextbank_error_diagnostic
CONTEXTBANK_ERROR_DIAGNOSTIC_SRC = test_contextbank_error_diagnostic.c
# TraceServerRegistry deferred store resolution (ABI-007). Proves a store that
# cannot be opened degrades to the in-memory provider and reports the real cause
# instead of leaving the registry class erroneous for every later entrypoint.
TRACE_REGISTRY_STORE_LAZY_BIN ?= ../../../build/abi-modern-trace-registry-store-lazy/test_trace_registry_store_lazy
TRACE_REGISTRY_STORE_LAZY_SRC = test_trace_registry_store_lazy.c
# Capability manifest and exported-symbol parity (ABI-005). Proves the manifest,
# the physical pruning and the emitted C guards all share one requirement
# predicate, so TPipe_getCapabilities never advertises a symbol the image pruned
# and never hides one it exported. The discriminating run is a codex-excluded
# image, where the six two-group Codex entrypoints must leave both the manifest
# and the dynamic symbol table. The fixture resolves those entrypoints with
# dlsym, so it links in every configuration and needs the loader library.
SYMBOL_MANIFEST_PARITY_BIN ?= ../../../build/abi-modern-symbol-manifest-parity/test_symbol_manifest_parity
SYMBOL_MANIFEST_PARITY_SRC = test_symbol_manifest_parity.c
SYMBOL_MANIFEST_PARITY_LIBS ?= -ldl
# Sweep-gap closure fixture (2026-10-24 deep-dive). Exercises the 17 C
# entrypoints added to close the genuine gaps the 11-lens sweep surfaced:
# the P2P recursive streaming-callback removal trio, the semantic-compression
# corpus audit, the secure scope-aware memory-introspection tool family, and
# the ContextAccess denial-reason enumeration.
SWEEP_GAP_CLOSURE_BIN ?= ../../../build/abi-modern-sweep-gap-closure-20261024/test_sweep_gap_closure
SWEEP_GAP_CLOSURE_SRC = test_sweep_gap_closure.c

CORE_MAIN_CATCHUP_SLICE_A_BIN ?= ../../../build/abi-modern-slice-a/test_core_main_catchup_slice_a
CORE_MAIN_CATCHUP_SLICE_A_SRC = test_core_main_catchup_slice_a.c

PUMPSTATION_MAIN_CATCHUP_SLICE_B_BIN ?= ../../../build/abi-modern-slice-b/test_pumpstation_main_catchup_slice_b
PUMPSTATION_MAIN_CATCHUP_SLICE_B_SRC = test_pumpstation_main_catchup_slice_b.c

PROVIDER_MAIN_CATCHUP_SLICE_C_BIN ?= ../../../build/abi-modern-slice-c/test_provider_main_catchup_slice_c
PROVIDER_MAIN_CATCHUP_SLICE_C_SRC = test_provider_main_catchup_slice_c.c

MAIN_CATCHUP_SLICE_E_BIN ?= ../../../build/abi-modern-slice-e/test_main_catchup_slice_e
MAIN_CATCHUP_SLICE_E_SRC = test_main_catchup_slice_e.c
ABI_DRIFT_CATCHUP_BIN ?= ../../../build/abi-drift-catchup/test_abi_drift_catchup
ABI_DRIFT_CATCHUP_SRC = test_abi_drift_catchup.c

.PHONY: all clean test feature-selection test-feature-selection p2p-feature-selection test-p2p-feature-selection p2p-pipeline-handles test-p2p-pipeline-handles test-p2p-pipeline-handles-lldb p2p-interface-objects test-p2p-interface-objects test-p2p-interface-objects-lldb reflection-prefix-image reflection-prefix test-reflection-prefix test-reflection-prefix-lldb agent-descriptor test-agent-descriptor bedrock-config test-bedrock-config test-bedrock-config-lldb content-variants test-content-variants deep-copy-root test-deep-copy-root test-deep-copy-root-lldb content-deepcopy test-content-deepcopy test-content-deepcopy-lldb ollama-serve test-ollama-serve test-ollama-serve-lldb ollama-typicalp test-ollama-typicalp test-ollama-typicalp-lldb ollama-endpoints test-ollama-endpoints test-ollama-endpoints-lldb ollama-utilities test-ollama-utilities test-ollama-utilities-lldb ollama-utilities-custom-deallocator test-ollama-utilities-custom-deallocator test-ollama-utilities-custom-deallocator-lldb openrouter-config-extended test-openrouter-config-extended pcp-execution-contexts test-pcp-execution-contexts mcp-json-surface test-mcp-json-surface test-mcp-json-surface-lldb mcp-remaining-routes test-mcp-remaining-routes test-mcp-remaining-routes-lldb trace-provider-configs test-trace-provider-configs test-trace-provider-configs-lldb trace-sink-callback test-trace-sink-callback test-trace-sink-callback-lldb stdio-buffer-routes test-stdio-buffer-routes test-stdio-buffer-routes-lldb context-remaining-routes test-context-remaining-routes test-context-remaining-routes-lldb pipe-remaining-routes test-pipe-remaining-routes test-pipe-remaining-routes-lldb pipe-builder-routes test-pipe-builder-routes test-pipe-builder-routes-lldb junction-remaining-routes test-junction-remaining-routes-lldb junction-remaining-routes test-junction-remaining-routes content-actions test-content-actions trace-auth-cors test-trace-auth-cors pipe-field-strings test-pipe-field-strings test-pipe-field-strings-lldb trace-typed-config test-trace-typed-config test-trace-typed-config-lldb context-memory-selection test-context-memory-selection throwable-callback test-throwable-callback test-throwable-callback-lldb pipeline-remaining-routes test-pipeline-remaining-routes test-pipeline-remaining-routes-lldb junction-dto-remaining-routes test-junction-dto-remaining-routes test-junction-dto-remaining-routes-lldb p2p-query-remaining-routes test-p2p-query-remaining-routes test-p2p-query-remaining-routes-lldb p2p-distribution-dto-remaining-routes test-p2p-distribution-dto-remaining-routes test-p2p-distribution-dto-remaining-routes-lldb distribution-grid-state-remaining-routes test-distribution-grid-state-remaining-routes test-distribution-grid-state-remaining-routes-lldb distribution-grid-defaults-remaining-routes test-distribution-grid-defaults-remaining-routes-lldb dto-remaining-routes test-dto-remaining-routes test-dto-state-remaining-routes test-dto-state-remaining-routes-lldb context-copy-routes test-context-copy-routes test-context-copy-routes-lldb policy-registry-routes test-policy-registry-routes test-policy-registry-routes-lldb mutex-lock-routes test-mutex-lock-routes test-mutex-lock-routes-lldb p2p-hosted-registry-client-tools test-p2p-hosted-registry-client-tools test-p2p-hosted-registry-client-tools-lldb context-lock-isolated test-context-lock-isolated test-context-lock-isolated-lldb test-smoke-lldb

.PHONY: abi-fixed-width-types
abi-fixed-width-types: $(TPIPE_SO)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) -fsyntax-only test_abi_fixed_width_types.c

all: $(BIN)

$(BIN): $(SRC) $(HDR) $(TPIPE_SO)
	$(CC) $(CFLAGS) -I. $(SRC) -o $(BIN) -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test: $(BIN) abi-fixed-width-types
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH ./$(BIN)

.PHONY: test-smoke-lldb
test-smoke-lldb: $(BIN)
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(BIN))"' \
		-s ../lldb/smoke.lldb

.PHONY: generic-openai-access-profile test-generic-openai-access-profile test-generic-openai-access-profile-lldb
generic-openai-access-profile: $(GENERIC_OPENAI_PROFILE_BIN)

$(GENERIC_OPENAI_PROFILE_BIN): $(GENERIC_OPENAI_PROFILE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -pthread -I. $(GENERIC_OPENAI_PROFILE_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-generic-openai-access-profile: generic-openai-access-profile
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(GENERIC_OPENAI_PROFILE_BIN))

test-generic-openai-access-profile-lldb: generic-openai-access-profile
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(GENERIC_OPENAI_PROFILE_BIN))"' \
		-s ../lldb/generic_openai_access_profile.lldb

feature-selection: $(FEATURE_BIN)

$(FEATURE_BIN): $(FEATURE_SRC) $(HDR) $(FEATURE_TPIPE_SO)
	$(CC) $(CFLAGS) -I. $(FEATURE_SRC) -o $(FEATURE_BIN) -L$(dir $(FEATURE_TPIPE_SO)) -ltpipe-abi-reduced $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(FEATURE_TPIPE_SO)))

test-feature-selection: feature-selection
	LD_LIBRARY_PATH=$(abspath $(dir $(FEATURE_TPIPE_SO))):$$LD_LIBRARY_PATH ./$(FEATURE_BIN)

p2p-feature-selection: $(P2P_FEATURE_BIN)

$(P2P_FEATURE_BIN): $(P2P_FEATURE_SRC) $(HDR) $(P2P_FEATURE_TPIPE_SO)
	$(CC) $(CFLAGS) -I. $(P2P_FEATURE_SRC) -o $(P2P_FEATURE_BIN) -L$(dir $(P2P_FEATURE_TPIPE_SO)) -ltpipe-abi-p2p $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(P2P_FEATURE_TPIPE_SO)))

test-p2p-feature-selection: p2p-feature-selection
	LD_LIBRARY_PATH=$(abspath $(dir $(P2P_FEATURE_TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(P2P_FEATURE_BIN))

p2p-pipeline-handles: $(P2P_PIPELINE_BIN)

$(P2P_PIPELINE_BIN): $(P2P_PIPELINE_SRC) $(HDR) $(P2P_PIPELINE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(P2P_PIPELINE_SRC) -o $@ -L$(dir $(P2P_PIPELINE_SO)) -ltpipe-abi-p2p-pipeline $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(P2P_PIPELINE_SO)))

test-p2p-pipeline-handles: p2p-pipeline-handles
	LD_LIBRARY_PATH=$(abspath $(dir $(P2P_PIPELINE_SO))):$$LD_LIBRARY_PATH $(abspath $(P2P_PIPELINE_BIN))

test-p2p-pipeline-handles-lldb: p2p-pipeline-handles
	LD_LIBRARY_PATH=$(abspath $(dir $(P2P_PIPELINE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(P2P_PIPELINE_BIN))"' \
		-s ../lldb/p2p_pipeline_handles.lldb

p2p-interface-objects: $(P2P_INTERFACE_OBJECT_BIN)

$(P2P_INTERFACE_OBJECT_BIN): $(P2P_INTERFACE_OBJECT_SRC) $(HDR) $(P2P_INTERFACE_OBJECT_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(P2P_INTERFACE_OBJECT_SRC) -o $@ -L$(dir $(P2P_INTERFACE_OBJECT_SO)) -ltpipe-abi-p2p-interface-objects $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(P2P_INTERFACE_OBJECT_SO)))

test-p2p-interface-objects: p2p-interface-objects
	LD_LIBRARY_PATH=$(abspath $(dir $(P2P_INTERFACE_OBJECT_SO))):$$LD_LIBRARY_PATH $(abspath $(P2P_INTERFACE_OBJECT_BIN))

test-p2p-interface-objects-lldb: p2p-interface-objects
	LD_LIBRARY_PATH=$(abspath $(dir $(P2P_INTERFACE_OBJECT_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(P2P_INTERFACE_OBJECT_BIN))"' \
		-s ../lldb/p2p_interface_object_handles.lldb

reflection-prefix-image:
	cd ../../.. && ./gradlew :TPipe-Native:tpipeAbiSharedLibrary \
		-PtpipeAbi.includeReflectionTestFixtures=true \
		-PtpipeAbi.reflectionPrefixes=$(REFLECTION_PREFIXES) \
		-PtpipeAbi.outputDirectory=$(abspath $(REFLECTION_PREFIX_IMAGE_DIR))

$(REFLECTION_PREFIX_SO): reflection-prefix-image ;

$(REFLECTION_PREFIX_BIN): $(REFLECTION_PREFIX_SRC) $(HDR) $(ISOLATE_HDR) $(REFLECTION_PREFIX_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. -I$(dir $(REFLECTION_PREFIX_SO)) $(REFLECTION_PREFIX_SRC) -o $(REFLECTION_PREFIX_BIN) -L$(dir $(REFLECTION_PREFIX_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(REFLECTION_PREFIX_SO)))

reflection-prefix: $(REFLECTION_PREFIX_BIN)

test-reflection-prefix: reflection-prefix
	LD_LIBRARY_PATH=$(abspath $(dir $(REFLECTION_PREFIX_SO))):$$LD_LIBRARY_PATH $(abspath $(REFLECTION_PREFIX_BIN))

test-reflection-prefix-lldb: reflection-prefix
	LD_LIBRARY_PATH=$(abspath $(dir $(REFLECTION_PREFIX_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(REFLECTION_PREFIX_BIN))"' \
		-s ../lldb/reflection_prefix.lldb

agent-descriptor: $(AGENT_DESCRIPTOR_BIN)

$(AGENT_DESCRIPTOR_BIN): $(AGENT_DESCRIPTOR_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(AGENT_DESCRIPTOR_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agent-descriptor: agent-descriptor
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(AGENT_DESCRIPTOR_BIN))

bedrock-config: $(BEDROCK_CONFIG_BIN)

$(BEDROCK_CONFIG_BIN): $(BEDROCK_CONFIG_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(BEDROCK_CONFIG_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-bedrock-config: bedrock-config
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(BEDROCK_CONFIG_BIN))

test-bedrock-config-lldb: bedrock-config
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-s ../lldb/bedrock_config_bridge.lldb -- $(abspath $(BEDROCK_CONFIG_BIN))

content-variants: $(CONTENT_VARIANTS_BIN)

$(CONTENT_VARIANTS_BIN): $(CONTENT_VARIANTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(CONTENT_VARIANTS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-content-variants: content-variants
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTENT_VARIANTS_BIN))

deep-copy-root: $(DEEPCOPY_ROOT_BIN)

$(DEEPCOPY_ROOT_BIN): $(DEEPCOPY_ROOT_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(DEEPCOPY_ROOT_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-deep-copy-root: deep-copy-root
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(DEEPCOPY_ROOT_BIN))

test-deep-copy-root-lldb: deep-copy-root
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(DEEPCOPY_ROOT_BIN))"' \
		-s ../lldb/deepcopy_declared_root.lldb

content-deepcopy: $(CONTENT_DEEPCOPY_BIN)

$(CONTENT_DEEPCOPY_BIN): $(SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-content-deepcopy: content-deepcopy
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTENT_DEEPCOPY_BIN))

test-content-deepcopy-lldb: content-deepcopy
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTENT_DEEPCOPY_BIN))"' \
		-s ../lldb/content_deepcopy.lldb

ollama-serve: $(OLLAMA_SERVE_BIN)

$(OLLAMA_SERVE_BIN): $(OLLAMA_SERVE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -I. $(OLLAMA_SERVE_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-ollama-serve: ollama-serve
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(OLLAMA_SERVE_BIN))

test-ollama-serve-lldb: ollama-serve
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(OLLAMA_SERVE_BIN))"' \
		-s ../lldb/ollama_serve_entrypoint.lldb

ollama-typicalp: $(OLLAMA_TYPICALP_BIN)

$(OLLAMA_TYPICALP_BIN): $(OLLAMA_TYPICALP_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(OLLAMA_TYPICALP_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-ollama-typicalp: ollama-typicalp
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(OLLAMA_TYPICALP_BIN))

test-ollama-typicalp-lldb: ollama-typicalp
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --batch \
		-o 'platform select host' -o 'file "$(abspath $(OLLAMA_TYPICALP_BIN))"' \
		-s ../lldb/ollama_typical_p.lldb

ollama-endpoints: $(OLLAMA_ENDPOINTS_BIN)

$(OLLAMA_ENDPOINTS_BIN): $(OLLAMA_ENDPOINTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(OLLAMA_ENDPOINTS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-ollama-endpoints: ollama-endpoints
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(OLLAMA_ENDPOINTS_BIN))

test-ollama-endpoints-lldb: ollama-endpoints
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --batch \
		-o 'platform select host' -o 'file "$(abspath $(OLLAMA_ENDPOINTS_BIN))"' \
		-s ../lldb/ollama_endpoints.lldb

ollama-utilities: $(OLLAMA_UTILITIES_BIN)

$(OLLAMA_UTILITIES_BIN): $(OLLAMA_UTILITIES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(OLLAMA_UTILITIES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-ollama-utilities: ollama-utilities
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(OLLAMA_UTILITIES_BIN))

test-ollama-utilities-lldb: ollama-utilities
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --batch \
		-o 'platform select host' -o 'file "$(abspath $(OLLAMA_UTILITIES_BIN))"' \
		-s ../lldb/ollama_public_utilities.lldb

ollama-utilities-custom-deallocator: $(OLLAMA_UTILITIES_CUSTOM_DEALLOC_BIN)

$(OLLAMA_UTILITIES_CUSTOM_DEALLOC_BIN): $(OLLAMA_UTILITIES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -DTPIPE_USE_CALLBACK_RESULT_DEALLOCATOR -I. $(OLLAMA_UTILITIES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-ollama-utilities-custom-deallocator: ollama-utilities-custom-deallocator
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(OLLAMA_UTILITIES_CUSTOM_DEALLOC_BIN))

test-ollama-utilities-custom-deallocator-lldb: ollama-utilities-custom-deallocator
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --batch \
		-o 'platform select host' -o 'file "$(abspath $(OLLAMA_UTILITIES_CUSTOM_DEALLOC_BIN))"' \
		-s ../lldb/ollama_public_utilities.lldb

openrouter-config-extended: $(OPENROUTER_CONFIG_EXTENDED_BIN)

$(OPENROUTER_CONFIG_EXTENDED_BIN): $(OPENROUTER_CONFIG_EXTENDED_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(OPENROUTER_CONFIG_EXTENDED_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-openrouter-config-extended: openrouter-config-extended
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(OPENROUTER_CONFIG_EXTENDED_BIN))

pcp-execution-contexts: $(PCP_EXECUTION_CONTEXTS_BIN)

$(PCP_EXECUTION_CONTEXTS_BIN): $(PCP_EXECUTION_CONTEXTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PCP_EXECUTION_CONTEXTS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pcp-execution-contexts: pcp-execution-contexts
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PCP_EXECUTION_CONTEXTS_BIN))

mcp-json-surface: $(MCP_JSON_SURFACE_BIN)

$(MCP_JSON_SURFACE_BIN): $(MCP_JSON_SURFACE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(MCP_JSON_SURFACE_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-mcp-json-surface: mcp-json-surface
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(MCP_JSON_SURFACE_BIN))

test-mcp-json-surface-lldb: mcp-json-surface
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(MCP_JSON_SURFACE_BIN))"' \
		-s ../lldb/mcp_json_surface.lldb

mcp-remaining-routes: $(MCP_REMAINING_ROUTES_BIN)

$(MCP_REMAINING_ROUTES_BIN): $(MCP_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(MCP_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-mcp-remaining-routes: mcp-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(MCP_REMAINING_ROUTES_BIN))

test-mcp-remaining-routes-lldb: mcp-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(MCP_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/mcp_remaining_routes.lldb

.PHONY: mcp-client-roles test-mcp-client-roles test-mcp-client-roles-lldb

mcp-client-roles: $(MCP_CLIENT_ROLES_BIN)

$(MCP_CLIENT_ROLES_BIN): $(MCP_CLIENT_ROLES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(MCP_CLIENT_ROLES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-mcp-client-roles: mcp-client-roles
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(MCP_CLIENT_ROLES_BIN))

test-mcp-client-roles-lldb: mcp-client-roles
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(MCP_CLIENT_ROLES_BIN))"' \
		-s ../lldb/mcp_client_roles.lldb

trace-provider-configs: $(TRACE_PROVIDER_CONFIGS_BIN)

$(TRACE_PROVIDER_CONFIGS_BIN): $(TRACE_PROVIDER_CONFIGS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(TRACE_PROVIDER_CONFIGS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-provider-configs: trace-provider-configs
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(TRACE_PROVIDER_CONFIGS_BIN))

test-trace-provider-configs-lldb: trace-provider-configs
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(TRACE_PROVIDER_CONFIGS_BIN))"' \
		-s ../lldb/trace_provider_configs.lldb

trace-sink-callback: $(TRACE_SINK_CALLBACK_BIN)

$(TRACE_SINK_CALLBACK_BIN): $(TRACE_SINK_CALLBACK_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(TRACE_SINK_CALLBACK_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-sink-callback: trace-sink-callback
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(TRACE_SINK_CALLBACK_BIN))

test-trace-sink-callback-lldb: trace-sink-callback
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(TRACE_SINK_CALLBACK_BIN))"' \
		-s ../lldb/trace_sink_callback.lldb

stdio-buffer-routes: $(STDIO_BUFFER_ROUTES_BIN)

$(STDIO_BUFFER_ROUTES_BIN): $(STDIO_BUFFER_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(STDIO_BUFFER_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-stdio-buffer-routes: stdio-buffer-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(STDIO_BUFFER_ROUTES_BIN))

test-stdio-buffer-routes-lldb: stdio-buffer-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(STDIO_BUFFER_ROUTES_BIN))"' \
		-s ../lldb/stdio_buffer_routes.lldb

stdio-session-routes: $(STDIO_SESSION_ROUTES_BIN)

$(STDIO_SESSION_ROUTES_BIN): $(STDIO_SESSION_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(STDIO_SESSION_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-stdio-session-routes: stdio-session-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(STDIO_SESSION_ROUTES_BIN))

test-stdio-session-routes-lldb: stdio-session-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(STDIO_SESSION_ROUTES_BIN))"' \
		-s ../lldb/stdio_session_routes.lldb

context-remaining-routes: $(CONTEXT_REMAINING_ROUTES_BIN)

$(CONTEXT_REMAINING_ROUTES_BIN): $(CONTEXT_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTEXT_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-context-remaining-routes: context-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTEXT_REMAINING_ROUTES_BIN))

test-context-remaining-routes-lldb: context-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXT_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/context_remaining_routes.lldb

pipe-remaining-routes: $(PIPE_REMAINING_ROUTES_BIN)

$(PIPE_REMAINING_ROUTES_BIN): $(PIPE_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PIPE_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pipe-remaining-routes: pipe-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PIPE_REMAINING_ROUTES_BIN))

test-pipe-remaining-routes-lldb: pipe-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PIPE_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/pipe_remaining_routes.lldb

pipe-builder-routes: $(PIPE_BUILDER_ROUTES_BIN)

$(PIPE_BUILDER_ROUTES_BIN): $(PIPE_BUILDER_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PIPE_BUILDER_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pipe-builder-routes: pipe-builder-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PIPE_BUILDER_ROUTES_BIN))

test-pipe-builder-routes-lldb: pipe-builder-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PIPE_BUILDER_ROUTES_BIN))"' \
		-s ../lldb/pipe_builder_routes.lldb

junction-remaining-routes: $(JUNCTION_REMAINING_ROUTES_BIN)

$(JUNCTION_REMAINING_ROUTES_BIN): $(JUNCTION_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(JUNCTION_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-junction-remaining-routes: junction-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(JUNCTION_REMAINING_ROUTES_BIN))

test-junction-remaining-routes-lldb: junction-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(JUNCTION_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/junction_remaining_routes.lldb

junction-role-prompts: $(JUNCTION_ROLE_PROMPTS_BIN)

$(JUNCTION_ROLE_PROMPTS_BIN): $(JUNCTION_ROLE_PROMPTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(JUNCTION_ROLE_PROMPTS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-junction-role-prompts: junction-role-prompts
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(JUNCTION_ROLE_PROMPTS_BIN))

test-junction-role-prompts-lldb: junction-role-prompts
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(JUNCTION_ROLE_PROMPTS_BIN))"' \
		-s ../lldb/junction_role_prompts.lldb

.PHONY: junction-role-prompts test-junction-role-prompts test-junction-role-prompts-lldb

context-access: $(CONTEXT_ACCESS_BIN)

$(CONTEXT_ACCESS_BIN): $(CONTEXT_ACCESS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTEXT_ACCESS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-context-access: context-access
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTEXT_ACCESS_BIN))

test-context-access-lldb: context-access
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXT_ACCESS_BIN))"' \
		-s ../lldb/context_access.lldb

.PHONY: context-access test-context-access test-context-access-lldb

pipeline-remaining-routes: $(PIPELINE_REMAINING_ROUTES_BIN)

$(PIPELINE_REMAINING_ROUTES_BIN): $(PIPELINE_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PIPELINE_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pipeline-remaining-routes: pipeline-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PIPELINE_REMAINING_ROUTES_BIN))

test-pipeline-remaining-routes-lldb: pipeline-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PIPELINE_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/pipeline_remaining_routes.lldb

junction-dto-remaining-routes: $(JUNCTION_DTO_REMAINING_ROUTES_BIN)

$(JUNCTION_DTO_REMAINING_ROUTES_BIN): $(JUNCTION_DTO_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(JUNCTION_DTO_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-junction-dto-remaining-routes: junction-dto-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(JUNCTION_DTO_REMAINING_ROUTES_BIN))

test-junction-dto-remaining-routes-lldb: junction-dto-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(JUNCTION_DTO_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/junction_dto_remaining_routes.lldb

p2p-query-remaining-routes: $(P2P_QUERY_REMAINING_ROUTES_BIN)

$(P2P_QUERY_REMAINING_ROUTES_BIN): $(P2P_QUERY_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(P2P_QUERY_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-p2p-query-remaining-routes: p2p-query-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(P2P_QUERY_REMAINING_ROUTES_BIN))

test-p2p-query-remaining-routes-lldb: p2p-query-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(P2P_QUERY_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/p2p_query_remaining_routes.lldb

p2p-distribution-dto-remaining-routes: $(P2P_DTO_REMAINING_ROUTES_BIN)

$(P2P_DTO_REMAINING_ROUTES_BIN): $(P2P_DTO_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(P2P_DTO_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-p2p-distribution-dto-remaining-routes: p2p-distribution-dto-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(P2P_DTO_REMAINING_ROUTES_BIN))

test-p2p-distribution-dto-remaining-routes-lldb: p2p-distribution-dto-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(P2P_DTO_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/p2p_distribution_dto_remaining_routes.lldb

distribution-grid-state-remaining-routes: $(GRID_STATE_REMAINING_ROUTES_BIN)

$(GRID_STATE_REMAINING_ROUTES_BIN): $(GRID_STATE_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(GRID_STATE_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-distribution-grid-state-remaining-routes: distribution-grid-state-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(GRID_STATE_REMAINING_ROUTES_BIN))

test-distribution-grid-state-remaining-routes-lldb: distribution-grid-state-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(GRID_STATE_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/distribution_grid_state_remaining_routes.lldb

distribution-grid-defaults-remaining-routes: $(GRID_DEFAULTS_REMAINING_ROUTES_BIN)

$(GRID_DEFAULTS_REMAINING_ROUTES_BIN): $(GRID_DEFAULTS_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(GRID_DEFAULTS_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-distribution-grid-defaults-remaining-routes: distribution-grid-defaults-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(GRID_DEFAULTS_REMAINING_ROUTES_BIN))

test-distribution-grid-defaults-remaining-routes-lldb: distribution-grid-defaults-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(GRID_DEFAULTS_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/distribution_grid_defaults_remaining_routes.lldb

content-actions: $(CONTENT_ACTIONS_BIN)

$(CONTENT_ACTIONS_BIN): $(CONTENT_ACTIONS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTENT_ACTIONS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-content-actions: content-actions
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTENT_ACTIONS_BIN))

trace-auth-cors: $(TRACE_AUTH_CORS_BIN)

$(TRACE_AUTH_CORS_BIN): $(TRACE_AUTH_CORS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(TRACE_AUTH_CORS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-auth-cors: trace-auth-cors
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(TRACE_AUTH_CORS_BIN))

pipe-field-strings: $(PIPE_FIELD_STRINGS_BIN)

$(PIPE_FIELD_STRINGS_BIN): $(PIPE_FIELD_STRINGS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PIPE_FIELD_STRINGS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pipe-field-strings: pipe-field-strings
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PIPE_FIELD_STRINGS_BIN))

test-pipe-field-strings-lldb: pipe-field-strings
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --batch \
		-o 'platform select host' -o 'file "$(abspath $(PIPE_FIELD_STRINGS_BIN))"' \
		-s ../lldb/pipe_field_strings.lldb

.PHONY: output-buffer-staging test-output-buffer-staging test-output-buffer-staging-lldb

output-buffer-staging: $(OUTPUT_BUFFER_STAGING_BIN)

$(OUTPUT_BUFFER_STAGING_BIN): $(OUTPUT_BUFFER_STAGING_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(OUTPUT_BUFFER_STAGING_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-output-buffer-staging: output-buffer-staging
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(OUTPUT_BUFFER_STAGING_BIN))

test-output-buffer-staging-lldb: output-buffer-staging
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(OUTPUT_BUFFER_STAGING_BIN))"' \
		-s ../lldb/output_buffer_staging.lldb

.PHONY: junction-workflow-json test-junction-workflow-json test-junction-workflow-json-lldb

junction-workflow-json: $(JUNCTION_WORKFLOW_JSON_BIN)

$(JUNCTION_WORKFLOW_JSON_BIN): $(JUNCTION_WORKFLOW_JSON_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(JUNCTION_WORKFLOW_JSON_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-junction-workflow-json: junction-workflow-json
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(JUNCTION_WORKFLOW_JSON_BIN))

test-junction-workflow-json-lldb: junction-workflow-json
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(JUNCTION_WORKFLOW_JSON_BIN))"' \
		-s ../lldb/junction_workflow_json.lldb

trace-typed-config: $(TRACE_TYPED_CONFIG_BIN)

$(TRACE_TYPED_CONFIG_BIN): $(TRACE_TYPED_CONFIG_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(TRACE_TYPED_CONFIG_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-typed-config: trace-typed-config
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(TRACE_TYPED_CONFIG_BIN))

test-trace-typed-config-lldb: trace-typed-config
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(TRACE_TYPED_CONFIG_BIN))"' \
		-s ../lldb/trace_server_typed_config.lldb

context-memory-selection: $(CONTEXT_MEMORY_SELECTION_BIN)

$(CONTEXT_MEMORY_SELECTION_BIN): $(CONTEXT_MEMORY_SELECTION_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTEXT_MEMORY_SELECTION_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-context-memory-selection: context-memory-selection
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTEXT_MEMORY_SELECTION_BIN))

.PHONY: test-context-memory-selection-lldb
test-context-memory-selection-lldb: context-memory-selection
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXT_MEMORY_SELECTION_BIN))"' \
		-s ../lldb/context_memory_selection.lldb

throwable-callback: $(THROWABLE_CALLBACK_BIN)

$(THROWABLE_CALLBACK_BIN): $(THROWABLE_CALLBACK_SRC) $(HDR) $(ISOLATE_HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(THROWABLE_CALLBACK_SRC) -o $(THROWABLE_CALLBACK_BIN) -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-throwable-callback: throwable-callback
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(THROWABLE_CALLBACK_BIN))

test-throwable-callback-lldb: throwable-callback
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(THROWABLE_CALLBACK_BIN))"' \
		-s ../lldb/throwable_callback.lldb

.PHONY: declared-handle-callback-strict test-declared-handle-callback-strict test-declared-handle-callback-strict-lldb

declared-handle-callback-strict: $(DECLARED_HANDLE_CALLBACK_STRICT_BIN)

$(DECLARED_HANDLE_CALLBACK_STRICT_BIN): $(DECLARED_HANDLE_CALLBACK_STRICT_SRC) $(HDR) $(ISOLATE_HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(DECLARED_HANDLE_CALLBACK_STRICT_SRC) -o $@ $(TPIPE_SO) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-declared-handle-callback-strict: declared-handle-callback-strict
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(DECLARED_HANDLE_CALLBACK_STRICT_BIN))

test-declared-handle-callback-strict-lldb: declared-handle-callback-strict
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(DECLARED_HANDLE_CALLBACK_STRICT_BIN))"' \
		-s ../lldb/declared_handle_callback_strict.lldb

dto-remaining-routes: $(DTO_REMAINING_ROUTES_BIN)

$(DTO_REMAINING_ROUTES_BIN): $(DTO_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(DTO_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-dto-remaining-routes: dto-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(DTO_REMAINING_ROUTES_BIN))

test-dto-remaining-routes-lldb: dto-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(DTO_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/dto_remaining_routes.lldb

.PHONY: path-object-remaining-routes test-path-object-remaining-routes test-path-object-remaining-routes-lldb

path-object-remaining-routes: $(PATH_OBJECT_REMAINING_ROUTES_BIN)

$(PATH_OBJECT_REMAINING_ROUTES_BIN): $(PATH_OBJECT_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PATH_OBJECT_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-path-object-remaining-routes: path-object-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PATH_OBJECT_REMAINING_ROUTES_BIN))

test-path-object-remaining-routes-lldb: path-object-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PATH_OBJECT_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/path_object_remaining_routes.lldb

.PHONY: pump-station-remaining-routes test-pump-station-remaining-routes test-pump-station-remaining-routes-lldb

pump-station-remaining-routes: $(PUMP_STATION_REMAINING_ROUTES_BIN)

$(PUMP_STATION_REMAINING_ROUTES_BIN): $(PUMP_STATION_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PUMP_STATION_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pump-station-remaining-routes: pump-station-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PUMP_STATION_REMAINING_ROUTES_BIN))

test-pump-station-remaining-routes-lldb: pump-station-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PUMP_STATION_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/pump_station_remaining_routes.lldb

.PHONY: pump-station-session test-pump-station-session test-pump-station-session-lldb

pump-station-session: $(PUMP_STATION_SESSION_BIN)

$(PUMP_STATION_SESSION_BIN): $(PUMP_STATION_SESSION_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PUMP_STATION_SESSION_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pump-station-session: pump-station-session
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PUMP_STATION_SESSION_BIN))

test-pump-station-session-lldb: pump-station-session
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PUMP_STATION_SESSION_BIN))"' \
		-s ../lldb/pump_station_session.lldb

.PHONY: util-type-reflection-routes test-util-type-reflection-routes test-util-type-reflection-routes-lldb

util-type-reflection-routes: $(UTIL_TYPE_REFLECTION_ROUTES_BIN)

$(UTIL_TYPE_REFLECTION_ROUTES_BIN): $(UTIL_TYPE_REFLECTION_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(UTIL_TYPE_REFLECTION_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-util-type-reflection-routes: util-type-reflection-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(UTIL_TYPE_REFLECTION_ROUTES_BIN))

test-util-type-reflection-routes-lldb: util-type-reflection-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(UTIL_TYPE_REFLECTION_ROUTES_BIN))"' \
		-s ../lldb/util_type_reflection_routes.lldb

.PHONY: util-http-routes test-util-http-routes test-util-http-routes-lldb

util-http-routes: $(UTIL_HTTP_ROUTES_BIN)

$(UTIL_HTTP_ROUTES_BIN): $(UTIL_HTTP_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(UTIL_HTTP_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-util-http-routes: util-http-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(UTIL_HTTP_ROUTES_BIN))

test-util-http-routes-lldb: util-http-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(UTIL_HTTP_ROUTES_BIN))"' \
		-s ../lldb/util_http_routes.lldb

.PHONY: dto-state-remaining-routes test-dto-state-remaining-routes test-dto-state-remaining-routes-lldb

dto-state-remaining-routes: $(DTO_STATE_REMAINING_ROUTES_BIN)

$(DTO_STATE_REMAINING_ROUTES_BIN): $(DTO_STATE_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(DTO_STATE_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-dto-state-remaining-routes: dto-state-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(DTO_STATE_REMAINING_ROUTES_BIN))

test-dto-state-remaining-routes-lldb: dto-state-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(DTO_STATE_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/dto_state_remaining_routes.lldb

.PHONY: context-copy-routes test-context-copy-routes test-context-copy-routes-lldb

context-copy-routes: $(CONTEXT_COPY_ROUTES_BIN)

$(CONTEXT_COPY_ROUTES_BIN): $(CONTEXT_COPY_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTEXT_COPY_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-context-copy-routes: context-copy-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTEXT_COPY_ROUTES_BIN))

test-context-copy-routes-lldb: context-copy-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXT_COPY_ROUTES_BIN))"' \
		-s ../lldb/context_copy_routes.lldb

.PHONY: policy-registry-routes test-policy-registry-routes test-policy-registry-routes-lldb

policy-registry-routes: $(POLICY_REGISTRY_ROUTES_BIN)

$(POLICY_REGISTRY_ROUTES_BIN): $(POLICY_REGISTRY_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(POLICY_REGISTRY_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-policy-registry-routes: policy-registry-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(POLICY_REGISTRY_ROUTES_BIN))

test-policy-registry-routes-lldb: policy-registry-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(POLICY_REGISTRY_ROUTES_BIN))"' \
		-s ../lldb/policy_registry_remaining_routes.lldb

.PHONY: mutex-lock-routes test-mutex-lock-routes test-mutex-lock-routes-lldb

mutex-lock-routes: $(MUTEX_LOCK_ROUTES_BIN)

$(MUTEX_LOCK_ROUTES_BIN): $(MUTEX_LOCK_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(MUTEX_LOCK_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-mutex-lock-routes: mutex-lock-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(MUTEX_LOCK_ROUTES_BIN))

test-mutex-lock-routes-lldb: mutex-lock-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(MUTEX_LOCK_ROUTES_BIN))"' \
		-s ../lldb/mutex_lock_routes.lldb

.PHONY: metadata-bank-memory-group test-metadata-bank-memory-group test-metadata-bank-memory-group-lldb
metadata-bank-memory-group: $(METADATA_BANK_MEMORY_GROUP_BIN)

$(METADATA_BANK_MEMORY_GROUP_BIN): $(METADATA_BANK_MEMORY_GROUP_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(METADATA_BANK_MEMORY_GROUP_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-metadata-bank-memory-group: metadata-bank-memory-group
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(METADATA_BANK_MEMORY_GROUP_BIN))

test-metadata-bank-memory-group-lldb: metadata-bank-memory-group
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(METADATA_BANK_MEMORY_GROUP_BIN))"' \
		-s ../lldb/metadata_bank_memory_group.lldb

.PHONY: trace-store-file-backed-route test-trace-store-file-backed-route test-trace-store-file-backed-route-lldb

trace-store-file-backed-route: $(TRACE_STORE_FILE_BACKED_ROUTE_BIN)

$(TRACE_STORE_FILE_BACKED_ROUTE_BIN): $(TRACE_STORE_FILE_BACKED_ROUTE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(TRACE_STORE_FILE_BACKED_ROUTE_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-store-file-backed-route: trace-store-file-backed-route
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(TRACE_STORE_FILE_BACKED_ROUTE_BIN))

test-trace-store-file-backed-route-lldb: trace-store-file-backed-route
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(TRACE_STORE_FILE_BACKED_ROUTE_BIN))"' \
		-s ../lldb/trace_store_file_backed_route.lldb

.PHONY: manifold-remaining-routes test-manifold-remaining-routes test-manifold-remaining-routes-lldb

manifold-remaining-routes: $(MANIFOLD_REMAINING_ROUTES_BIN)

$(MANIFOLD_REMAINING_ROUTES_BIN): $(MANIFOLD_REMAINING_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(MANIFOLD_REMAINING_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO))) -pthread

test-manifold-remaining-routes: manifold-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(MANIFOLD_REMAINING_ROUTES_BIN))

test-manifold-remaining-routes-lldb: manifold-remaining-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(MANIFOLD_REMAINING_ROUTES_BIN))"' \
		-s ../lldb/manifold_remaining_routes.lldb

.PHONY: pcp-executor-execute-routes test-pcp-executor-execute-routes test-pcp-executor-execute-routes-lldb

pcp-executor-execute-routes: $(PCP_EXECUTOR_EXECUTE_ROUTES_BIN)

$(PCP_EXECUTOR_EXECUTE_ROUTES_BIN): $(PCP_EXECUTOR_EXECUTE_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(PCP_EXECUTOR_EXECUTE_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pcp-executor-execute-routes: pcp-executor-execute-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(PCP_EXECUTOR_EXECUTE_ROUTES_BIN))

test-pcp-executor-execute-routes-lldb: pcp-executor-execute-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PCP_EXECUTOR_EXECUTE_ROUTES_BIN))"' \
		-s ../lldb/pcp_executor_execute_routes.lldb

.PHONY: dynamic-function-callback test-dynamic-function-callback test-dynamic-function-callback-lldb

dynamic-function-callback: $(DYNAMIC_FUNCTION_CALLBACK_BIN)

$(DYNAMIC_FUNCTION_CALLBACK_BIN): $(DYNAMIC_FUNCTION_CALLBACK_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(DYNAMIC_FUNCTION_CALLBACK_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-dynamic-function-callback: dynamic-function-callback
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(DYNAMIC_FUNCTION_CALLBACK_BIN))

test-dynamic-function-callback-lldb: dynamic-function-callback
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(DYNAMIC_FUNCTION_CALLBACK_BIN))"' \
		-s ../lldb/dynamic_function_callback.lldb

.PHONY: p2p-hosted-registry-client-tools test-p2p-hosted-registry-client-tools test-p2p-hosted-registry-client-tools-lldb container-content-routes test-container-content-routes test-container-content-routes-lldb context-remote-routes test-context-remote-routes test-context-remote-routes-lldb host-entrypoints test-host-entrypoints test-host-entrypoints-lldb
.PHONY: highbit-handle-cycle test-highbit-handle-cycle test-highbit-handle-cycle-lldb

p2p-hosted-registry-client-tools: $(P2P_HOSTED_REGISTRY_CLIENT_TOOLS_BIN)

$(P2P_HOSTED_REGISTRY_CLIENT_TOOLS_BIN): $(P2P_HOSTED_REGISTRY_CLIENT_TOOLS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(P2P_HOSTED_REGISTRY_CLIENT_TOOLS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-p2p-hosted-registry-client-tools: p2p-hosted-registry-client-tools
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(P2P_HOSTED_REGISTRY_CLIENT_TOOLS_BIN))

test-p2p-hosted-registry-client-tools-lldb: p2p-hosted-registry-client-tools
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(P2P_HOSTED_REGISTRY_CLIENT_TOOLS_BIN))"' \
		-s ../lldb/p2p_hosted_registry_client_tools.lldb

container-content-routes: $(CONTAINER_CONTENT_ROUTES_BIN)

$(CONTAINER_CONTENT_ROUTES_BIN): $(CONTAINER_CONTENT_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTAINER_CONTENT_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-container-content-routes: container-content-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTAINER_CONTENT_ROUTES_BIN))

test-container-content-routes-lldb: container-content-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTAINER_CONTENT_ROUTES_BIN))"' \
		-s ../lldb/container_content_routes.lldb

context-remote-routes: $(CONTEXT_REMOTE_ROUTES_BIN)

$(CONTEXT_REMOTE_ROUTES_BIN): $(CONTEXT_REMOTE_ROUTES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTEXT_REMOTE_ROUTES_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-context-remote-routes: context-remote-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTEXT_REMOTE_ROUTES_BIN))

test-context-remote-routes-lldb: context-remote-routes
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXT_REMOTE_ROUTES_BIN))"' \
		-s ../lldb/context_remote_routes.lldb

context-lock-isolated: $(CONTEXT_LOCK_ISOLATED_BIN)

$(CONTEXT_LOCK_ISOLATED_BIN): $(CONTEXT_LOCK_ISOLATED_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(CONTEXT_LOCK_ISOLATED_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-context-lock-isolated: context-lock-isolated
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONTEXT_LOCK_ISOLATED_BIN))

test-context-lock-isolated-lldb: context-lock-isolated
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXT_LOCK_ISOLATED_BIN))"' \
		-s ../lldb/context_lock_isolated.lldb

host-entrypoints: $(HOST_ENTRYPOINTS_BIN)

$(HOST_ENTRYPOINTS_BIN): $(HOST_ENTRYPOINTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. $(HOST_ENTRYPOINTS_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-host-entrypoints: host-entrypoints
	TPIPE_MCP_JSON='{"tools":[]}' LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 30s $(abspath $(HOST_ENTRYPOINTS_BIN)) < /dev/null

test-host-entrypoints-lldb: host-entrypoints
	TPIPE_MCP_JSON='{"tools":[]}' LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 45s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(HOST_ENTRYPOINTS_BIN))"' \
		-s ../lldb/host_entrypoints.lldb

highbit-handle-cycle: $(HIGHBIT_HANDLE_CYCLE_BIN)

$(HIGHBIT_HANDLE_CYCLE_BIN): $(HIGHBIT_HANDLE_CYCLE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -Wsign-conversion -I. -I$(dir $(TPIPE_SO)) $(HIGHBIT_HANDLE_CYCLE_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-highbit-handle-cycle: highbit-handle-cycle
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(HIGHBIT_HANDLE_CYCLE_BIN))

test-highbit-handle-cycle-lldb: highbit-handle-cycle
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(HIGHBIT_HANDLE_CYCLE_BIN))"' \
		-s ../lldb/highbit_handle_cycle.lldb

.PHONY: connector-feature-selection test-connector-feature-selection test-connector-feature-selection-lldb
connector-feature-selection: $(CONNECTOR_FEATURE_BIN)

$(CONNECTOR_FEATURE_BIN): $(CONNECTOR_FEATURE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -Wsign-conversion -I. -I$(dir $(TPIPE_SO)) $(CONNECTOR_FEATURE_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-connector-feature-selection: connector-feature-selection
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH $(abspath $(CONNECTOR_FEATURE_BIN))

test-connector-feature-selection-lldb: connector-feature-selection
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONNECTOR_FEATURE_BIN))"' \
		-s ../lldb/connector_feature_selection.lldb

.PHONY: local-context-persistence test-local-context-persistence test-local-context-persistence-lldb
local-context-persistence: $(LOCAL_CONTEXT_PERSISTENCE_BIN)

$(LOCAL_CONTEXT_PERSISTENCE_BIN): $(LOCAL_CONTEXT_PERSISTENCE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(LOCAL_CONTEXT_PERSISTENCE_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-local-context-persistence: local-context-persistence
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(LOCAL_CONTEXT_PERSISTENCE_BIN))

test-local-context-persistence-lldb: local-context-persistence
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(LOCAL_CONTEXT_PERSISTENCE_BIN))"' \
		-s ../lldb/local_context_persistence.lldb

.PHONY: context-persistence-backend test-context-persistence-backend test-context-persistence-backend-lldb
context-persistence-backend: $(CONTEXT_PERSISTENCE_BACKEND_BIN)

$(CONTEXT_PERSISTENCE_BACKEND_BIN): $(CONTEXT_PERSISTENCE_BACKEND_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(CONTEXT_PERSISTENCE_BACKEND_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-context-persistence-backend: context-persistence-backend
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(CONTEXT_PERSISTENCE_BACKEND_BIN))

test-context-persistence-backend-lldb: context-persistence-backend
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXT_PERSISTENCE_BACKEND_BIN))"' \
		-s ../lldb/context_persistence_backend.lldb

.PHONY: codex-defaults test-codex-defaults test-codex-defaults-lldb
codex-defaults: $(CODEX_DEFAULTS_BIN)

$(CODEX_DEFAULTS_BIN): $(CODEX_DEFAULTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(CODEX_DEFAULTS_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-codex-defaults: codex-defaults
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(CODEX_DEFAULTS_BIN))

test-codex-defaults-lldb: codex-defaults
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CODEX_DEFAULTS_BIN))"' \
		-s ../lldb/codex_defaults.lldb

.PHONY: codex-auth-manager test-codex-auth-manager test-codex-auth-manager-lldb
codex-auth-manager: $(CODEX_AUTH_MANAGER_BIN)

$(CODEX_AUTH_MANAGER_BIN): $(CODEX_AUTH_MANAGER_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(CODEX_AUTH_MANAGER_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-codex-auth-manager: codex-auth-manager
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(CODEX_AUTH_MANAGER_BIN))

test-codex-auth-manager-lldb: codex-auth-manager
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CODEX_AUTH_MANAGER_BIN))"' \
		-s ../lldb/codex_auth_manager.lldb

.PHONY: codex-model-catalog test-codex-model-catalog test-codex-model-catalog-lldb
codex-model-catalog: $(CODEX_MODEL_CATALOG_BIN)

$(CODEX_MODEL_CATALOG_BIN): $(CODEX_MODEL_CATALOG_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -pthread -I. -I$(dir $(TPIPE_SO)) $(CODEX_MODEL_CATALOG_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-codex-model-catalog: codex-model-catalog
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(CODEX_MODEL_CATALOG_BIN))

test-codex-model-catalog-lldb: codex-model-catalog
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CODEX_MODEL_CATALOG_BIN))"' \
		-s ../lldb/codex_model_catalog.lldb

.PHONY: agentcore-memory-codec test-agentcore-memory-codec test-agentcore-memory-codec-lldb
agentcore-memory-codec: $(AGENTCORE_MEMORY_CODEC_BIN)

$(AGENTCORE_MEMORY_CODEC_BIN): $(AGENTCORE_MEMORY_CODEC_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_MEMORY_CODEC_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-memory-codec: agentcore-memory-codec
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_MEMORY_CODEC_BIN))

test-agentcore-memory-codec-lldb: agentcore-memory-codec
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_MEMORY_CODEC_BIN))"' \
		-s ../lldb/agentcore_memory_codec.lldb

.PHONY: agentcore-clients test-agentcore-clients test-agentcore-clients-lldb
agentcore-clients: $(AGENTCORE_CLIENTS_BIN)

$(AGENTCORE_CLIENTS_BIN): $(AGENTCORE_CLIENTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_CLIENTS_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-clients: agentcore-clients
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_CLIENTS_BIN))

test-agentcore-clients-lldb: agentcore-clients
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_CLIENTS_BIN))"' \
		-s ../lldb/agentcore_clients.lldb

.PHONY: agentcore-runtime-codec test-agentcore-runtime-codec test-agentcore-runtime-codec-lldb
agentcore-runtime-codec: $(AGENTCORE_RUNTIME_CODEC_BIN)

$(AGENTCORE_RUNTIME_CODEC_BIN): $(AGENTCORE_RUNTIME_CODEC_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_RUNTIME_CODEC_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-runtime-codec: agentcore-runtime-codec
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_RUNTIME_CODEC_BIN))

test-agentcore-runtime-codec-lldb: agentcore-runtime-codec
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_RUNTIME_CODEC_BIN))"' \
		-s ../lldb/agentcore_runtime_codec.lldb

.PHONY: agentcore-agui-codec test-agentcore-agui-codec test-agentcore-agui-codec-lldb
agentcore-agui-codec: $(AGENTCORE_AGUI_CODEC_BIN)

$(AGENTCORE_AGUI_CODEC_BIN): $(AGENTCORE_AGUI_CODEC_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_AGUI_CODEC_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-agui-codec: agentcore-agui-codec
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_AGUI_CODEC_BIN))

test-agentcore-agui-codec-lldb: agentcore-agui-codec
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_AGUI_CODEC_BIN))"' \
		-s ../lldb/agentcore_agui_codec.lldb

.PHONY: agentcore-policy-observability test-agentcore-policy-observability test-agentcore-policy-observability-lldb
agentcore-policy-observability: $(AGENTCORE_POLICY_OBS_BIN)

$(AGENTCORE_POLICY_OBS_BIN): $(AGENTCORE_POLICY_OBS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_POLICY_OBS_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-policy-observability: agentcore-policy-observability
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_POLICY_OBS_BIN))

test-agentcore-policy-observability-lldb: agentcore-policy-observability
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_POLICY_OBS_BIN))"' \
		-s ../lldb/agentcore_policy_observability.lldb

.PHONY: agentcore-eval-trace test-agentcore-eval-trace test-agentcore-eval-trace-lldb
agentcore-eval-trace: $(AGENTCORE_EVAL_TRACE_BIN)

$(AGENTCORE_EVAL_TRACE_BIN): $(AGENTCORE_EVAL_TRACE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_EVAL_TRACE_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-eval-trace: agentcore-eval-trace
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_EVAL_TRACE_BIN))

test-agentcore-eval-trace-lldb: agentcore-eval-trace
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_EVAL_TRACE_BIN))"' \
		-s ../lldb/agentcore_eval_trace.lldb

.PHONY: agentcore-sigv4 test-agentcore-sigv4 test-agentcore-sigv4-lldb
agentcore-sigv4: $(AGENTCORE_SIGV4_BIN)

$(AGENTCORE_SIGV4_BIN): $(AGENTCORE_SIGV4_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_SIGV4_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-sigv4: agentcore-sigv4
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_SIGV4_BIN))

test-agentcore-sigv4-lldb: agentcore-sigv4
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_SIGV4_BIN))"' \
		-s ../lldb/agentcore_gateway_sigv4.lldb

.PHONY: agentcore-gwconfig test-agentcore-gwconfig test-agentcore-gwconfig-lldb
agentcore-gwconfig: $(AGENTCORE_GWCONFIG_BIN)

$(AGENTCORE_GWCONFIG_BIN): $(AGENTCORE_GWCONFIG_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_GWCONFIG_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-gwconfig: agentcore-gwconfig
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_GWCONFIG_BIN))

test-agentcore-gwconfig-lldb: agentcore-gwconfig
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_GWCONFIG_BIN))"' \
		-s ../lldb/agentcore_gateway_config.lldb

.PHONY: agentcore-identity test-agentcore-identity test-agentcore-identity-lldb
agentcore-identity: $(AGENTCORE_IDENTITY_BIN)

$(AGENTCORE_IDENTITY_BIN): $(AGENTCORE_IDENTITY_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_IDENTITY_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-identity: agentcore-identity
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_IDENTITY_BIN))

test-agentcore-identity-lldb: agentcore-identity
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_IDENTITY_BIN))"' \
		-s ../lldb/agentcore_identity.lldb

.PHONY: agentcore-shell test-agentcore-shell test-agentcore-shell-lldb
agentcore-shell: $(AGENTCORE_SHELL_BIN)

$(AGENTCORE_SHELL_BIN): $(AGENTCORE_SHELL_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_SHELL_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-shell: agentcore-shell
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_SHELL_BIN))

test-agentcore-shell-lldb: agentcore-shell
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_SHELL_BIN))"' \
		-s ../lldb/agentcore_shell_codec.lldb

.PHONY: agentcore-payment test-agentcore-payment test-agentcore-payment-lldb
agentcore-payment: $(AGENTCORE_PAYMENT_BIN)

$(AGENTCORE_PAYMENT_BIN): $(AGENTCORE_PAYMENT_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_PAYMENT_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-payment: agentcore-payment
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_PAYMENT_BIN))

test-agentcore-payment-lldb: agentcore-payment
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_PAYMENT_BIN))"' \
		-s ../lldb/agentcore_payment_parser.lldb

.PHONY: agentcore-policy-toolsession test-agentcore-policy-toolsession test-agentcore-policy-toolsession-lldb
agentcore-policy-toolsession: $(AGENTCORE_POLICY_TOOLSESS_BIN)

$(AGENTCORE_POLICY_TOOLSESS_BIN): $(AGENTCORE_POLICY_TOOLSESS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_POLICY_TOOLSESS_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-policy-toolsession: agentcore-policy-toolsession
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_POLICY_TOOLSESS_BIN))

test-agentcore-policy-toolsession-lldb: agentcore-policy-toolsession
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_POLICY_TOOLSESS_BIN))"' \
		-s ../lldb/agentcore_policy_toolsession.lldb

.PHONY: agentcore-runtime-value test-agentcore-runtime-value test-agentcore-runtime-value-lldb
agentcore-runtime-value: $(AGENTCORE_RUNTIME_VALUE_BIN)

$(AGENTCORE_RUNTIME_VALUE_BIN): $(AGENTCORE_RUNTIME_VALUE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_RUNTIME_VALUE_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-runtime-value: agentcore-runtime-value
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_RUNTIME_VALUE_BIN))

test-agentcore-runtime-value-lldb: agentcore-runtime-value
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_RUNTIME_VALUE_BIN))"' \
		-s ../lldb/agentcore_runtime_value.lldb

.PHONY: agentcore-config-values test-agentcore-config-values test-agentcore-config-values-lldb
agentcore-config-values: $(AGENTCORE_CONFIG_VALUES_BIN)

$(AGENTCORE_CONFIG_VALUES_BIN): $(AGENTCORE_CONFIG_VALUES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_CONFIG_VALUES_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-config-values: agentcore-config-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_CONFIG_VALUES_BIN))

test-agentcore-config-values-lldb: agentcore-config-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_CONFIG_VALUES_BIN))"' \
		-s ../lldb/agentcore_config_values.lldb

.PHONY: agentcore-eval-memory-values test-agentcore-eval-memory-values test-agentcore-eval-memory-values-lldb
agentcore-eval-memory-values: $(AGENTCORE_EVAL_MEMORY_VALUES_BIN)

$(AGENTCORE_EVAL_MEMORY_VALUES_BIN): $(AGENTCORE_EVAL_MEMORY_VALUES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_EVAL_MEMORY_VALUES_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-eval-memory-values: agentcore-eval-memory-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_EVAL_MEMORY_VALUES_BIN))

test-agentcore-eval-memory-values-lldb: agentcore-eval-memory-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_EVAL_MEMORY_VALUES_BIN))"' \
		-s ../lldb/agentcore_eval_memory_values.lldb

.PHONY: agentcore-registry-batch-get test-agentcore-registry-batch-get test-agentcore-registry-batch-get-lldb
agentcore-registry-batch-get: $(AGENTCORE_REGISTRY_BATCH_GET_BIN)

$(AGENTCORE_REGISTRY_BATCH_GET_BIN): $(AGENTCORE_REGISTRY_BATCH_GET_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_REGISTRY_BATCH_GET_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-registry-batch-get: agentcore-registry-batch-get
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_REGISTRY_BATCH_GET_BIN))

test-agentcore-registry-batch-get-lldb: agentcore-registry-batch-get
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_REGISTRY_BATCH_GET_BIN))"' \
		-s ../lldb/agentcore_registry_batch_get.lldb

.PHONY: agentcore-dataset-result test-agentcore-dataset-result test-agentcore-dataset-result-lldb
agentcore-dataset-result: $(AGENTCORE_DATASET_RESULT_BIN)

$(AGENTCORE_DATASET_RESULT_BIN): $(AGENTCORE_DATASET_RESULT_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_DATASET_RESULT_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-dataset-result: agentcore-dataset-result
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_DATASET_RESULT_BIN))

test-agentcore-dataset-result-lldb: agentcore-dataset-result
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_DATASET_RESULT_BIN))"' \
		-s ../lldb/agentcore_dataset_result.lldb

.PHONY: agentcore-eval-insights test-agentcore-eval-insights test-agentcore-eval-insights-lldb
agentcore-eval-insights: $(AGENTCORE_EVAL_INSIGHTS_BIN)

$(AGENTCORE_EVAL_INSIGHTS_BIN): $(AGENTCORE_EVAL_INSIGHTS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_EVAL_INSIGHTS_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-eval-insights: agentcore-eval-insights
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_EVAL_INSIGHTS_BIN))

test-agentcore-eval-insights-lldb: agentcore-eval-insights
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_EVAL_INSIGHTS_BIN))"' \
		-s ../lldb/agentcore_eval_insights.lldb

.PHONY: agentcore-memory-exception test-agentcore-memory-exception test-agentcore-memory-exception-lldb
agentcore-memory-exception: $(AGENTCORE_MEMORY_EXCEPTION_BIN)

$(AGENTCORE_MEMORY_EXCEPTION_BIN): $(AGENTCORE_MEMORY_EXCEPTION_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(AGENTCORE_MEMORY_EXCEPTION_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-agentcore-memory-exception: agentcore-memory-exception
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(AGENTCORE_MEMORY_EXCEPTION_BIN))

test-agentcore-memory-exception-lldb: agentcore-memory-exception
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(AGENTCORE_MEMORY_EXCEPTION_BIN))"' \
		-s ../lldb/agentcore_memory_exception.lldb

.PHONY: p2p-hosted-registry-store test-p2p-hosted-registry-store test-p2p-hosted-registry-store-lldb
p2p-hosted-registry-store: $(P2P_HOSTED_REGISTRY_STORE_BIN)

$(P2P_HOSTED_REGISTRY_STORE_BIN): $(P2P_HOSTED_REGISTRY_STORE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(P2P_HOSTED_REGISTRY_STORE_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-p2p-hosted-registry-store: p2p-hosted-registry-store
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(P2P_HOSTED_REGISTRY_STORE_BIN))

test-p2p-hosted-registry-store-lldb: p2p-hosted-registry-store
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(P2P_HOSTED_REGISTRY_STORE_BIN))"' \
		-s ../lldb/p2p_hosted_registry_store.lldb

.PHONY: trace-auto-exporter test-trace-auto-exporter test-trace-auto-exporter-lldb
trace-auto-exporter: $(TRACE_AUTO_EXPORTER_BIN)

$(TRACE_AUTO_EXPORTER_BIN): $(TRACE_AUTO_EXPORTER_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(TRACE_AUTO_EXPORTER_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-auto-exporter: trace-auto-exporter
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(TRACE_AUTO_EXPORTER_BIN))

test-trace-auto-exporter-lldb: trace-auto-exporter
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(TRACE_AUTO_EXPORTER_BIN))"' \
		-s ../lldb/trace_auto_exporter.lldb

.PHONY: codex-values test-codex-values test-codex-values-lldb
codex-values: $(CODEX_VALUES_BIN)

$(CODEX_VALUES_BIN): $(CODEX_VALUES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(CODEX_VALUES_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-codex-values: codex-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(CODEX_VALUES_BIN))

test-codex-values-lldb: codex-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CODEX_VALUES_BIN))"' \
		-s ../lldb/codex_values.lldb

.PHONY: defaults-reasoning-enums test-defaults-reasoning-enums test-defaults-reasoning-enums-lldb
defaults-reasoning-enums: $(DEFAULTS_REASONING_ENUMS_BIN)

$(DEFAULTS_REASONING_ENUMS_BIN): $(DEFAULTS_REASONING_ENUMS_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(DEFAULTS_REASONING_ENUMS_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-defaults-reasoning-enums: defaults-reasoning-enums
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(DEFAULTS_REASONING_ENUMS_BIN))

test-defaults-reasoning-enums-lldb: defaults-reasoning-enums
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(DEFAULTS_REASONING_ENUMS_BIN))"' \
		-s ../lldb/defaults_reasoning_enums.lldb

.PHONY: mcp-server-values test-mcp-server-values test-mcp-server-values-lldb
mcp-server-values: $(MCP_SERVER_VALUES_BIN)

$(MCP_SERVER_VALUES_BIN): $(MCP_SERVER_VALUES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(MCP_SERVER_VALUES_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-mcp-server-values: mcp-server-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(MCP_SERVER_VALUES_BIN))

test-mcp-server-values-lldb: mcp-server-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(MCP_SERVER_VALUES_BIN))"' \
		-s ../lldb/mcp_server_values.lldb

.PHONY: generic-openai-baseurl-policy test-generic-openai-baseurl-policy test-generic-openai-baseurl-policy-lldb
generic-openai-baseurl-policy: $(GENERIC_OPENAI_BASEURL_POLICY_BIN)

$(GENERIC_OPENAI_BASEURL_POLICY_BIN): $(GENERIC_OPENAI_BASEURL_POLICY_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(GENERIC_OPENAI_BASEURL_POLICY_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-generic-openai-baseurl-policy: generic-openai-baseurl-policy
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(GENERIC_OPENAI_BASEURL_POLICY_BIN))

test-generic-openai-baseurl-policy-lldb: generic-openai-baseurl-policy
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(GENERIC_OPENAI_BASEURL_POLICY_BIN))"' \
		-s ../lldb/generic_openai_baseurl_policy.lldb

.PHONY: trace-debug-values test-trace-debug-values test-trace-debug-values-lldb
trace-debug-values: $(TRACE_DEBUG_VALUES_BIN)

$(TRACE_DEBUG_VALUES_BIN): $(TRACE_DEBUG_VALUES_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(TRACE_DEBUG_VALUES_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-debug-values: trace-debug-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(TRACE_DEBUG_VALUES_BIN))

test-trace-debug-values-lldb: trace-debug-values
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(TRACE_DEBUG_VALUES_BIN))"' \
		-s ../lldb/trace_debug_values.lldb

.PHONY: pipe-tracer-merge-export test-pipe-tracer-merge-export test-pipe-tracer-merge-export-lldb
pipe-tracer-merge-export: $(PIPE_TRACER_MERGE_EXPORT_BIN)

$(PIPE_TRACER_MERGE_EXPORT_BIN): $(PIPE_TRACER_MERGE_EXPORT_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(PIPE_TRACER_MERGE_EXPORT_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pipe-tracer-merge-export: pipe-tracer-merge-export
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(PIPE_TRACER_MERGE_EXPORT_BIN))

test-pipe-tracer-merge-export-lldb: pipe-tracer-merge-export
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 300s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PIPE_TRACER_MERGE_EXPORT_BIN))"' \
		-s ../lldb/pipe_tracer_merge_export.lldb

.PHONY: contextbank-error-diagnostic test-contextbank-error-diagnostic test-contextbank-error-diagnostic-lldb
contextbank-error-diagnostic: $(CONTEXTBANK_ERROR_DIAGNOSTIC_BIN)

$(CONTEXTBANK_ERROR_DIAGNOSTIC_BIN): $(CONTEXTBANK_ERROR_DIAGNOSTIC_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(CONTEXTBANK_ERROR_DIAGNOSTIC_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-contextbank-error-diagnostic: contextbank-error-diagnostic
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(CONTEXTBANK_ERROR_DIAGNOSTIC_BIN))

test-contextbank-error-diagnostic-lldb: contextbank-error-diagnostic
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CONTEXTBANK_ERROR_DIAGNOSTIC_BIN))"' \
		-s ../lldb/contextbank_error_diagnostic.lldb

.PHONY: trace-registry-store-lazy test-trace-registry-store-lazy test-trace-registry-store-lazy-lldb
trace-registry-store-lazy: $(TRACE_REGISTRY_STORE_LAZY_BIN)

$(TRACE_REGISTRY_STORE_LAZY_BIN): $(TRACE_REGISTRY_STORE_LAZY_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(TRACE_REGISTRY_STORE_LAZY_SRC) -o $@ -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-trace-registry-store-lazy: trace-registry-store-lazy
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(TRACE_REGISTRY_STORE_LAZY_BIN))

test-trace-registry-store-lazy-lldb: trace-registry-store-lazy
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(TRACE_REGISTRY_STORE_LAZY_BIN))"' \
		-s ../lldb/trace_registry_store_lazy.lldb

.PHONY: symbol-manifest-parity test-symbol-manifest-parity test-symbol-manifest-parity-lldb
symbol-manifest-parity: $(SYMBOL_MANIFEST_PARITY_BIN)

$(SYMBOL_MANIFEST_PARITY_BIN): $(SYMBOL_MANIFEST_PARITY_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(SYMBOL_MANIFEST_PARITY_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		$(SYMBOL_MANIFEST_PARITY_LIBS) -Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-symbol-manifest-parity: symbol-manifest-parity
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(SYMBOL_MANIFEST_PARITY_BIN))

test-symbol-manifest-parity-lldb: symbol-manifest-parity
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 180s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(SYMBOL_MANIFEST_PARITY_BIN))"' \
		-s ../lldb/symbol_manifest_parity.lldb

.PHONY: sweep-gap-closure test-sweep-gap-closure test-sweep-gap-closure-lldb
sweep-gap-closure: $(SWEEP_GAP_CLOSURE_BIN)

$(SWEEP_GAP_CLOSURE_BIN): $(SWEEP_GAP_CLOSURE_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(SWEEP_GAP_CLOSURE_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-sweep-gap-closure: sweep-gap-closure
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(SWEEP_GAP_CLOSURE_BIN))

test-sweep-gap-closure-lldb: sweep-gap-closure
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 600s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(SWEEP_GAP_CLOSURE_BIN))"' \
		-s ../lldb/sweep_gap_closure.lldb

.PHONY: core-main-catchup-slice-a test-core-main-catchup-slice-a test-core-main-catchup-slice-a-lldb
core-main-catchup-slice-a: $(CORE_MAIN_CATCHUP_SLICE_A_BIN)

$(CORE_MAIN_CATCHUP_SLICE_A_BIN): $(CORE_MAIN_CATCHUP_SLICE_A_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(CORE_MAIN_CATCHUP_SLICE_A_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-core-main-catchup-slice-a: core-main-catchup-slice-a
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(CORE_MAIN_CATCHUP_SLICE_A_BIN))

test-core-main-catchup-slice-a-lldb: core-main-catchup-slice-a
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 600s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(CORE_MAIN_CATCHUP_SLICE_A_BIN))"' \
		-s ../lldb/core_main_catchup_slice_a.lldb

.PHONY: pumpstation-main-catchup-slice-b test-pumpstation-main-catchup-slice-b test-pumpstation-main-catchup-slice-b-lldb
pumpstation-main-catchup-slice-b: $(PUMPSTATION_MAIN_CATCHUP_SLICE_B_BIN)

$(PUMPSTATION_MAIN_CATCHUP_SLICE_B_BIN): $(PUMPSTATION_MAIN_CATCHUP_SLICE_B_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(PUMPSTATION_MAIN_CATCHUP_SLICE_B_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-pumpstation-main-catchup-slice-b: pumpstation-main-catchup-slice-b
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(PUMPSTATION_MAIN_CATCHUP_SLICE_B_BIN))

test-pumpstation-main-catchup-slice-b-lldb: pumpstation-main-catchup-slice-b
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 600s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PUMPSTATION_MAIN_CATCHUP_SLICE_B_BIN))"' \
		-s ../lldb/pumpstation_main_catchup_slice_b.lldb

.PHONY: provider-main-catchup-slice-c test-provider-main-catchup-slice-c test-provider-main-catchup-slice-c-lldb
provider-main-catchup-slice-c: $(PROVIDER_MAIN_CATCHUP_SLICE_C_BIN)

$(PROVIDER_MAIN_CATCHUP_SLICE_C_BIN): $(PROVIDER_MAIN_CATCHUP_SLICE_C_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(PROVIDER_MAIN_CATCHUP_SLICE_C_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-provider-main-catchup-slice-c: provider-main-catchup-slice-c
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(PROVIDER_MAIN_CATCHUP_SLICE_C_BIN))

test-provider-main-catchup-slice-c-lldb: provider-main-catchup-slice-c
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 600s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(PROVIDER_MAIN_CATCHUP_SLICE_C_BIN))"' \
		-s ../lldb/provider_main_catchup_slice_c.lldb

.PHONY: main-catchup-slice-e test-main-catchup-slice-e test-main-catchup-slice-e-lldb
main-catchup-slice-e: $(MAIN_CATCHUP_SLICE_E_BIN)

$(MAIN_CATCHUP_SLICE_E_BIN): $(MAIN_CATCHUP_SLICE_E_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(MAIN_CATCHUP_SLICE_E_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-main-catchup-slice-e: main-catchup-slice-e
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(MAIN_CATCHUP_SLICE_E_BIN))

test-main-catchup-slice-e-lldb: main-catchup-slice-e
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 600s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(MAIN_CATCHUP_SLICE_E_BIN))"' \
		-s ../lldb/main_catchup_slice_e.lldb

.PHONY: abi-drift-catchup test-abi-drift-catchup test-abi-drift-catchup-lldb
abi-drift-catchup: $(ABI_DRIFT_CATCHUP_BIN)

$(ABI_DRIFT_CATCHUP_BIN): $(ABI_DRIFT_CATCHUP_SRC) $(HDR) $(TPIPE_SO)
	mkdir -p $(dir $@)
	$(CC) $(CFLAGS) -Werror -I. -I$(dir $(TPIPE_SO)) $(ABI_DRIFT_CATCHUP_SRC) -o $@ $(TPIPE_SO) $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test-abi-drift-catchup: abi-drift-catchup
	cd ../../.. && LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 120s $(abspath $(ABI_DRIFT_CATCHUP_BIN))

test-abi-drift-catchup-lldb: abi-drift-catchup
	cd ../../.. && LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH timeout 600s lldb --no-lldbinit --batch \
		-o 'platform select host' -o 'file "$(abspath $(ABI_DRIFT_CATCHUP_BIN))"' \
		-s $(abspath ../lldb/abi_drift_catchup.lldb)

clean:
	rm -f $(BIN) $(FEATURE_BIN) $(P2P_FEATURE_BIN) $(REFLECTION_PREFIX_BIN) $(AGENT_DESCRIPTOR_BIN) $(BEDROCK_CONFIG_BIN) $(CONTENT_VARIANTS_BIN) $(DEEPCOPY_ROOT_BIN) $(CONTENT_DEEPCOPY_BIN) $(OLLAMA_SERVE_BIN) $(OLLAMA_TYPICALP_BIN) $(OLLAMA_ENDPOINTS_BIN) $(OLLAMA_UTILITIES_BIN) $(OLLAMA_UTILITIES_CUSTOM_DEALLOC_BIN) $(OPENROUTER_CONFIG_EXTENDED_BIN) $(PCP_EXECUTION_CONTEXTS_BIN) $(MCP_JSON_SURFACE_BIN) $(MCP_REMAINING_ROUTES_BIN) $(TRACE_PROVIDER_CONFIGS_BIN) $(CODEX_DEFAULTS_BIN) $(TRACE_SINK_CALLBACK_BIN) $(STDIO_BUFFER_ROUTES_BIN) $(CONTENT_ACTIONS_BIN) $(TRACE_AUTH_CORS_BIN) $(PIPE_FIELD_STRINGS_BIN) $(OUTPUT_BUFFER_STAGING_BIN) $(JUNCTION_WORKFLOW_JSON_BIN) $(TRACE_TYPED_CONFIG_BIN) $(THROWABLE_CALLBACK_BIN) $(P2P_PIPELINE_BIN) $(P2P_INTERFACE_OBJECT_BIN) $(DECLARED_HANDLE_CALLBACK_STRICT_BIN) $(TRACE_STORE_FILE_BACKED_ROUTE_BIN) $(MANIFOLD_REMAINING_ROUTES_BIN) $(PCP_EXECUTOR_EXECUTE_ROUTES_BIN) $(P2P_HOSTED_REGISTRY_CLIENT_TOOLS_BIN) $(CONTAINER_CONTENT_ROUTES_BIN) $(CONTEXT_REMOTE_ROUTES_BIN) $(HOST_ENTRYPOINTS_BIN) $(CONTEXT_LOCK_ISOLATED_BIN) $(HIGHBIT_HANDLE_CYCLE_BIN) $(CONTEXT_ACCESS_BIN) $(LOCAL_CONTEXT_PERSISTENCE_BIN) $(CONTEXT_PERSISTENCE_BACKEND_BIN)
	rm -f $(CODEX_AUTH_MANAGER_BIN)
	rm -f $(MCP_CLIENT_ROLES_BIN)
	rm -f $(CODEX_MODEL_CATALOG_BIN)
	rm -f $(AGENTCORE_MEMORY_CODEC_BIN)
	rm -f $(AGENTCORE_CLIENTS_BIN)
	rm -f $(AGENTCORE_AGUI_CODEC_BIN)
	rm -f $(AGENTCORE_POLICY_OBS_BIN)
	rm -f $(AGENTCORE_EVAL_TRACE_BIN)
	rm -f $(AGENTCORE_SIGV4_BIN)
	rm -f $(AGENTCORE_GWCONFIG_BIN)
	rm -f $(AGENTCORE_IDENTITY_BIN)
	rm -f $(AGENTCORE_SHELL_BIN)
	rm -f $(AGENTCORE_PAYMENT_BIN)
	rm -f $(AGENTCORE_POLICY_TOOLSESS_BIN)
	rm -f $(AGENTCORE_RUNTIME_VALUE_BIN)
	rm -f $(AGENTCORE_CONFIG_VALUES_BIN)
	rm -f $(AGENTCORE_EVAL_MEMORY_VALUES_BIN)
	rm -f $(AGENTCORE_REGISTRY_BATCH_GET_BIN)
	rm -f $(AGENTCORE_DATASET_RESULT_BIN)
	rm -f $(AGENTCORE_EVAL_INSIGHTS_BIN)
	rm -f $(AGENTCORE_MEMORY_EXCEPTION_BIN)
	rm -f $(PIPE_BUILDER_ROUTES_BIN)
	rm -f $(CODEX_VALUES_BIN)
	rm -f $(MCP_SERVER_VALUES_BIN)
	rm -f $(GENERIC_OPENAI_BASEURL_POLICY_BIN)
	rm -f $(TRACE_DEBUG_VALUES_BIN)
	rm -f $(PIPE_TRACER_MERGE_EXPORT_BIN)
	rm -f $(P2P_HOSTED_REGISTRY_STORE_BIN)
	rm -f $(TRACE_AUTO_EXPORTER_BIN)
	rm -f $(DEFAULTS_REASONING_ENUMS_BIN)
	rm -f $(CONNECTOR_FEATURE_BIN)
	rm -f $(LOCAL_CONTEXT_PERSISTENCE_BIN)
	rm -f $(METADATA_BANK_MEMORY_GROUP_BIN)
	rm -f $(CONTEXTBANK_ERROR_DIAGNOSTIC_BIN)
	rm -f $(TRACE_REGISTRY_STORE_LAZY_BIN)
	rm -f $(SYMBOL_MANIFEST_PARITY_BIN)
	rm -f $(SWEEP_GAP_CLOSURE_BIN)
	rm -f $(ABI_DRIFT_CATCHUP_BIN)
