/*
 * C ABI coverage for the MCP client roles (ABI-009).
 *
 * Before this surface existed a native host could SERVE MCP through the
 * TPipe_MCP_* server and bridge families but had no way to CONSUME an MCP
 * server. These checks exercise the consumer side: configuration factories with
 * their JSON round trip, client factories, session introspection, the listing
 * and tool-call routes, PCP binding, and deterministic close/release.
 *
 * Nothing here needs a reachable MCP server. The remote checks deliberately
 * point at a closed loopback port so connect/listTools/callTool fail cleanly
 * with a bounded timeout instead of hanging, and the stdio checks use a command
 * that cannot complete an MCP handshake. The assertions therefore verify the
 * delegation, the error mapping, and the handle lifecycle rather than a live
 * protocol conversation.
 */
#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * The MCP client role declarations are repeated here so this fixture compiles
 * against a header that does not yet carry them. Repeating an identical
 * prototype is valid C, so these lines stay harmless once the header merge
 * lands the declarations.
 */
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

typedef int (*handle_text_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*handle_tool_caller)(graal_isolatethread_t*, tpipe_handle_t, const char*, const char*, char*, int*);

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

/* Read a buffer getter with the two-call NULL/0 size handshake every TPipe_*
 * string-out route uses. Returns NULL when the route fails. */
static char* read_handle_text(
    graal_isolatethread_t* thread,
    handle_text_getter getter,
    tpipe_handle_t handle,
    int* status
) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

/* Same handshake for the tool-call routes, which also take a name and an
 * arguments document. */
