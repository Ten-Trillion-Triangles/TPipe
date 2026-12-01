#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

typedef int (*json_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*long_json_getter)(graal_isolatethread_t*, int64_t, char*, int*);
typedef int (*json_setter)(graal_isolatethread_t*, tpipe_handle_t, const char*);

static void round_trip(graal_isolatethread_t* thread,
                       tpipe_handle_t handle,
                       json_setter setter,
                       json_getter getter,
                       const char* value,
                       const char* description) {
    char output[4096] = {0};
    int size = (int)sizeof(output);
    int set_status = setter(thread, handle, value);
    int get_status = getter(thread, handle, output, &size);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK && strcmp(output, value) == 0,
          description);
}

static char* read_json(graal_isolatethread_t* thread,
                       tpipe_handle_t handle,
                       json_getter getter,
                       int* status) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static char* read_long_json(graal_isolatethread_t* thread,
                            int64_t handle,
                            long_json_getter getter,
                            int* status) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void test_token_budget(graal_isolatethread_t* thread) {
    tpipe_handle_t budget = TPipe_TokenBudgetSettings_create(thread);
    check(budget != 0, "create TokenBudgetSettings");
    if (budget == 0) return;
    check(TPipe_TokenBudgetSettings_setAllowUserPromptTruncation(thread, budget, 1) == TPIPE_OK &&
          TPipe_TokenBudgetSettings_getAllowUserPromptTruncation(thread, budget) == 1,
          "TokenBudgetSettings allowUserPromptTruncation round-trip");
    check(TPipe_TokenBudgetSettings_setPreserveJsonInUserPrompt(thread, budget, 1) == TPIPE_OK &&
          TPipe_TokenBudgetSettings_getPreserveJsonInUserPrompt(thread, budget) == 1,
          "TokenBudgetSettings preserveJsonInUserPrompt round-trip");
    check(TPipe_TokenBudgetSettings_setReserveEmptyPageBudget(thread, budget, 1) == TPIPE_OK &&
          TPipe_TokenBudgetSettings_getReserveEmptyPageBudget(thread, budget) == 1,
          "TokenBudgetSettings reserveEmptyPageBudget round-trip");
    check(TPipe_TokenBudgetSettings_setPreserveJsonInUserPrompt(thread, budget, 0) == TPIPE_OK &&
          TPipe_TokenBudgetSettings_getPreserveJsonInUserPrompt(thread, budget) == 0,
          "TokenBudgetSettings preserveJsonInUserPrompt clear");
    check(TPipe_TokenBudgetSettings_release(thread, budget) == TPIPE_OK,
          "release TokenBudgetSettings");
}

