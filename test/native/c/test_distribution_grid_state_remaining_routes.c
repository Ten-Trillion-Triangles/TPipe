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
    char output[1024] = {0};
    int output_size = (int)sizeof(output);
    int set_status = setter(thread, handle, value);
    int get_status = getter(thread, handle, output, &output_size);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK && strcmp(output, value) == 0,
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

    tpipe_handle_t memory = TPipe_DistributionGridMemoryPolicy_create(thread);
    check(memory != 0, "create DistributionGrid memory policy");
    if (memory != 0) {
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setMaxExecutionNotes,
                   TPipe_DistributionGridMemoryPolicy_getMaxExecutionNotes, "12", "memory max execution notes");
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setMaxHopRecords,
                   TPipe_DistributionGridMemoryPolicy_getMaxHopRecords, "24", "memory max hop records");
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setMaxSummaryCharacters,
                   TPipe_DistributionGridMemoryPolicy_getMaxSummaryCharacters, "8192", "memory max summary characters");
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setMinimumCriticalBudget,
                   TPipe_DistributionGridMemoryPolicy_getMinimumCriticalBudget, "512", "memory minimum critical budget");
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setMinimumRecentBudget,
                   TPipe_DistributionGridMemoryPolicy_getMinimumRecentBudget, "320", "memory minimum recent budget");
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setRedactTraceMetadata,
                   TPipe_DistributionGridMemoryPolicy_getRedactTraceMetadata, "false", "memory redact trace metadata");
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setSafetyReserveTokens,
                   TPipe_DistributionGridMemoryPolicy_getSafetyReserveTokens, "300", "memory safety reserve tokens");
        round_trip(thread, memory, TPipe_DistributionGridMemoryPolicy_setSummaryBudget,
                   TPipe_DistributionGridMemoryPolicy_getSummaryBudget, "2048", "memory summary budget");
    }

    tpipe_handle_t routing = TPipe_DistributionGridRoutingPolicy_create(thread);
    check(routing != 0, "create DistributionGrid routing policy");
    if (routing != 0) {
        round_trip(thread, routing, TPipe_DistributionGridRoutingPolicy_setAllowAlternatePeers,
                   TPipe_DistributionGridRoutingPolicy_getAllowAlternatePeers, "false", "routing alternate peers");
        round_trip(thread, routing, TPipe_DistributionGridRoutingPolicy_setAllowRemotePcpForwarding,
                   TPipe_DistributionGridRoutingPolicy_getAllowRemotePcpForwarding, "true", "routing remote PCP forwarding");
        round_trip(thread, routing, TPipe_DistributionGridRoutingPolicy_setAllowRetrySamePeer,
                   TPipe_DistributionGridRoutingPolicy_getAllowRetrySamePeer, "true", "routing retry same peer");
        round_trip(thread, routing, TPipe_DistributionGridRoutingPolicy_setFailureReturnMode,
                   TPipe_DistributionGridRoutingPolicy_getFailureReturnMode, "\"RETURN_TO_ORIGIN\"", "routing failure return mode");
        round_trip(thread, routing, TPipe_DistributionGridRoutingPolicy_setMaxRetryCount,
                   TPipe_DistributionGridRoutingPolicy_getMaxRetryCount, "3", "routing max retry count");
        round_trip(thread, routing, TPipe_DistributionGridRoutingPolicy_setReturnAfterFirstLocalWork,
                   TPipe_DistributionGridRoutingPolicy_getReturnAfterFirstLocalWork, "true", "routing return after local work");
    }

    tpipe_handle_t handshake = TPipe_DistributionGridHandshakeRequest_create(thread);
    check(handshake != 0, "create DistributionGrid handshake request");
    if (handshake != 0) {
        char value[1024] = {0};
        int value_size = (int)sizeof(value);
        check(TPipe_DistributionGridHandshakeRequest_getSupportedProtocolVersions(
                  thread, handshake, value, &value_size) == TPIPE_OK &&
                  TPipe_DistributionGridHandshakeRequest_setSupportedProtocolVersions(
                      thread, handshake, value) == TPIPE_OK,
              "round-trip handshake supported protocol versions");
        value_size = (int)sizeof(value);
        check(TPipe_DistributionGridHandshakeRequest_getAcceptedTransports(
                  thread, handshake, value, &value_size) == TPIPE_OK &&
                  TPipe_DistributionGridHandshakeRequest_setAcceptedTransports(
                      thread, handshake, value) == TPIPE_OK,
              "round-trip handshake accepted transports");
        tpipe_handle_t requester_metadata =
            TPipe_DistributionGridHandshakeRequest_getRequesterMetadataHandle(thread, handshake);
        tpipe_handle_t credential =
            TPipe_DistributionGridHandshakeRequest_getCredentialPolicyHandle(thread, handshake);
        tpipe_handle_t accepted_routing =
            TPipe_DistributionGridHandshakeRequest_getAcceptedRoutingPolicyHandle(thread, handshake);
        check(requester_metadata != 0 && credential != 0 && accepted_routing != 0 &&
                  TPipe_DistributionGridHandshakeRequest_setRequesterMetadataHandle(
                      thread, handshake, requester_metadata) == TPIPE_OK &&
                  TPipe_DistributionGridHandshakeRequest_setCredentialPolicyHandle(
                      thread, handshake, credential) == TPIPE_OK &&
                  TPipe_DistributionGridHandshakeRequest_setAcceptedRoutingPolicyHandle(
                      thread, handshake, accepted_routing) == TPIPE_OK,
              "preserve handshake nested policy handles");
    }

    tpipe_handle_t bootstrap = TPipe_DistributionGridBootstrapCatalogSource_create(thread);
    check(bootstrap != 0, "create DistributionGrid bootstrap source");
    tpipe_handle_t bootstrap_transport = 0;
    if (bootstrap != 0) {
        round_trip(thread, bootstrap, TPipe_DistributionGridBootstrapCatalogSource_setAuthBody,
                   TPipe_DistributionGridBootstrapCatalogSource_getAuthBody, "\"auth\"", "bootstrap auth body");
        round_trip(thread, bootstrap, TPipe_DistributionGridBootstrapCatalogSource_setTransportAuthBody,
                   TPipe_DistributionGridBootstrapCatalogSource_getTransportAuthBody,
                   "\"transport-auth\"", "bootstrap transport auth body");
        bootstrap_transport = TPipe_P2PTransport_create(thread);
        check(bootstrap_transport != 0, "create bootstrap transport");
        if (bootstrap_transport != 0) {
            check(TPipe_P2PTransport_setTransportAddress(thread, bootstrap_transport,
                                                          "\"https://catalog\"") == TPIPE_OK &&
                      TPipe_DistributionGridBootstrapCatalogSource_setTransportHandle(
                          thread, bootstrap, bootstrap_transport) == TPIPE_OK &&
                      TPipe_DistributionGridBootstrapCatalogSource_getTransportHandle(
                          thread, bootstrap) == bootstrap_transport,
                  "round-trip bootstrap transport handle");
        }
    }

    tpipe_handle_t envelope = TPipe_DistributionGridEnvelope_create(thread);
    check(envelope != 0, "create DistributionGrid envelope");
    tpipe_handle_t failure = 0;
    tpipe_handle_t session_ref = 0;
    if (envelope != 0) {
        tpipe_handle_t origin = TPipe_DistributionGridEnvelope_getOriginTransportHandle(thread, envelope);
        tpipe_handle_t sender = TPipe_DistributionGridEnvelope_getSenderTransportHandle(thread, envelope);
        tpipe_handle_t current = TPipe_DistributionGridEnvelope_getCurrentTransportHandle(thread, envelope);
        tpipe_handle_t routing_policy = TPipe_DistributionGridEnvelope_getRoutingPolicyHandle(thread, envelope);
        tpipe_handle_t trace_policy = TPipe_DistributionGridEnvelope_getTracePolicyHandle(thread, envelope);
        tpipe_handle_t credential_policy = TPipe_DistributionGridEnvelope_getCredentialPolicyHandle(thread, envelope);
        check(origin != 0 && sender != 0 && current != 0 && routing_policy != 0 &&
                  trace_policy != 0 && credential_policy != 0 &&
                  TPipe_DistributionGridEnvelope_setOriginTransportHandle(thread, envelope, origin) == TPIPE_OK &&
                  TPipe_DistributionGridEnvelope_setSenderTransportHandle(thread, envelope, sender) == TPIPE_OK &&
                  TPipe_DistributionGridEnvelope_setCurrentTransportHandle(thread, envelope, current) == TPIPE_OK &&
                  TPipe_DistributionGridEnvelope_setRoutingPolicyHandle(thread, envelope, routing_policy) == TPIPE_OK &&
                  TPipe_DistributionGridEnvelope_setTracePolicyHandle(thread, envelope, trace_policy) == TPIPE_OK &&
                  TPipe_DistributionGridEnvelope_setCredentialPolicyHandle(thread, envelope, credential_policy) == TPIPE_OK,
              "preserve envelope transport and policy handles");
        failure = TPipe_DistributionGridFailure_create(thread);
        session_ref = TPipe_DistributionGridSessionRef_create(thread);
        check(failure != 0 && session_ref != 0 &&
                  TPipe_DistributionGridEnvelope_setLatestFailureHandle(thread, envelope, failure) == TPIPE_OK &&
                  TPipe_DistributionGridEnvelope_getLatestFailureHandle(thread, envelope) == failure &&
                  TPipe_DistributionGridEnvelope_setSessionRefHandle(thread, envelope, session_ref) == TPIPE_OK &&
                  TPipe_DistributionGridEnvelope_getSessionRefHandle(thread, envelope) == session_ref,
              "round-trip envelope failure and session handles");
    }

    if (envelope != 0) check(TPipe_DistributionGridEnvelope_release(thread, envelope) == TPIPE_OK,
                             "release DistributionGrid envelope");
    if (failure != 0) check(TPipe_DistributionGridFailure_release(thread, failure) == TPIPE_OK,
                            "release envelope failure handle");
    if (session_ref != 0) check(TPipe_DistributionGridSessionRef_release(thread, session_ref) == TPIPE_OK,
                                "release envelope session handle");
    if (bootstrap_transport != 0) check(TPipe_P2PTransport_release(thread, bootstrap_transport) == TPIPE_OK,
                                        "release bootstrap transport");
    if (bootstrap != 0) check(TPipe_DistributionGridBootstrapCatalogSource_release(thread, bootstrap) == TPIPE_OK,
                              "release bootstrap source");
    if (handshake != 0) check(TPipe_DistributionGridHandshakeRequest_release(thread, handshake) == TPIPE_OK,
                              "release handshake request");
    if (routing != 0) check(TPipe_DistributionGridRoutingPolicy_release(thread, routing) == TPIPE_OK,
                            "release routing policy");
    if (memory != 0) check(TPipe_DistributionGridMemoryPolicy_release(thread, memory) == TPIPE_OK,
                           "release memory policy");

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
