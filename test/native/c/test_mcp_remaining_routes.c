#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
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

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        return 0;
    }

    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

static void test_pcp_provider_and_json_builder(graal_isolatethread_t* thread) {
    tpipe_handle_t pcp = TPipe_PcpContext_create(thread);
    check(pcp != 0, "create PCP context for MCP provider routes");
    if (pcp == 0) {
        return;
    }

    check(TPipe_PcpContext_addTPipeOptionJson(
              thread, pcp,
              "{\"functionName\":\"mcp_remaining_echo\",\"description\":\"echo\"}") == TPIPE_OK,
          "configure PCP context for buildMcpJsonFromPcp");

    int json_size = 0;
    int status = TPipe_MCP_buildMcpJsonFromPcp(thread, pcp, NULL, &json_size);
    char* json = NULL;
    if (status == TPIPE_OK && json_size > 0) {
        json = (char*)calloc((size_t)json_size, sizeof(char));
        if (json != NULL) {
            status = TPipe_MCP_buildMcpJsonFromPcp(thread, pcp, json, &json_size);
        } else {
            status = TPIPE_ERR_OUT_OF_MEMORY;
        }
    }
    check(status == TPIPE_OK && json != NULL && strstr(json, "mcp_remaining_echo") != NULL,
          "buildMcpJsonFromPcp preserves configured function");
    free(json);

    int provider_size = 0;
    status = TPipe_MCP_resourceProviderReadResourceJson(
        thread, pcp, "ftp://unsupported", NULL, &provider_size);
    char* provider = NULL;
    if (status == TPIPE_OK && provider_size > 0) {
        provider = (char*)calloc((size_t)provider_size, sizeof(char));
        if (provider != NULL) {
            status = TPipe_MCP_resourceProviderReadResourceJson(
                thread, pcp, "ftp://unsupported", provider, &provider_size);
        } else {
            status = TPIPE_ERR_OUT_OF_MEMORY;
        }
    }
    check(status == TPIPE_OK && provider != NULL && strstr(provider, "ftp://unsupported") != NULL,
          "resourceProviderReadResourceJson preserves the requested URI");
    free(provider);

    check(TPipe_PcpContext_release(thread, pcp) == TPIPE_OK,
          "release PCP context after MCP provider routes");
}

static void test_bridge_host_routes(graal_isolatethread_t* thread) {
    tpipe_handle_t host = TPipe_MCP_createBridgeServerHost(thread, "{}");
    check(host != 0, "create bridge server host for remaining routes");
    if (host == 0) {
        return;
    }

    tpipe_handle_t context = TPipe_MCP_bridgeServerHostGetPcpContextHandle(thread, host);
    tpipe_handle_t server = TPipe_MCP_bridgeServerHostGetServerHandle(thread, host);
    check(context != 0, "bridge host returns PCP context handle");
    check(server != 0, "bridge host returns server handle");
    check(TPipe_MCP_bridgeServerHostGetState(thread, host) >= 0,
          "bridge host returns an initial protocol state");

    const char* initialize = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}";
    int response_size = 0;
    int status = TPipe_MCP_bridgeServerHostHandleRequest(thread, host, initialize, NULL, &response_size);
    char* response = NULL;
    if (status == TPIPE_OK && response_size > 0) {
        response = (char*)calloc((size_t)response_size, sizeof(char));
        if (response != NULL) {
            status = TPipe_MCP_bridgeServerHostHandleRequest(
                thread, host, initialize, response, &response_size);
        } else {
            status = TPIPE_ERR_OUT_OF_MEMORY;
        }
    }
    check(status == TPIPE_OK && response != NULL && strstr(response, "protocolVersion") != NULL,
          "bridge host handles initialize request");
    free(response);
    check(TPipe_MCP_bridgeServerHostGetState(thread, host) == 1,
          "bridge host enters ready state after initialize");
    check(TPipe_MCP_bridgeServerHostShutdown(thread, host) == TPIPE_OK,
          "bridge host shutdown route succeeds");

    if (server != 0) {
        check(TPipe_MCP_releaseServer(thread, server) == TPIPE_OK,
              "release bridge host server handle");
    }
    if (context != 0) {
        check(TPipe_PcpContext_release(thread, context) == TPIPE_OK,
              "release bridge host PCP context handle");
    }
    check(TPipe_MCP_releaseBridgeServerHost(thread, host) == TPIPE_OK,
          "release bridge server host");
}