static void test_hosted_registry_dtos(graal_isolatethread_t* thread) {
    tpipe_handle_t result = TPipe_P2PHostedRegistryQueryResult_create(thread);
    check(result != 0, "create hosted registry query result");
    if (result != 0) {
        round_trip(thread, result, TPipe_P2PHostedRegistryQueryResult_setAccepted,
                   TPipe_P2PHostedRegistryQueryResult_getAccepted, "true",
                   "hosted query result accepted");
        round_trip(thread, result, TPipe_P2PHostedRegistryQueryResult_setRejectionReason,
                   TPipe_P2PHostedRegistryQueryResult_getRejectionReason, "\"denied\"",
                   "hosted query result rejection reason");
        round_trip(thread, result, TPipe_P2PHostedRegistryQueryResult_setTotalCount,
                   TPipe_P2PHostedRegistryQueryResult_getTotalCount, "4",
                   "hosted query result total count");
        round_trip(thread, result, TPipe_P2PHostedRegistryQueryResult_setHasMore,
                   TPipe_P2PHostedRegistryQueryResult_getHasMore, "false",
                   "hosted query result hasMore");
        char results_json[1024] = {0};
        int results_size = (int)sizeof(results_json);
        int results_set_status = TPipe_P2PHostedRegistryQueryResult_setResults(
            thread, result,
            "[{\"listingId\":\"L1\",\"kind\":\"AGENT\","
            "\"metadata\":{\"h\":\"P2PHostedListingMetadata\",\"v\":12345},"
            "\"publicDescriptor\":null,\"gridNodeAdvertisement\":null,"
            "\"gridRegistryAdvertisement\":null,\"lease\":null,"
            "\"moderationState\":\"ACTIVE\",\"attestationRef\":\"att-1\"}]");
        int results_get_status = TPipe_P2PHostedRegistryQueryResult_getResults(
            thread, result, results_json, &results_size);
        check(results_set_status == TPIPE_OK && results_get_status == TPIPE_OK &&
                  strstr(results_json, "\"listingId\":\"L1\"") != NULL &&
                  strstr(results_json, "\"kind\":\"AGENT\"") != NULL &&
                  strstr(results_json, "att-1") != NULL,
              "hosted query result results JSON");
        check(TPipe_P2PHostedRegistryQueryResult_release(thread, result) == TPIPE_OK,
              "release hosted registry query result");
    }

    tpipe_handle_t directive = TPipe_ModeratorDirective_create(thread);
    check(directive != 0, "create ModeratorDirective");
    if (directive != 0) {
        round_trip(thread, directive, TPipe_ModeratorDirective_setFinalDecision,
                   TPipe_ModeratorDirective_getFinalDecision, "\"continue\"",
                   "moderator final decision");
        round_trip(thread, directive, TPipe_ModeratorDirective_setNextRoundPrompt,
                   TPipe_ModeratorDirective_getNextRoundPrompt, "\"next\"",
                   "moderator next-round prompt");
        round_trip(thread, directive, TPipe_ModeratorDirective_setNotes,
                   TPipe_ModeratorDirective_getNotes, "\"note\"", "moderator notes");
        check(TPipe_ModeratorDirective_release(thread, directive) == TPIPE_OK,
              "release ModeratorDirective");
    }
}

static void test_p2p_nested_handles(graal_isolatethread_t* thread) {
    tpipe_handle_t listing = TPipe_P2PAgentListing_create(thread);
    tpipe_handle_t descriptor = TPipe_P2PDescriptor_create(thread);
    tpipe_handle_t requirements = TPipe_P2PRequirements_create(thread);
    check(listing != 0 && descriptor != 0 && requirements != 0,
          "create P2P listing nested handles");
    if (listing != 0 && descriptor != 0 && requirements != 0) {
        check(TPipe_P2PAgentListing_setDescriptorHandle(thread, listing, descriptor) == TPIPE_OK &&
              TPipe_P2PAgentListing_getDescriptorHandle(thread, listing) == descriptor,
              "P2PAgentListing descriptor handle round-trip");
        check(TPipe_P2PAgentListing_setRequirementsHandle(thread, listing, requirements) == TPIPE_OK &&
              TPipe_P2PAgentListing_getRequirementsHandle(thread, listing) == requirements,
              "P2PAgentListing requirements handle round-trip");
    }
    if (listing != 0) TPipe_P2PAgentListing_release(thread, listing);
    if (descriptor != 0) TPipe_P2PDescriptor_release(thread, descriptor);
    if (requirements != 0) TPipe_P2PRequirements_release(thread, requirements);

    tpipe_handle_t renew = TPipe_P2PHostedRegistryRenewRequest_create(thread);
    check(renew != 0, "create hosted registry renew request");
    if (renew != 0) {
        round_trip(thread, renew, TPipe_P2PHostedRegistryRenewRequest_setLeaseId,
                   TPipe_P2PHostedRegistryRenewRequest_getLeaseId, "\"lease-1\"",
                   "renew request leaseId");
        check(TPipe_P2PHostedRegistryRenewRequest_release(thread, renew) == TPIPE_OK,
              "release hosted registry renew request");
    }

    tpipe_handle_t rpc = TPipe_P2PHostedRegistryRpcMessage_create(thread);
    check(rpc != 0, "create hosted registry RPC message");
    if (rpc != 0) {
        tpipe_handle_t protocol = TPipe_P2PHostedRegistryRpcMessage_getProtocolVersionHandle(thread, rpc);
        check(protocol != 0 &&
              TPipe_P2PHostedRegistryRpcMessage_setProtocolVersionHandle(thread, rpc, protocol) == TPIPE_OK &&
              TPipe_P2PHostedRegistryRpcMessage_getProtocolVersionHandle(thread, rpc) == protocol,
              "hosted registry RPC protocol handle round-trip");
        check(TPipe_P2PHostedRegistryRpcMessage_release(thread, rpc) == TPIPE_OK,
              "release hosted registry RPC message");
    }

    tpipe_handle_t request = TPipe_P2PRequest_create(thread);
    check(request != 0, "create P2P request");
    if (request != 0) {
        char return_address[512] = {0};
        int return_size = (int)sizeof(return_address);
        int set_status = TPipe_P2PRequest_setReturnAddressJson(
            thread, request,
            "{\"transportMethod\":\"Tpipe\",\"transportAddress\":\"return-1\","
            "\"transportAuthBody\":\"\"}");
        int get_status = TPipe_P2PRequest_getReturnAddressJson(
            thread, request, return_address, &return_size);
        check(set_status == TPIPE_OK && get_status == TPIPE_OK &&
                  strstr(return_address, "return-1") != NULL,
              "P2P request return address JSON");
        check(TPipe_P2PRequest_release(thread, request) == TPIPE_OK,
              "release P2P request");
    }
}

