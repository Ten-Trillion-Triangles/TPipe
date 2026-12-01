#include "graalvm_abi.h"

#include <stdio.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) fprintf(stderr, "PASS: %s\n", description);
    else {
        fprintf(stderr, "FAIL: %s\n", description);
        failures += 1;
    }
}

static void print_last_error(graal_isolatethread_t* thread, const char* description) {
    const char* error = TPipe_getLastError(thread);
    if (error != NULL && error[0] != '\0') {
        fprintf(stderr, "DETAIL: %s: %s\n", description, error);
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    /* These stdio hosts preserve their JVM EOF contract. The Make target feeds
     * this process /dev/null, so both once and loop modes terminate immediately
     * without an unbounded native call. */
    check(TPipe_P2PStdioHost_runOnce(thread) == TPIPE_OK,
          "P2P stdio host once returns on EOF");
    check(TPipe_P2PStdioHost_runLoop(thread) == TPIPE_OK,
          "P2P stdio host loop returns on EOF");
    check(TPipe_PcpStdioHost_runOnce(thread) == TPIPE_OK,
          "PCP stdio host once returns on EOF");
    check(TPipe_PcpStdioHost_runLoop(thread) == TPIPE_OK,
          "PCP stdio host loop returns on EOF");
    int mcp_stdio_once = TPipe_MCP_stdioHostRunOnce(thread);
    check(mcp_stdio_once == TPIPE_OK, "MCP root stdio host once returns on EOF");
    if (mcp_stdio_once != TPIPE_OK) print_last_error(thread, "MCP root stdio host once");
    int mcp_stdio_loop = TPipe_MCP_stdioHostRunLoop(thread);
    check(mcp_stdio_loop == TPIPE_OK, "MCP root stdio host loop returns on EOF");
    if (mcp_stdio_loop != TPIPE_OK) print_last_error(thread, "MCP root stdio host loop");
    check(TPipe_MCP_rootStdioHostRunOnce(thread) == TPIPE_OK,
          "MCP server root stdio host once returns on EOF");
    check(TPipe_MCP_rootStdioHostRunLoop(thread) == TPIPE_OK,
          "MCP server root stdio host loop returns on EOF");

    tpipe_handle_t capabilities_config =
        TPipe_MCP_createCapabilityConfig(thread, 1, 1, 1, 0, 0);
    tpipe_handle_t capabilities = capabilities_config == 0
        ? 0
        : TPipe_MCP_capabilityConfigBuildServerCapabilities(thread, capabilities_config);
    tpipe_handle_t pcp = TPipe_PcpContext_create(thread);
    tpipe_handle_t host = (pcp != 0 && capabilities != 0)
        ? TPipe_MCP_createServerHost(thread, pcp, capabilities,
                                     "{\"name\":\"host-entrypoint-fixture\",\"version\":\"1\"}", 1)
        : 0;
    check(host != 0, "create MCP server host for stdio entrypoints");
    if (host != 0) {
        check(TPipe_MCP_serverHostRunOnce(thread, host) == TPIPE_OK,
              "MCP server host once returns on EOF");
        check(TPipe_MCP_serverHostRunLoop(thread, host) == TPIPE_OK,
              "MCP server host loop returns on EOF");
        check(TPipe_MCP_serverHostShutdown(thread, host) == TPIPE_OK,
              "shutdown MCP server host");
        check(TPipe_MCP_releaseServerHost(thread, host) == TPIPE_OK,
              "release MCP server host");
    }

    /* HTTP hosts intentionally block while serving. Invalid ports exercise
     * their synchronous validation/error boundary without starting a listener. */
    check(TPipe_MCP_httpHostRun(thread, -1, NULL, 0, "127.0.0.1") != TPIPE_OK,
          "MCP HTTP host rejects invalid port without blocking");
    check(TPipe_MCP_rootHttpHostRun(thread, -1, NULL, 0, "127.0.0.1") != TPIPE_OK,
          "MCP root HTTP host rejects invalid port without blocking");
    check(TPipe_MCP_rootHttpHostRunWithCapabilities(
              thread, -1, capabilities, NULL, 0, "127.0.0.1") != TPIPE_OK,
          "MCP root HTTP capabilities host rejects invalid port without blocking");

    if (pcp != 0) check(TPipe_PcpContext_release(thread, pcp) == TPIPE_OK,
                        "release host fixture PCP context");
    if (capabilities != 0) check(TPipe_MCP_releaseServerCapabilities(thread, capabilities) == TPIPE_OK,
                                 "release host fixture capabilities");
    if (capabilities_config != 0) check(TPipe_MCP_releaseCapabilityConfig(thread, capabilities_config) == TPIPE_OK,
                                        "release host fixture capability config");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    fprintf(stderr, "Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