static void test_subscription_routes(graal_isolatethread_t* thread) {
    tpipe_handle_t host = TPipe_MCP_createBridgeServerHost(thread, "{}");
    check(host != 0, "create host for subscription routes");
    if (host == 0) {
        return;
    }

    tpipe_handle_t manager = TPipe_MCP_createResourceSubscriptionManager(thread, host);
    check(manager != 0, "create resource subscription manager");
    if (manager != 0) {
        int list_size = 0;
        int status = TPipe_MCP_resourceSubscriptionManagerList(thread, manager, NULL, &list_size);
        char* list = NULL;
        if (status == TPIPE_OK && list_size > 0) {
            list = (char*)calloc((size_t)list_size, sizeof(char));
            if (list != NULL) {
                status = TPipe_MCP_resourceSubscriptionManagerList(thread, manager, list, &list_size);
            } else {
                status = TPIPE_ERR_OUT_OF_MEMORY;
            }
        }
        check(status == TPIPE_OK && list != NULL && strcmp(list, "[]") == 0,
              "subscription manager lists an empty subscription set");
        free(list);

        check(TPipe_MCP_resourceSubscriptionManagerSetChangedCallback(thread, manager, 0) == TPIPE_OK,
              "subscription manager clears changed callback");
        check(TPipe_MCP_resourceSubscriptionManagerSetChangedCallback(thread, manager, 999999) == TPIPE_ERR_INVALID_ARGUMENT,
              "subscription manager rejects an unknown callback token");
        check(TPipe_MCP_resourceSubscriptionManagerClose(thread, manager) == TPIPE_OK,
              "subscription manager close route succeeds");
        check(TPipe_MCP_releaseResourceSubscriptionManager(thread, manager) == TPIPE_OK,
              "release resource subscription manager");
    }
    check(TPipe_MCP_releaseBridgeServerHost(thread, host) == TPIPE_OK,
          "release subscription host");
}