static void test_state_copies_and_trace_dtos(graal_isolatethread_t* thread) {
    tpipe_handle_t metadata = TPipe_StorageMetadata_create(thread);
    check(metadata != 0, "create StorageMetadata");
    if (metadata != 0) {
        check(TPipe_StorageMetadata_setVersion(thread, metadata, "7") == TPIPE_OK,
              "set StorageMetadata version before copy");
        tpipe_handle_t copy = TPipe_StorageMetadata_copy(thread, metadata);
        check(copy != 0, "copy StorageMetadata");
        char last_accessed[256] = {0};
        int size = (int)sizeof(last_accessed);
        check(TPipe_StorageMetadata_getLastAccessed(thread, metadata, last_accessed, &size) == TPIPE_OK,
              "read StorageMetadata lastAccessed");
        if (copy != 0) {
            char copied_version[64] = {0};
            size = (int)sizeof(copied_version);
            check(TPipe_StorageMetadata_getVersion(thread, copy, copied_version, &size) == TPIPE_OK &&
                  strcmp(copied_version, "7") == 0,
                  "StorageMetadata copy preserves version");
            TPipe_StorageMetadata_release(thread, copy);
        }
        TPipe_StorageMetadata_release(thread, metadata);
    }

    tpipe_handle_t auth = TPipe_TraceAuthRequest_createJson(
        thread, "{\"key\":\"k\",\"username\":\"u\",\"password\":\"secret\"}");
    check(auth != 0, "create TraceAuthRequest with password");
    if (auth != 0) {
        int status = 0;
        char* password = read_json(thread, auth, TPipe_TraceAuthRequest_getPassword, &status);
        check(password != NULL && strcmp(password, "secret") == 0,
              "read TraceAuthRequest password");
        free(password);
        TPipe_TraceAuthRequest_release(thread, auth);
    }

    tpipe_handle_t filter = TPipe_TraceFilter_createJson(
        thread, "{\"query\":\"needle\",\"tag\":\"env:test\"}");
    check(filter != 0, "create TraceFilter query/tag");
    if (filter != 0) {
        int status = 0;
        char* query = read_long_json(thread, tpipe_u64_as_i64(filter), TPipe_TraceFilter_getQuery, &status);
        char* tag = read_long_json(thread, tpipe_u64_as_i64(filter), TPipe_TraceFilter_getTag, &status);
        check(query != NULL && strcmp(query, "needle") == 0, "read TraceFilter query");
        check(tag != NULL && strcmp(tag, "env:test") == 0, "read TraceFilter tag");
        free(query);
        free(tag);
        TPipe_TraceFilter_release(thread, tpipe_u64_as_i64(filter));
    }

    tpipe_handle_t refresh = TPipe_TraceRefreshResponse_create(thread, "access", "refresh", 5000L);
    check(refresh != 0, "create TraceRefreshResponse");
    if (refresh != 0) {
        int status = 0;
        char* token = read_json(thread, refresh, TPipe_TraceRefreshResponse_getRefreshToken, &status);
        check(token != NULL && strcmp(token, "refresh") == 0,
              "read TraceRefreshResponse refresh token");
        free(token);
        TPipe_TraceRefreshResponse_release(thread, refresh);
    }
}

