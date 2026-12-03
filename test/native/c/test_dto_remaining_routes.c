#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int checks = 0;
static int failures = 0;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

typedef int (*set_route)(graal_isolatethread_t*, tpipe_handle_t, const char*);
typedef int (*get_route)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static void round_trip(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    set_route setter,
    get_route getter,
    const char* value,
    const char* description) {
    char output[4096] = {0};
    int output_size = (int)sizeof(output);
    int set_status = setter(thread, handle, value);
    int get_status = getter(thread, handle, output, &output_size);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK && strcmp(output, value) == 0,
          description);
}

static void round_trip_contains(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    set_route setter,
    get_route getter,
    const char* value,
    const char* expected_fragment,
    const char* description) {
    char output[4096] = {0};
    int output_size = (int)sizeof(output);
    int set_status = setter(thread, handle, value);
    int get_status = getter(thread, handle, output, &output_size);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK &&
              strstr(output, expected_fragment) != NULL,
          description);
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) return 0;
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) return 0;
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t session = TPipe_DistributionGridSessionRecord_create(thread);
    check(session != 0, "create DistributionGrid session record");
    if (session != 0) {
        round_trip(thread, session, TPipe_DistributionGridSessionRecord_setRequesterNodeId,
                   TPipe_DistributionGridSessionRecord_getRequesterNodeId,
                   "\"requester-node\"", "session requester node");
        round_trip(thread, session, TPipe_DistributionGridSessionRecord_setResponderNodeId,
                   TPipe_DistributionGridSessionRecord_getResponderNodeId,
                   "\"responder-node\"", "session responder node");
        round_trip(thread, session, TPipe_DistributionGridSessionRecord_setRegistryId,
                   TPipe_DistributionGridSessionRecord_getRegistryId,
                   "\"registry-id\"", "session registry id");
        round_trip(thread, session, TPipe_DistributionGridSessionRecord_setExpiresAtEpochMillis,
                   TPipe_DistributionGridSessionRecord_getExpiresAtEpochMillis,
                   "1700000000000", "session expiry timestamp");
        round_trip(thread, session, TPipe_DistributionGridSessionRecord_setInvalidationReason,
                   TPipe_DistributionGridSessionRecord_getInvalidationReason,
                   "\"revoked-by-test\"", "session invalidation reason");
        tpipe_handle_t protocol = TPipe_DistributionGridSessionRecord_getNegotiatedProtocolVersionHandle(
            thread, session);
        tpipe_handle_t policy = TPipe_DistributionGridSessionRecord_getNegotiatedPolicyHandle(
            thread, session);
        check(protocol != 0 && policy != 0, "session nested policy handles remain available");
        check(TPipe_DistributionGridSessionRecord_setNegotiatedProtocolVersionHandle(
                  thread, session, protocol) == TPIPE_OK &&
                  TPipe_DistributionGridSessionRecord_getNegotiatedProtocolVersionHandle(
                      thread, session) == protocol,
              "session protocol handle round-trip");
        check(TPipe_DistributionGridSessionRecord_setNegotiatedPolicyHandle(
                  thread, session, policy) == TPIPE_OK &&
                  TPipe_DistributionGridSessionRecord_getNegotiatedPolicyHandle(
                      thread, session) == policy,
              "session policy handle round-trip");
    }

    tpipe_handle_t lease = TPipe_DistributionGridRegistrationLease_create(thread);
    check(lease != 0, "create DistributionGrid registration lease");
    if (lease != 0) {
        round_trip(thread, lease, TPipe_DistributionGridRegistrationLease_setNodeId,
                   TPipe_DistributionGridRegistrationLease_getNodeId,
                   "\"node-lease\"", "lease node id");
        round_trip(thread, lease, TPipe_DistributionGridRegistrationLease_setRegistryId,
                   TPipe_DistributionGridRegistrationLease_getRegistryId,
                   "\"registry-lease\"", "lease registry id");
        round_trip(thread, lease, TPipe_DistributionGridRegistrationLease_setExpiresAtEpochMillis,
                   TPipe_DistributionGridRegistrationLease_getExpiresAtEpochMillis,
                   "1700000001000", "lease expiry timestamp");
    }

    tpipe_handle_t metadata = TPipe_DistributionGridRegistryMetadata_create(thread);
    check(metadata != 0, "create DistributionGrid registry metadata");
    if (metadata != 0) {
        round_trip(thread, metadata, TPipe_DistributionGridRegistryMetadata_setTrustDomainId,
                   TPipe_DistributionGridRegistryMetadata_getTrustDomainId,
                   "\"trust-domain\"", "registry metadata trust domain");
        round_trip(thread, metadata, TPipe_DistributionGridRegistryMetadata_setBootstrapTrusted,
                   TPipe_DistributionGridRegistryMetadata_getBootstrapTrusted,
                   "true", "registry metadata bootstrap trust");
        round_trip(thread, metadata, TPipe_DistributionGridRegistryMetadata_setLeaseRequired,
                   TPipe_DistributionGridRegistryMetadata_getLeaseRequired,
                   "true", "registry metadata lease requirement");
        round_trip(thread, metadata, TPipe_DistributionGridRegistryMetadata_setDefaultLeaseSeconds,
                   TPipe_DistributionGridRegistryMetadata_getDefaultLeaseSeconds,
                   "900", "registry metadata default lease");
    }

    tpipe_handle_t node_metadata = TPipe_DistributionGridNodeMetadata_create(thread);
    check(node_metadata != 0, "create DistributionGrid node metadata");
    if (node_metadata != 0) {
        round_trip(thread, node_metadata, TPipe_DistributionGridNodeMetadata_setRequiresHandshake,
                   TPipe_DistributionGridNodeMetadata_getRequiresHandshake,
                   "true", "node metadata handshake requirement");
    }

    tpipe_handle_t response = TPipe_DistributionGridHandshakeResponse_create(thread);
    check(response != 0, "create DistributionGrid handshake response");
    tpipe_handle_t response_protocol = 0;
    if (response != 0) {
        round_trip(thread, response, TPipe_DistributionGridHandshakeResponse_setRejectionReason,
                   TPipe_DistributionGridHandshakeResponse_getRejectionReason,
                   "\"incompatible-policy\"", "handshake response rejection reason");
        response_protocol = TPipe_DistributionGridProtocolVersion_create(thread);
        check(response_protocol != 0 &&
                  TPipe_DistributionGridHandshakeResponse_setNegotiatedProtocolVersionHandle(
                      thread, response, response_protocol) == TPIPE_OK &&
                  TPipe_DistributionGridHandshakeResponse_getNegotiatedProtocolVersionHandle(
                      thread, response) == response_protocol,
              "handshake response protocol handle round-trip");
        check(TPipe_DistributionGridHandshakeResponse_setNegotiatedProtocolVersionHandle(
                  thread, response, 0) == TPIPE_OK &&
                  TPipe_DistributionGridHandshakeResponse_getNegotiatedProtocolVersionHandle(
                      thread, response) == 0,
              "handshake response nullable protocol reset");
    }

    tpipe_handle_t negotiated = TPipe_DistributionGridNegotiatedPolicy_create(thread);
    check(negotiated != 0, "create DistributionGrid negotiated policy");
    tpipe_handle_t negotiated_protocol = 0;
    tpipe_handle_t negotiated_credential = 0;
    tpipe_handle_t negotiated_routing = 0;
    if (negotiated != 0) {
        negotiated_protocol = TPipe_DistributionGridProtocolVersion_create(thread);
        negotiated_credential = TPipe_DistributionGridCredentialPolicy_create(thread);
        negotiated_routing = TPipe_DistributionGridRoutingPolicy_create(thread);
        check(negotiated_protocol != 0 && negotiated_credential != 0 && negotiated_routing != 0 &&
                  TPipe_DistributionGridNegotiatedPolicy_setProtocolVersionHandle(
                      thread, negotiated, negotiated_protocol) == TPIPE_OK &&
                  TPipe_DistributionGridNegotiatedPolicy_getProtocolVersionHandle(
                      thread, negotiated) == negotiated_protocol,
              "negotiated policy protocol handle");
        check(TPipe_DistributionGridNegotiatedPolicy_setCredentialPolicyHandle(
                  thread, negotiated, negotiated_credential) == TPIPE_OK &&
                  TPipe_DistributionGridNegotiatedPolicy_getCredentialPolicyHandle(
                      thread, negotiated) == negotiated_credential,
              "negotiated policy credential handle");
        check(TPipe_DistributionGridNegotiatedPolicy_setRoutingPolicyHandle(
                  thread, negotiated, negotiated_routing) == TPIPE_OK &&
                  TPipe_DistributionGridNegotiatedPolicy_getRoutingPolicyHandle(
                      thread, negotiated) == negotiated_routing,
              "negotiated policy routing handle");
    }

    tpipe_handle_t rpc = TPipe_DistributionGridRpcMessage_create(thread);
    check(rpc != 0, "create DistributionGrid RPC message");
    if (rpc != 0) {
        round_trip(thread, rpc, TPipe_DistributionGridRpcMessage_setMessageType,
                   TPipe_DistributionGridRpcMessage_getMessageType,
                   "\"HANDSHAKE_INIT\"", "grid RPC message type");
        round_trip(thread, rpc, TPipe_DistributionGridRpcMessage_setTargetId,
                   TPipe_DistributionGridRpcMessage_getTargetId,
                   "\"target-node\"", "grid RPC target id");
    }

    tpipe_handle_t query_result = TPipe_DistributionGridRegistryQueryResult_create(thread);
    check(query_result != 0, "create DistributionGrid registry query result");
    if (query_result != 0) {
        round_trip(thread, query_result,
                   TPipe_DistributionGridRegistryQueryResult_setRejectionReason,
                   TPipe_DistributionGridRegistryQueryResult_getRejectionReason,
                   "\"no-compatible-node\"", "grid query result rejection reason");
    }

    tpipe_handle_t query = TPipe_DistributionGridRegistryQuery_create(thread);
    check(query != 0, "create DistributionGrid registry query");
    if (query != 0) {
        round_trip(thread, query, TPipe_DistributionGridRegistryQuery_setRequiredCapabilities,
                   TPipe_DistributionGridRegistryQuery_getRequiredCapabilities,
                   "[\"pcp\",\"streaming\"]", "grid query required capabilities");
        round_trip(thread, query, TPipe_DistributionGridRegistryQuery_setTrustDomainIds,
                   TPipe_DistributionGridRegistryQuery_getTrustDomainIds,
                   "[\"trusted\"]", "grid query trust domains");
        round_trip(thread, query,
                   TPipe_DistributionGridRegistryQuery_setPolicyCompatibilityNotes,
                   TPipe_DistributionGridRegistryQuery_getPolicyCompatibilityNotes,
                   "[\"compatible\"]", "grid query policy notes");
    }

    tpipe_handle_t registry_info = TPipe_P2PHostedRegistryInfo_create(thread);
    check(registry_info != 0, "create hosted registry info");
    tpipe_handle_t info_protocol = 0;
    if (registry_info != 0) {
        round_trip(thread, registry_info, TPipe_P2PHostedRegistryInfo_setRequireAuthForWrite,
                   TPipe_P2PHostedRegistryInfo_getRequireAuthForWrite,
                   "false", "hosted registry write-auth policy");
        round_trip(thread, registry_info, TPipe_P2PHostedRegistryInfo_setAllowAnonymousPublish,
                   TPipe_P2PHostedRegistryInfo_getAllowAnonymousPublish,
                   "true", "hosted registry anonymous publish policy");
        round_trip(thread, registry_info, TPipe_P2PHostedRegistryInfo_setActiveListingCount,
                   TPipe_P2PHostedRegistryInfo_getActiveListingCount,
                   "7", "hosted registry active listing count");
        round_trip(thread, registry_info, TPipe_P2PHostedRegistryInfo_setDurableStoreKind,
                   TPipe_P2PHostedRegistryInfo_getDurableStoreKind,
                   "\"disk\"", "hosted registry durable store kind");
        round_trip(thread, registry_info, TPipe_P2PHostedRegistryInfo_setAuditEnabled,
                   TPipe_P2PHostedRegistryInfo_getAuditEnabled,
                   "false", "hosted registry audit policy");
        round_trip(thread, registry_info, TPipe_P2PHostedRegistryInfo_setOperatorManaged,
                   TPipe_P2PHostedRegistryInfo_getOperatorManaged,
                   "true", "hosted registry operator policy");
        info_protocol = TPipe_DistributionGridProtocolVersion_create(thread);
        check(info_protocol != 0 &&
                  TPipe_P2PHostedRegistryInfo_setProtocolVersionHandle(
                      thread, registry_info, info_protocol) == TPIPE_OK &&
                  TPipe_P2PHostedRegistryInfo_getProtocolVersionHandle(
                      thread, registry_info) == info_protocol,
              "hosted registry protocol handle");
    }

    tpipe_handle_t facets = TPipe_P2PHostedRegistryFacetResult_create(thread);
    check(facets != 0, "create hosted registry facet result");
    if (facets != 0) {
        const char* bucket = "[{\"value\":\"agent\",\"count\":2}]";
        round_trip_contains(thread, facets,
                            TPipe_P2PHostedRegistryFacetResult_setCategories,
                            TPipe_P2PHostedRegistryFacetResult_getCategories,
                            bucket, "agent", "facet categories");
        round_trip_contains(thread, facets,
                            TPipe_P2PHostedRegistryFacetResult_setTransportMethods,
                            TPipe_P2PHostedRegistryFacetResult_getTransportMethods,
                            bucket, "agent", "facet transport methods");
        round_trip_contains(thread, facets,
                            TPipe_P2PHostedRegistryFacetResult_setAuthRequirements,
                            TPipe_P2PHostedRegistryFacetResult_getAuthRequirements,
                            bucket, "agent", "facet auth requirements");
        round_trip_contains(thread, facets,
                            TPipe_P2PHostedRegistryFacetResult_setTrustDomains,
                            TPipe_P2PHostedRegistryFacetResult_getTrustDomains,
                            bucket, "agent", "facet trust domains");
        round_trip_contains(thread, facets,
                            TPipe_P2PHostedRegistryFacetResult_setModerationStates,
                            TPipe_P2PHostedRegistryFacetResult_getModerationStates,
                            bucket, "agent", "facet moderation states");
    }

    tpipe_handle_t trusted_source = TPipe_P2PTrustedRegistrySource_create(thread);
    check(trusted_source != 0, "create trusted registry source");
    tpipe_handle_t source_query = 0;
    if (trusted_source != 0) {
        round_trip(thread, trusted_source, TPipe_P2PTrustedRegistrySource_setAuthBody,
                   TPipe_P2PTrustedRegistrySource_getAuthBody,
                   "\"Bearer native\"", "trusted source auth body");
        round_trip(thread, trusted_source,
                   TPipe_P2PTrustedRegistrySource_setTransportAuthBody,
                   TPipe_P2PTrustedRegistrySource_getTransportAuthBody,
                   "\"transport-secret\"", "trusted source transport auth body");
        round_trip(thread, trusted_source,
                   TPipe_P2PTrustedRegistrySource_setIncludeInAutoRefresh,
                   TPipe_P2PTrustedRegistrySource_getIncludeInAutoRefresh,
                   "false", "trusted source auto-refresh policy");
        source_query = TPipe_P2PHostedRegistryQuery_create(thread);
        check(source_query != 0 &&
                  TPipe_P2PTrustedRegistrySource_setQueryHandle(
                      thread, trusted_source, source_query) == TPIPE_OK &&
                  TPipe_P2PTrustedRegistrySource_getQueryHandle(
                      thread, trusted_source) == source_query,
              "trusted source query handle");
    }

    tpipe_handle_t policy_settings = TPipe_P2PHostedRegistryPolicySettings_create(thread);
    check(policy_settings != 0, "create hosted registry policy settings");
    if (policy_settings != 0) {
        round_trip(thread, policy_settings,
                   TPipe_P2PHostedRegistryPolicySettings_setRequireAuthForWrite,
                   TPipe_P2PHostedRegistryPolicySettings_getRequireAuthForWrite,
                   "false", "hosted registry policy write-auth");
        round_trip(thread, policy_settings,
                   TPipe_P2PHostedRegistryPolicySettings_setAllowAnonymousPublish,
                   TPipe_P2PHostedRegistryPolicySettings_getAllowAnonymousPublish,
                   "true", "hosted registry policy anonymous publish");
        round_trip_contains(thread, policy_settings,
                            TPipe_P2PHostedRegistryPolicySettings_setAllowedKindsJson,
                            TPipe_P2PHostedRegistryPolicySettings_getAllowedKindsJson,
                            "[\"AGENT\",\"GRID_NODE\"]", "AGENT",
                            "hosted registry policy allowed kinds");
    }

    tpipe_handle_t hosted_rpc = TPipe_P2PHostedRegistryRpcMessage_create(thread);
    check(hosted_rpc != 0, "create hosted registry RPC message");
    if (hosted_rpc != 0) {
        round_trip(thread, hosted_rpc, TPipe_P2PHostedRegistryRpcMessage_setPayloadJson,
                   TPipe_P2PHostedRegistryRpcMessage_getPayloadJson,
                   "\"{\\\"ok\\\":true}\"", "hosted registry RPC payload");
        round_trip(thread, hosted_rpc, TPipe_P2PHostedRegistryRpcMessage_setPayloadType,
                   TPipe_P2PHostedRegistryRpcMessage_getPayloadType,
                   "\"RegistryInfo\"", "hosted registry RPC payload type");
    }

    tpipe_handle_t audit_query = TPipe_P2PHostedRegistryAuditQuery_create(thread);
    check(audit_query != 0, "create hosted registry audit query");
    if (audit_query != 0) {
        round_trip(thread, audit_query,
                   TPipe_P2PHostedRegistryAuditQuery_setOccurredAfterEpochMillis,
                   TPipe_P2PHostedRegistryAuditQuery_getOccurredAfterEpochMillis,
                   "1000", "audit query lower timestamp");
        round_trip(thread, audit_query,
                   TPipe_P2PHostedRegistryAuditQuery_setOccurredBeforeEpochMillis,
                   TPipe_P2PHostedRegistryAuditQuery_getOccurredBeforeEpochMillis,
                   "2000", "audit query upper timestamp");
        round_trip(thread, audit_query,
                   TPipe_P2PHostedRegistryAuditQuery_setPrincipalRef,
                   TPipe_P2PHostedRegistryAuditQuery_getPrincipalRef,
                   "\"operator\"", "audit query principal");
    }

    tpipe_handle_t path_description = TPipe_PathDescriptionData_create(thread);
    check(path_description != 0, "create path description data");
    if (path_description != 0) {
        round_trip(thread, path_description, TPipe_PathDescriptionData_setName,
                   TPipe_PathDescriptionData_getName, "\"native-path\"", "path description name");
        round_trip(thread, path_description, TPipe_PathDescriptionData_setDescription,
                   TPipe_PathDescriptionData_getDescription, "\"native description\"",
                   "path description text");
        round_trip(thread, path_description, TPipe_PathDescriptionData_setInputSchema,
                   TPipe_PathDescriptionData_getInputSchema, "{\"type\":\"object\"}",
                   "path description input schema");
        round_trip(thread, path_description, TPipe_PathDescriptionData_setAgentTypeName,
                   TPipe_PathDescriptionData_getAgentTypeName, "\"Pipe\"",
                   "path description agent type");
        check(TPipe_PathDescriptionData_setHasExecutionFunction(thread, path_description, 1) == TPIPE_OK &&
                  TPipe_PathDescriptionData_isHasExecutionFunction(thread, path_description) == 1,
              "path description execution-function flag");
    }

    tpipe_handle_t path_request = TPipe_PathRequest_create(thread);
    check(path_request != 0, "create path request");
    if (path_request != 0) {
        round_trip(thread, path_request, TPipe_PathRequest_setPathName,
                   TPipe_PathRequest_getPathName, "\"native-path\"", "path request name");
        round_trip(thread, path_request, TPipe_PathRequest_setPathSchema,
                   TPipe_PathRequest_getPathSchema, "{\"type\":\"object\"}",
                   "path request schema");
        round_trip(thread, path_request, TPipe_PathRequest_setPathSelectionRationale,
                   TPipe_PathRequest_getPathSelectionRationale, "\"best match\"",
                   "path request rationale");
    }

    tpipe_handle_t memory_result = TPipe_MemoryActionResult_create(thread);
    check(memory_result != 0, "create memory action result");
    if (memory_result != 0) {
        check(TPipe_MemoryActionResult_setMemoryStrategyOrdinal(thread, memory_result, 1) == TPIPE_OK &&
                  TPipe_MemoryActionResult_getMemoryStrategyOrdinal(thread, memory_result) == 1,
              "memory action strategy ordinal");
        check(TPipe_MemoryActionResult_setLoreBookActive(thread, memory_result, 1) == TPIPE_OK &&
                  TPipe_MemoryActionResult_isLoreBookActive(thread, memory_result) == 1,
              "memory action LoreBook flag");
        check(TPipe_MemoryActionResult_setSummaryActive(thread, memory_result, 1) == TPIPE_OK &&
                  TPipe_MemoryActionResult_isSummaryActive(thread, memory_result) == 1,
              "memory action summary flag");
        char budget[4096] = {0};
        int budget_size = (int)sizeof(budget);
        int budget_status = TPipe_MemoryActionResult_getBudgetSettingsJson(
            thread, memory_result, budget, &budget_size);
        check(budget_status == TPIPE_OK && budget[0] != '\0',
              "memory action budget settings JSON");
        if (budget_status != TPIPE_OK || budget[0] == '\0') {
            printf("INFO: memory budget status=%d value='%s'\n", budget_status, budget);
        }
    }

    tpipe_handle_t failure_analysis = TPipe_FailureAnalysis_create(thread);
    check(failure_analysis != 0, "create failure analysis");
    if (failure_analysis != 0) {
        round_trip(thread, failure_analysis, TPipe_FailureAnalysis_setFailureReason,
                   TPipe_FailureAnalysis_getFailureReason, "\"native failure\"",
                   "failure analysis reason");
        char output[4096] = {0};
        int output_size = (int)sizeof(output);
        check(TPipe_FailureAnalysis_getLastSuccessfulPipe(
                  thread, failure_analysis, output, &output_size) == TPIPE_OK &&
                  strcmp(output, "null") == 0,
              "failure analysis nullable last pipe");
        output_size = (int)sizeof(output);
        check(TPipe_FailureAnalysis_getFailurePointJson(
                  thread, failure_analysis, output, &output_size) == TPIPE_OK &&
                  strcmp(output, "null") == 0,
              "failure analysis nullable failure point");
        output_size = (int)sizeof(output);
        check(TPipe_FailureAnalysis_getContextAtFailureJson(
                  thread, failure_analysis, output, &output_size) == TPIPE_OK &&
                  strcmp(output, "null") == 0,
              "failure analysis nullable context");
    }

    if (failure_analysis != 0) check(TPipe_FailureAnalysis_release(thread, failure_analysis) == TPIPE_OK,
                                     "release failure analysis");
    if (memory_result != 0) check(TPipe_MemoryActionResult_release(thread, memory_result) == TPIPE_OK,
                                  "release memory action result");
    if (path_request != 0) check(TPipe_PathRequest_release(thread, path_request) == TPIPE_OK,
                                 "release path request");
    if (path_description != 0) check(TPipe_PathDescriptionData_release(thread, path_description) == TPIPE_OK,
                                     "release path description data");
    if (audit_query != 0) check(TPipe_P2PHostedRegistryAuditQuery_release(thread, audit_query) == TPIPE_OK,
                                "release audit query");
    if (hosted_rpc != 0) check(TPipe_P2PHostedRegistryRpcMessage_release(thread, hosted_rpc) == TPIPE_OK,
                               "release hosted registry RPC");
    if (policy_settings != 0) check(TPipe_P2PHostedRegistryPolicySettings_release(thread, policy_settings) == TPIPE_OK,
                                    "release hosted registry policy");
    if (trusted_source != 0) check(TPipe_P2PTrustedRegistrySource_release(thread, trusted_source) == TPIPE_OK,
                                   "release trusted registry source");
    if (source_query != 0) check(TPipe_P2PHostedRegistryQuery_release(thread, source_query) == TPIPE_OK,
                                 "release trusted source query");
    if (facets != 0) check(TPipe_P2PHostedRegistryFacetResult_release(thread, facets) == TPIPE_OK,
                           "release hosted registry facets");
    if (registry_info != 0) check(TPipe_P2PHostedRegistryInfo_release(thread, registry_info) == TPIPE_OK,
                                 "release hosted registry info");
    if (query != 0) check(TPipe_DistributionGridRegistryQuery_release(thread, query) == TPIPE_OK,
                          "release grid registry query");
    if (query_result != 0) check(TPipe_DistributionGridRegistryQueryResult_release(thread, query_result) == TPIPE_OK,
                                "release grid query result");
    if (rpc != 0) check(TPipe_DistributionGridRpcMessage_release(thread, rpc) == TPIPE_OK,
                        "release grid RPC");
    if (negotiated != 0) check(TPipe_DistributionGridNegotiatedPolicy_release(thread, negotiated) == TPIPE_OK,
                               "release negotiated policy");
    if (negotiated_routing != 0) check(TPipe_DistributionGridRoutingPolicy_release(thread, negotiated_routing) == TPIPE_OK,
                                       "release negotiated routing policy");
    if (negotiated_credential != 0) check(TPipe_DistributionGridCredentialPolicy_release(thread, negotiated_credential) == TPIPE_OK,
                                          "release negotiated credential policy");
    if (negotiated_protocol != 0) check(TPipe_DistributionGridProtocolVersion_release(thread, negotiated_protocol) == TPIPE_OK,
                                        "release negotiated protocol");
    if (response != 0) check(TPipe_DistributionGridHandshakeResponse_release(thread, response) == TPIPE_OK,
                             "release handshake response");
    if (response_protocol != 0) check(TPipe_DistributionGridProtocolVersion_release(thread, response_protocol) == TPIPE_OK,
                                      "release response protocol");
    if (node_metadata != 0) check(TPipe_DistributionGridNodeMetadata_release(thread, node_metadata) == TPIPE_OK,
                                  "release node metadata");
    if (metadata != 0) check(TPipe_DistributionGridRegistryMetadata_release(thread, metadata) == TPIPE_OK,
                             "release registry metadata");
    if (lease != 0) check(TPipe_DistributionGridRegistrationLease_release(thread, lease) == TPIPE_OK,
                          "release registration lease");
    if (session != 0) check(TPipe_DistributionGridSessionRecord_release(thread, session) == TPIPE_OK,
                            "release session record");

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