static void test_session_manager_and_invalid_session_routes(graal_isolatethread_t* thread) {
    tpipe_handle_t config = TPipe_MCP_createCapabilityConfig(thread, 1, 1, 1, 0, 0);
    tpipe_handle_t capabilities = config == 0
        ? 0
        : TPipe_MCP_capabilityConfigBuildServerCapabilities(thread, config);
    tpipe_handle_t pcp = TPipe_PcpContext_create(thread);
    tpipe_handle_t host = (pcp != 0 && capabilities != 0)
        ? TPipe_MCP_createServerHost(thread, pcp, capabilities, "{\"name\":\"remaining\",\"version\":\"1\"}", 1)
        : 0;
    tpipe_handle_t server = host == 0 ? 0 : TPipe_MCP_serverHostGetServerHandle(thread, host);
    tpipe_handle_t manager = server == 0 ? 0 : TPipe_MCP_createSessionManager(thread, server, pcp, 0);
    check(manager != 0, "create empty session manager for remaining routes");
    if (manager != 0) {
        int client_size = 0;
        int status = TPipe_MCP_sessionManagerGetClientInfoForSession(
            thread, manager, "missing", NULL, &client_size);
        char* client = NULL;
        if (status == TPIPE_OK && client_size > 0) {
            client = (char*)calloc((size_t)client_size, sizeof(char));
            if (client != NULL) {
                status = TPipe_MCP_sessionManagerGetClientInfoForSession(
                    thread, manager, "missing", client, &client_size);
            } else {
                status = TPIPE_ERR_OUT_OF_MEMORY;
            }
        }
        check(status == TPIPE_OK && client != NULL && strcmp(client, "") == 0,
              "session manager returns empty client info for a missing session");
        free(client);
        check(TPipe_MCP_sessionManagerRegisterLifecycleCallbacks(thread, manager, 0, 0) == TPIPE_OK,
              "session manager clears lifecycle callbacks");
        check(TPipe_MCP_sessionManagerRemoveSessionContext(thread, manager, "missing") == TPIPE_OK,
              "session manager removes missing context idempotently");
        check(TPipe_MCP_releaseSessionManager(thread, manager) == TPIPE_OK,
              "release empty session manager");
    }

    int session_size = 0;
    check(TPipe_MCP_serverSessionGetSessionId(thread, 0, NULL, &session_size) == TPIPE_ERR_INVALID_HANDLE,
          "server session id rejects invalid handle");
    check(TPipe_MCP_serverSessionGetClientVersionJson(thread, 0, NULL, &session_size) == TPIPE_ERR_INVALID_HANDLE,
          "server session client version rejects invalid handle");
    check(TPipe_MCP_serverSessionGetClientCapabilitiesJson(thread, 0, NULL, &session_size) == TPIPE_ERR_INVALID_HANDLE,
          "server session client capabilities rejects invalid handle");
    check(TPipe_MCP_serverSessionRequestJson(thread, 0, "{}", NULL, &session_size) == TPIPE_ERR_INVALID_HANDLE,
          "server session request rejects invalid handle");
    check(TPipe_MCP_serverSessionRequestJsonWithOptions(
              thread, 0, "{}", "{}", 0, 0, NULL, &session_size) == TPIPE_ERR_INVALID_HANDLE,
          "server session optioned request rejects invalid handle");
    check(TPipe_MCP_serverSessionNotificationJson(thread, 0, "{}", NULL, 0) == TPIPE_ERR_INVALID_HANDLE,
          "server session notification rejects invalid handle");
    check(TPipe_MCP_serverSessionClose(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "server session close rejects invalid handle");
    check(TPipe_MCP_serverSessionRegisterLifecycleCallbacks(thread, 0, 0, 0) == TPIPE_ERR_INVALID_HANDLE,
          "server session lifecycle registration rejects invalid handle");
    int release_session_status = TPipe_MCP_releaseServerSession(thread, 0);
    check(release_session_status == TPIPE_ERR_NULL_ARGUMENT,
          "release server session rejects a null handle");

    if (host != 0) {
        check(TPipe_MCP_serverHostShutdown(thread, host) == TPIPE_OK,
              "shutdown root server host after session-manager routes");
        check(TPipe_MCP_releaseServerHost(thread, host) == TPIPE_OK,
              "release root server host after session-manager routes");
    }
    if (server != 0) {
        check(TPipe_MCP_releaseServer(thread, server) == TPIPE_OK,
              "release root session-manager server handle");
    }
    if (capabilities != 0) {
        check(TPipe_MCP_releaseServerCapabilities(thread, capabilities) == TPIPE_OK,
              "release root session-manager capabilities");
    }
    if (config != 0) {
        check(TPipe_MCP_releaseCapabilityConfig(thread, config) == TPIPE_OK,
              "release root session-manager capability config");
    }
    if (pcp != 0) {
        check(TPipe_PcpContext_release(thread, pcp) == TPIPE_OK,
              "release root session-manager PCP context");
    }
}

static void test_sampling_and_bridge_dispatch(graal_isolatethread_t* thread) {
    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    check(pipe != 0, "create Pipe for sampling handler route");
    if (pipe != 0) {
        tpipe_handle_t handler = TPipe_MCP_createSamplingHandler(thread, pipe);
        check(handler != 0, "create sampling handler");
        if (handler != 0) {
            const char* request =
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"sampling/create\","
                "\"params\":{\"systemPrompt\":\"Be concise\","
                "\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}],"
                "\"maxTokens\":32,\"temperature\":0.25}}";
            int response_size = 0;
            int status = TPipe_MCP_samplingHandlerHandleSamplingCreate(
                thread, handler, request, NULL, &response_size);
            char* response = NULL;
            if (status == TPIPE_OK && response_size > 0) {
                response = (char*)calloc((size_t)response_size, sizeof(char));
                if (response != NULL) {
                    status = TPipe_MCP_samplingHandlerHandleSamplingCreate(
                        thread, handler, request, response, &response_size);
                } else {
                    status = TPIPE_ERR_OUT_OF_MEMORY;
                }
            }
            check(status == TPIPE_OK && response != NULL && strstr(response, "System: Be concise") != NULL &&
                      strstr(response, "User: hello") != NULL,
                  "sampling handler preserves prompt formatting");
            free(response);
            check(TPipe_MCP_releaseSamplingHandler(thread, handler) == TPIPE_OK,
                  "release sampling handler");
        }
        check(TPipe_Pipe_release(thread, pipe) == TPIPE_OK, "release sampling Pipe");
    }

    check(TPipe_MCP_bridgeMainRun(thread, "{}") == TPIPE_ERR_UNKNOWN,
          "bridge main run rejects non-array arguments");
    check(TPipe_MCP_bridgeMainDispatch(thread, "{}") == TPIPE_ERR_UNKNOWN,
          "bridge main dispatch rejects non-array arguments");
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

    test_pcp_provider_and_json_builder(thread);
    test_bridge_host_routes(thread);
    test_subscription_routes(thread);
    test_session_manager_and_invalid_session_routes(thread);
    test_sampling_and_bridge_dispatch(thread);
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