static char* read_tool_call_text(
    graal_isolatethread_t* thread,
    handle_tool_caller caller,
    tpipe_handle_t handle,
    const char* name,
    const char* arguments_json,
    int* status
) {
    int required = 0;
    *status = caller(thread, handle, name, arguments_json, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    *status = caller(thread, handle, name, arguments_json, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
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

/* Configuration factories: JSON in, JSON out, validation errors, lifecycle. */
static void test_remote_config(graal_isolatethread_t* thread) {
    const char* document =
        "{\"endpoint\":\"http://127.0.0.1:1/mcp\","
        "\"clientName\":\"abi-remote-client\","
        "\"connectTimeoutMillis\":500,"
        "\"requestTimeoutMillis\":500,"
        "\"socketTimeoutMillis\":500,"
        "\"requestHeaders\":{\"X-Abi-Role\":\"consumer\"}}";

    tpipe_handle_t config = TPipe_MCP_remoteClientConfig_create(thread, document);
    check((int64_t)config > 0, "remote client config factory returns a handle");
    if ((int64_t)config <= 0) {
        return;
    }

    int status = TPIPE_ERR_UNKNOWN;
    char* json = read_handle_text(thread, TPipe_MCP_remoteClientConfig_toJson, config, &status);
    check(status == TPIPE_OK && json != NULL && strstr(json, "\"endpoint\":\"http://127.0.0.1:1/mcp\"") != NULL,
          "remote client config round trip preserves the endpoint");
    check(json != NULL && strstr(json, "\"clientName\":\"abi-remote-client\"") != NULL,
          "remote client config round trip preserves an explicit client name");
    check(json != NULL && strstr(json, "\"requestHeaders\":{\"X-Abi-Role\":\"consumer\"}") != NULL,
          "remote client config round trip preserves request headers");
    check(json != NULL && strstr(json, "\"clientVersion\":\"1.0.0\"") != NULL,
          "remote client config round trip preserves the Kotlin default client version");
    check(json != NULL && strstr(json, "\"namespacePrefix\":null") != NULL,
          "remote client config round trip preserves an unset nullable prefix");
    free(json);

    int small_size = 1;
    char small_buffer[1];
    int small_status = TPipe_MCP_remoteClientConfig_toJson(thread, config, small_buffer, &small_size);
    check(small_status == TPIPE_ERR_BUFFER_TOO_SMALL && small_size > 1,
          "remote client config to JSON reports the required size for a short buffer");

    check(TPipe_MCP_remoteClientConfig_toJson(thread, 0, NULL, &small_size) == TPIPE_ERR_INVALID_HANDLE,
          "remote client config to JSON rejects the null handle");

    tpipe_handle_t unknown_key = TPipe_MCP_remoteClientConfig_create(
        thread, "{\"endpoint\":\"http://127.0.0.1:1/mcp\",\"abiUnknownKey\":1}");
    check(unknown_key == TPIPE_ERR_UNKNOWN,
          "remote client config factory rejects an unknown parameter");

    tpipe_handle_t missing_required = TPipe_MCP_remoteClientConfig_create(
        thread, "{\"clientName\":\"no-endpoint\"}");
    check(missing_required == TPIPE_ERR_UNKNOWN,
          "remote client config factory rejects a document missing the required endpoint");

    tpipe_handle_t null_document = TPipe_MCP_remoteClientConfig_create(thread, NULL);
    check(null_document == TPIPE_ERR_UNKNOWN,
          "remote client config factory rejects a null document");

    tpipe_handle_t empty_document = TPipe_MCP_remoteClientConfig_create(thread, "");
    check(empty_document == TPIPE_ERR_UNKNOWN,
          "remote client config factory rejects an empty document without the endpoint");

    check(TPipe_MCP_remoteClientConfig_release(thread, 0) == TPIPE_ERR_NULL_ARGUMENT,
          "remote client config release rejects the null handle");
    check(TPipe_MCP_remoteClientConfig_release(thread, config) == TPIPE_OK,
          "remote client config release retires the handle");
    check(TPipe_MCP_remoteClientConfig_release(thread, config) == TPIPE_ERR_INVALID_HANDLE,
          "remote client config release rejects a stale handle");
    check(TPipe_MCP_remoteClientConfig_toJson(thread, config, NULL, &small_size) == TPIPE_ERR_INVALID_HANDLE,
          "released remote client config rejects stale access");
}

/* Client factory, session introspection, listing failures, and lifecycle. */
static void test_remote_client(graal_isolatethread_t* thread) {
    const char* document =
        "{\"endpoint\":\"http://127.0.0.1:1/mcp\","
        "\"connectTimeoutMillis\":500,"
        "\"requestTimeoutMillis\":500,"
        "\"socketTimeoutMillis\":500}";

    tpipe_handle_t config = TPipe_MCP_remoteClientConfig_create(thread, document);
    check((int64_t)config > 0, "remote client config for the client checks is created");
    if ((int64_t)config <= 0) {
        return;
    }

    check((int64_t)TPipe_MCP_remoteClient_create(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "remote client factory rejects the null configuration handle");
    check((int64_t)TPipe_MCP_remoteClient_create(thread, 424242L) == TPIPE_ERR_INVALID_HANDLE,
          "remote client factory rejects an unknown configuration handle");

    tpipe_handle_t client = TPipe_MCP_remoteClient_create(thread, config);
    check((int64_t)client > 0, "remote client factory returns a handle");
    if ((int64_t)client <= 0) {
        TPipe_MCP_remoteClientConfig_release(thread, config);
        return;
    }

    check((int64_t)TPipe_MCP_remoteClient_create(thread, client) == TPIPE_ERR_INVALID_HANDLE,
          "remote client factory rejects a handle of another kind");

    int status = TPIPE_ERR_UNKNOWN;
    char* session_id = read_handle_text(thread, TPipe_MCP_remoteClient_sessionId, client, &status);
    check(status == TPIPE_OK && session_id != NULL && strcmp(session_id, "null") == 0,
          "remote client session id reports the ABI null literal before connect");
    free(session_id);

    char* config_json = read_handle_text(thread, TPipe_MCP_remoteClientConfig_toJson, config, &status);
    check(status == TPIPE_OK && config_json != NULL && strstr(config_json, "127.0.0.1:1/mcp") != NULL,
          "remote client retains its configuration while the client is alive");
    free(config_json);

    check(TPipe_MCP_remoteClientConfig_toJson(thread, client, NULL, &status) == TPIPE_ERR_INVALID_HANDLE,
          "remote client handle is not accepted where a configuration handle is required");

    check(TPipe_MCP_remoteClient_connect(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "remote client connect rejects the null handle");

    int connect_status = TPipe_MCP_remoteClient_connect(thread, client);
    check(connect_status != TPIPE_OK,
          "remote client connect fails against an unreachable endpoint");

    char* tools = read_handle_text(thread, TPipe_MCP_remoteClient_listTools, client, &status);
    check(tools == NULL && status != TPIPE_OK,
          "remote client list tools fails without a live server");
    free(tools);

    char* resources = read_handle_text(thread, TPipe_MCP_remoteClient_listResources, client, &status);
    check(resources == NULL && status != TPIPE_OK,
          "remote client list resources fails without a live server");
    free(resources);

    char* prompts = read_handle_text(thread, TPipe_MCP_remoteClient_listPrompts, client, &status);
    check(prompts == NULL && status != TPIPE_OK,
          "remote client list prompts fails without a live server");
    free(prompts);

    char* call_result = read_tool_call_text(
        thread, TPipe_MCP_remoteClient_callTool, client, "echo", "{\"text\":\"hello\"}", &status);
    check(call_result == NULL && status != TPIPE_OK,
          "remote client call tool fails without a live server");
    free(call_result);

    char* bad_call = read_tool_call_text(
        thread, TPipe_MCP_remoteClient_callTool, client, "echo", "{\"text\":null}", &status);
    check(bad_call == NULL && status == TPIPE_ERR_UNKNOWN,
          "remote client call tool rejects a null argument value");
    free(bad_call);

    char* object_call = read_tool_call_text(
        thread, TPipe_MCP_remoteClient_callTool, client, "echo", "{\"text\":{\"nested\":1}}", &status);
    check(object_call == NULL && status == TPIPE_ERR_UNKNOWN,
          "remote client call tool rejects a non-scalar argument value");
    free(object_call);

    tpipe_handle_t pcp_context = TPipe_PcpContext_create(thread);
    check((int64_t)pcp_context > 0, "PCP context for the binding checks is created");

    check(TPipe_MCP_remoteClient_bindToolsToPcp(thread, 0, pcp_context) == TPIPE_ERR_INVALID_HANDLE,
          "remote client bind rejects the null client handle");
    check(TPipe_MCP_remoteClient_bindToolsToPcp(thread, client, 0) == TPIPE_ERR_INVALID_HANDLE,
          "remote client bind rejects the null context handle");
    check(TPipe_MCP_remoteClient_bindToolsToPcp(thread, client, config) == TPIPE_ERR_INVALID_HANDLE,
          "remote client bind rejects a configuration handle in place of a context");
    check(TPipe_MCP_remoteClient_bindToolsToPcp(thread, client, pcp_context) != TPIPE_OK,
          "remote client bind fails without a live server");

    check(TPipe_MCP_remoteClient_bindToolsToPcpNamespaced(
              thread, client, pcp_context, "abi__", 1) != TPIPE_OK,
          "remote client namespaced bind fails without a live server");
    check(TPipe_MCP_remoteClient_bindToolsToPcpNamespaced(
              thread, client, pcp_context, NULL, 0) != TPIPE_OK,
          "remote client namespaced bind falls back to the configured prefix");

    check((int64_t)TPipe_MCP_remoteClient_toPcpContext(thread, 0, NULL, 0) == TPIPE_ERR_INVALID_HANDLE,
          "remote client to PCP context rejects the null handle");
    check((int64_t)TPipe_MCP_remoteClient_toPcpContext(thread, client, NULL, 0) == TPIPE_ERR_UNKNOWN,
          "remote client to PCP context fails without a live server");
    check((int64_t)TPipe_MCP_remoteClient_toPcpContext(thread, client, "abi__", 1) == TPIPE_ERR_UNKNOWN,
          "remote client namespaced to PCP context fails without a live server");

    check(TPipe_MCP_remoteClient_bindToolsToPcp(thread, config, pcp_context) == TPIPE_ERR_INVALID_HANDLE,
          "remote client routes reject a configuration handle as the client");

    check(TPipe_MCP_remoteClient_close(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "remote client close rejects the null handle");
    check(TPipe_MCP_remoteClient_close(thread, client) == TPIPE_OK,
          "remote client closes an unconnected client cleanly");
    check(TPipe_MCP_remoteClient_close(thread, client) == TPIPE_OK,
          "remote client close stops an unconnected client");
    int repeat_close_status = TPipe_MCP_remoteClient_close(thread, client);
    check(repeat_close_status != TPIPE_ERR_INVALID_HANDLE,
          "remote client close is repeatable without invalidating the handle");

    char* closed_session_id = read_handle_text(thread, TPipe_MCP_remoteClient_sessionId, client, &status);
    check(status == TPIPE_OK && closed_session_id != NULL && strcmp(closed_session_id, "null") == 0,
          "remote client handle remains readable after close and before release");
    free(closed_session_id);

    check(TPipe_MCP_remoteClient_release(thread, 0) == TPIPE_ERR_NULL_ARGUMENT,
          "remote client release rejects the null handle");
    check(TPipe_MCP_remoteClient_release(thread, client) == TPIPE_OK,
          "remote client release retires the handle");
    check(TPipe_MCP_remoteClient_release(thread, client) == TPIPE_ERR_INVALID_HANDLE,
          "remote client release rejects a stale handle");
    check(TPipe_MCP_remoteClient_connect(thread, client) == TPIPE_ERR_INVALID_HANDLE,
          "released remote client rejects stale access");
    check(TPipe_MCP_remoteClient_release(thread, config) == TPIPE_ERR_INVALID_HANDLE,
          "remote client release rejects a configuration handle");

    TPipe_PcpContext_release(thread, pcp_context);
    TPipe_MCP_remoteClientConfig_release(thread, config);
}

/* stdio configuration factories and the local client lifecycle. */
static void test_stdio_client(graal_isolatethread_t* thread) {
    const char* document =
        "{\"command\":[\"/bin/echo\",\"abi-stdio\"],"
        "\"environment\":{\"ABI_ROLE\":\"consumer\"},"
        "\"startupTimeoutMillis\":1000,"
        "\"shutdownTimeoutMillis\":500}";

    tpipe_handle_t config = TPipe_MCP_stdioClientConfig_create(thread, document);
    check((int64_t)config > 0, "stdio client config factory returns a handle");
    if ((int64_t)config <= 0) {
        return;
    }

    int status = TPIPE_ERR_UNKNOWN;
    char* json = read_handle_text(thread, TPipe_MCP_stdioClientConfig_toJson, config, &status);
    check(status == TPIPE_OK && json != NULL && strstr(json, "\"command\":[\"/bin/echo\",\"abi-stdio\"]") != NULL,
          "stdio client config round trip preserves the command vector");
    check(json != NULL && strstr(json, "\"ABI_ROLE\":\"consumer\"") != NULL,
          "stdio client config round trip preserves the environment");
    check(json != NULL && strstr(json, "\"clientName\":\"TPipe-MCP-Stdio-Client\"") != NULL,
          "stdio client config round trip preserves the Kotlin default client name");
    check(json != NULL && strstr(json, "\"startupTimeoutMillis\":1000") != NULL,
          "stdio client config round trip preserves the startup timeout");
    free(json);

    tpipe_handle_t empty_command = TPipe_MCP_stdioClientConfig_create(thread, "{\"command\":[]}");
    check(empty_command == TPIPE_ERR_UNKNOWN,
          "stdio client config factory rejects an empty command vector");

    tpipe_handle_t missing_command = TPipe_MCP_stdioClientConfig_create(
        thread, "{\"clientName\":\"no-command\"}");
    check(missing_command == TPIPE_ERR_UNKNOWN,
          "stdio client config factory rejects a document missing the required command");

    tpipe_handle_t bad_timeout = TPipe_MCP_stdioClientConfig_create(
        thread, "{\"command\":[\"/bin/echo\"],\"startupTimeoutMillis\":0}");
    check(bad_timeout == TPIPE_ERR_UNKNOWN,
          "stdio client config factory rejects a non-positive startup timeout");

    tpipe_handle_t directory_config = TPipe_MCP_stdioClientConfig_create(
        thread, "{\"command\":[\"/bin/echo\"],\"workingDirectory\":\"/tmp/abi-mcp-client\"}");
    check((int64_t)directory_config > 0, "stdio client config factory accepts a working directory");
    if ((int64_t)directory_config > 0) {
        char* directory_json = read_handle_text(
            thread, TPipe_MCP_stdioClientConfig_toJson, directory_config, &status);
        check(status == TPIPE_OK && directory_json != NULL &&
                  strstr(directory_json, "\"workingDirectory\":\"/tmp/abi-mcp-client\"") != NULL,
              "stdio client config round trip preserves the working directory");
        free(directory_json);
        TPipe_MCP_stdioClientConfig_release(thread, directory_config);
    }

    check((int64_t)TPipe_MCP_stdioClient_create(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "stdio client factory rejects the null configuration handle");

    tpipe_handle_t remote_config = TPipe_MCP_remoteClientConfig_create(
        thread, "{\"endpoint\":\"http://127.0.0.1:1/mcp\"}");
    if ((int64_t)remote_config > 0) {
        check((int64_t)TPipe_MCP_stdioClient_create(thread, remote_config) == TPIPE_ERR_INVALID_HANDLE,
              "stdio client factory rejects a remote configuration handle");
        TPipe_MCP_remoteClientConfig_release(thread, remote_config);
    }

    tpipe_handle_t client = TPipe_MCP_stdioClient_create(thread, config);
    check((int64_t)client > 0, "stdio client factory returns a handle");
    if ((int64_t)client <= 0) {
        TPipe_MCP_stdioClientConfig_release(thread, config);
        return;
    }

    check(TPipe_MCP_stdioClient_connect(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "stdio client connect rejects the null handle");
    check(TPipe_MCP_stdioClient_connect(thread, client) != TPIPE_OK,
          "stdio client connect fails against a process that cannot speak MCP");

    char* tools = read_handle_text(thread, TPipe_MCP_stdioClient_listTools, client, &status);
    check(tools == NULL && status != TPIPE_OK,
          "stdio client list tools fails without a live server");
    free(tools);

    char* call_result = read_tool_call_text(
        thread, TPipe_MCP_stdioClient_callTool, client, "echo", "{\"text\":\"hello\"}", &status);
    check(call_result == NULL && status != TPIPE_OK,
          "stdio client call tool fails without a live server");
    free(call_result);

    char* structured_call = read_tool_call_text(
        thread, TPipe_MCP_stdioClient_callTool, client, "echo", "{\"text\":{\"nested\":1}}", &status);
    check(structured_call == NULL && status != TPIPE_OK,
          "stdio client call tool accepts structured arguments and still fails without a server");
    free(structured_call);

    check(TPipe_MCP_stdioClient_close(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "stdio client close rejects the null handle");
    check(TPipe_MCP_stdioClient_close(thread, client) == TPIPE_OK,
          "stdio client close terminates an unconnected client cleanly");

    check(TPipe_MCP_stdioClient_release(thread, client) == TPIPE_OK,
          "stdio client release retires the handle");
    check(TPipe_MCP_stdioClient_release(thread, client) == TPIPE_ERR_INVALID_HANDLE,
          "stdio client release rejects a stale handle");
    check(TPipe_MCP_stdioClient_connect(thread, client) == TPIPE_ERR_INVALID_HANDLE,
          "released stdio client rejects stale access");
    check(TPipe_MCP_stdioClient_release(thread, config) == TPIPE_ERR_INVALID_HANDLE,
          "stdio client release rejects a configuration handle");

    check(TPipe_MCP_stdioClientConfig_release(thread, 0) == TPIPE_ERR_NULL_ARGUMENT,
          "stdio client config release rejects the null handle");
    check(TPipe_MCP_stdioClientConfig_release(thread, config) == TPIPE_OK,
          "stdio client config release retires the handle");

    tpipe_handle_t missing_executable_config = TPipe_MCP_stdioClientConfig_create(
        thread, "{\"command\":[\"/nonexistent/abi-mcp-server\"],\"startupTimeoutMillis\":1000}");
    if ((int64_t)missing_executable_config > 0) {
        tpipe_handle_t missing_executable_client =
            TPipe_MCP_stdioClient_create(thread, missing_executable_config);
        check((int64_t)missing_executable_client > 0,
              "stdio client factory accepts a configuration for a missing executable");
        if ((int64_t)missing_executable_client > 0) {
            check(TPipe_MCP_stdioClient_connect(thread, missing_executable_client) != TPIPE_OK,
                  "stdio client connect fails when the command cannot be started");
            TPipe_MCP_stdioClient_release(thread, missing_executable_client);
        }
        TPipe_MCP_stdioClientConfig_release(thread, missing_executable_config);
    }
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

    test_remote_config(thread);
    test_remote_client(thread);
    test_stdio_client(thread);
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