static void test_trace_collections_and_envelope(graal_isolatethread_t* thread) {
    check(TPipe_TraceServerRegistry_useInMemoryStore(thread, 32) == TPIPE_OK,
          "configure in-memory TraceServer registry");

    tpipe_handle_t sessions = TPipe_TraceServerRegistry_sessionsFor(thread, "dto-state-tenant");
    check(sessions != 0, "get TraceServer session map");
    if (sessions != 0) {
        check(TPipe_TraceServerSessionMap_clear(thread, sessions) == TPIPE_OK &&
              TPipe_TraceServerSessionMap_putJson(
                  thread, sessions, "token-1",
                  "{\"tenant\":\"dto-state-tenant\",\"expiresAt\":99,\"kind\":\"ACCESS\"}") == TPIPE_OK,
              "populate TraceServer session map");
        char all[1024] = {0};
        char keys[256] = {0};
        int all_size = (int)sizeof(all);
        int keys_size = (int)sizeof(keys);
        check(TPipe_TraceServerSessionMap_getAllJson(thread, sessions, all, &all_size) == TPIPE_OK &&
              strstr(all, "token-1") != NULL,
              "TraceServer session map getAllJson");
        check(TPipe_TraceServerSessionMap_keysJson(thread, sessions, keys, &keys_size) == TPIPE_OK &&
              strstr(keys, "token-1") != NULL,
              "TraceServer session map keysJson");
        TPipe_TraceServerSessionMap_release(thread, sessions);
    }

    tpipe_handle_t client_sessions = TPipe_TraceServerRegistry_clientSessions(thread);
    check(client_sessions != 0, "get legacy TraceServer client sessions");
    if (client_sessions != 0) {
        check(TPipe_TraceServerClientSessions_clear(thread, client_sessions) == TPIPE_OK &&
              TPipe_TraceServerClientSessions_put(thread, client_sessions, "legacy-1", 123L) == TPIPE_OK,
              "populate legacy client sessions");
        char all[256] = {0};
        char keys[128] = {0};
        int all_size = (int)sizeof(all);
        int keys_size = (int)sizeof(keys);
        check(TPipe_TraceServerClientSessions_getAllJson(thread, client_sessions, all, &all_size) == TPIPE_OK &&
              strstr(all, "legacy-1") != NULL,
              "legacy client sessions getAllJson");
        check(TPipe_TraceServerClientSessions_keysJson(thread, client_sessions, keys, &keys_size) == TPIPE_OK &&
              strstr(keys, "legacy-1") != NULL &&
              TPipe_TraceServerClientSessions_size(thread, client_sessions) == 1,
              "legacy client sessions keysJson and size");
        TPipe_TraceServerClientSessions_release(thread, client_sessions);
    }

    tpipe_handle_t session = TPipe_TraceServerWebSocketSession_create(thread);
    check(session != 0 &&
          TPipe_TraceServerRegistry_addConnection(thread, tpipe_u64_as_i64(session), "dto-state-tenant") == TPIPE_OK,
          "add TraceServer WebSocket session");
    if (session != 0) {
        tpipe_handle_t connections = TPipe_TraceServerRegistry_connectionsFor(thread, "dto-state-tenant");
        check(connections != 0, "get TraceServer WebSocket set");
        if (connections != 0) {
            char json[512] = {0};
            int size = (int)sizeof(json);
            tpipe_handle_t member = TPipe_TraceServerWebSocketSet_getAt(thread, connections, 0);
            char member_text[64] = {0};
            snprintf(member_text, sizeof(member_text), "%llu", (unsigned long long)member);
            int json_status = TPipe_TraceServerWebSocketSet_getJson(thread, connections, json, &size);
            check(json_status == TPIPE_OK && member != 0 && strstr(json, member_text) != NULL,
                  "TraceServer WebSocket set getJson");
            TPipe_TraceServerWebSocketSet_release(thread, connections);
        }
        TPipe_TraceServerRegistry_removeConnection(thread, tpipe_u64_as_i64(session), "dto-state-tenant");
        TPipe_TraceServerWebSocketSession_release(thread, tpipe_u64_as_i64(session));
    }

    tpipe_handle_t summary = tpipe_i64_as_u64(TPipe_TraceServerWebSocketEnvelope_createJson(
        thread, "{\"op\":\"summary\",\"pipelineId\":\"pipe\",\"timestamp\":1,\"name\":\"demo\",\"status\":\"OK\"}"));
    tpipe_handle_t error = tpipe_i64_as_u64(TPipe_TraceServerWebSocketEnvelope_createJson(
        thread, "{\"op\":\"error\",\"message\":\"hello\"}"));
    check(summary != 0 && error != 0, "create WebSocket envelope message fields");
    if (summary != 0) {
        int status = 0;
        char* name = read_long_json(thread, tpipe_u64_as_i64(summary), TPipe_TraceServerWebSocketEnvelope_getName, &status);
        char* state = read_long_json(thread, tpipe_u64_as_i64(summary), TPipe_TraceServerWebSocketEnvelope_getStatus, &status);
        check(name != NULL && strcmp(name, "demo") == 0, "WebSocket envelope name");
        check(state != NULL && strcmp(state, "OK") == 0, "WebSocket envelope status");
        free(name);
        free(state);
        TPipe_TraceServerWebSocketEnvelope_release(thread, tpipe_u64_as_i64(summary));
    }
    if (error != 0) {
        int status = 0;
        char* message = read_long_json(thread, tpipe_u64_as_i64(error), TPipe_TraceServerWebSocketEnvelope_getMessage, &status);
        check(message != NULL && strcmp(message, "hello") == 0, "WebSocket envelope message");
        free(message);
        TPipe_TraceServerWebSocketEnvelope_release(thread, tpipe_u64_as_i64(error));
    }
    tpipe_handle_t event = tpipe_i64_as_u64(TPipe_TraceServerWebSocketEnvelope_createJson(
        thread, "{\"op\":\"event\",\"pipelineId\":\"pipe\",\"eventId\":\"event-1\",\"ts\":2,\"type\":\"notice\",\"payload\":{}}"));
    check(event != 0, "create event WebSocket envelope");
    if (event != 0) {
        int status = 0;
        char* type = read_long_json(thread, tpipe_u64_as_i64(event), TPipe_TraceServerWebSocketEnvelope_getType, &status);
        check(type != NULL && strcmp(type, "notice") == 0, "WebSocket envelope type");
        free(type);
        TPipe_TraceServerWebSocketEnvelope_release(thread, tpipe_u64_as_i64(event));
    }
}

