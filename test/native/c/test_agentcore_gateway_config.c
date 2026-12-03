#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_GatewayConfig_toMcp, which maps an AgentCore
 * Gateway MCP configuration into its remote-client configuration through
 * AgentCore's own toMcpRemoteClientConfig. The C side reproduces the JVM's
 * exact endpoint, namespace-prefix, and temporal-policy header merging, and
 * confirms the nested McpRemoteClientConfig fields (client name, headers,
 * timeout) survive.
 */

static int checks;
static int failures;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

static char* read_mapped(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_AgentCore_GatewayConfig_toMcp(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate gateway-config output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status = TPipe_AgentCore_GatewayConfig_toMcp(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read gateway-config output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static const char* DOC =
    "{"
    "\"endpoint\":\"https://gateway.aws.us-east-1.amazonaws.com/mcp/agent-core\","
    "\"namespacePrefix\":\"gw__\","
    "\"mcp\":{\"clientName\":\"my-client\",\"requestHeaders\":{\"X-Tenant\":\"t-1\"},\"requestTimeoutMillis\":12345},"
    "\"temporalPolicySession\":\"pol-1\""
    "}";

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    char* mapped = read_mapped(thread, DOC, "query gateway-config mapping size");
    int ok = mapped != NULL;
    if (ok) {
        check(strstr(mapped, "\"endpoint\":\"https://gateway.aws.us-east-1.amazonaws.com/mcp/agent-core\"") != NULL,
              "the mapped config carries the gateway endpoint");
        check(strstr(mapped, "\"clientName\":\"my-client\"") != NULL,
              "the nested client name survives the mapping");
        check(strstr(mapped, "\"X-Tenant\":\"t-1\"") != NULL,
              "the request header survives the mapping");
        check(strstr(mapped, "\"x-amzn-bedrock-agentcore-policy-session-id\":\"pol-1\"") != NULL,
              "the temporal-policy session becomes the request header");
        check(strstr(mapped, "\"namespacePrefix\":\"gw__\"") != NULL,
              "the namespace prefix survives the mapping");
        check(strstr(mapped, "\"requestTimeoutMillis\":12345") != NULL,
              "the long request timeout survives the mapping");
    }
    free(mapped);

    int required = 0;
    int status = TPipe_AgentCore_GatewayConfig_toMcp(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "the mapping rejects a null document");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