static void test_miscellaneous_routes(graal_isolatethread_t* thread) {
    tpipe_handle_t vote = TPipe_VotingResult_create(thread);
    check(vote != 0, "create VotingResult");
    if (vote != 0) {
        check(TPipe_VotingResult_setOption(thread, vote, "chosen") == TPIPE_OK &&
              TPipe_VotingResult_setPercentage(thread, vote, 0.75) == TPIPE_OK,
              "set VotingResult option and percentage");
        char option[128] = {0};
        int size = (int)sizeof(option);
        int option_status = TPipe_VotingResult_getOption(thread, vote, option, &size);
        check(option_status == TPIPE_OK && strstr(option, "chosen") != NULL,
              "get VotingResult option");
        double percentage = TPipe_VotingResult_getPercentage(thread, vote);
        check(percentage > 0.749 && percentage < 0.751, "get VotingResult percentage");
        TPipe_VotingResult_release(thread, vote);
    }

    int process_name_status = TPipe_ProcessName_set(thread, "abi-modern-dto-state");
    check(process_name_status == 1 || process_name_status == TPIPE_ERR_NOT_SUPPORTED,
          "set process name label");
    char label[256] = {0};
    int label_size = (int)sizeof(label);
    check(TPipe_ProcessName_currentLabel(thread, label, &label_size) == TPIPE_OK &&
          strstr(label, "abi-modern-dto-state") != NULL,
          "read current process name label");
    const char* error_name = TPipe_errorString(thread, TPIPE_ERR_INVALID_ARGUMENT);
    check(error_name != NULL && strstr(error_name, "INVALID_ARGUMENT") != NULL,
          "resolve symbolic ABI error name");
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
    if (init_status == TPIPE_OK) {
        test_token_budget(thread);
        test_hosted_registry_dtos(thread);
        test_p2p_nested_handles(thread);
        test_state_copies_and_trace_dtos(thread);
        test_trace_collections_and_envelope(thread);
        test_miscellaneous_routes(thread);
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
