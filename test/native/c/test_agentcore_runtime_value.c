#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_RuntimeValue_normalize, which drives AgentCore's
 * runtime value types (raw responses, command results, and the two host
 * configs) so the C side reproduces the JVM's exact data-class defaults and
 * the AWS CommandExecutionStatus value mapping.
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

static char* read_norm(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_AgentCore_RuntimeValue_normalize(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate normalize output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_AgentCore_RuntimeValue_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read normalize output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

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

    /* rawResponse: full document round-trips through the data class. */
    char* out =
        read_norm(thread,
                  "{\"op\":\"rawResponse\",\"statusCode\":201,\"body\":\"hello\","
                  "\"sessionId\":\"s-1\",\"requestId\":\"r-1\"}",
                  "query rawResponse size");
    if (out != NULL) {
        check(strstr(out, "\"statusCode\":201") != NULL, "rawResponse statusCode round-trips");
        check(strstr(out, "\"body\":\"hello\"") != NULL, "rawResponse body round-trips");
        check(strstr(out, "\"sessionId\":\"s-1\"") != NULL, "rawResponse sessionId round-trips");
        check(strstr(out, "\"requestId\":\"r-1\"") != NULL, "rawResponse requestId round-trips");
        free(out);
    }

    /* commandResult: Completed maps to the AWS getValue() string. */
    out =
        read_norm(thread,
                  "{\"op\":\"commandResult\",\"stdout\":\"out\",\"stderr\":\"err\","
                  "\"exitCode\":0,\"status\":\"Completed\",\"runtimeSessionId\":\"rs-1\"}",
                  "query commandResult size");
    if (out != NULL) {
        check(strstr(out, "\"stdout\":\"out\"") != NULL, "commandResult stdout round-trips");
        check(strstr(out, "\"exitCode\":0") != NULL, "commandResult exitCode round-trips");
        check(strstr(out, "\"status\":\"COMPLETED\"") != NULL, "commandResult Completed maps to COMPLETED");
        free(out);
    }

    /* commandResult: TimedOut + SdkUnknown values; missing exitCode stays null. */
    out =
        read_norm(thread,
                  "{\"op\":\"commandResult\",\"stdout\":\"o\",\"status\":\"TimedOut\"}",
                  "query commandResult TimedOut size");
    if (out != NULL) {
        check(strstr(out, "\"status\":\"TIMED_OUT\"") != NULL, "commandResult TimedOut maps to TIMED_OUT");
        check(strstr(out, "\"exitCode\":null") != NULL, "an omitted exitCode stays null");
        free(out);
    }
    out =
        read_norm(thread,
                  "{\"op\":\"commandResult\",\"stdout\":\"o\",\"status\":\"Mystery\"}",
                  "query commandResult SdkUnknown size");
    if (out != NULL) {
        check(strstr(out, "\"status\":\"Mystery\"") != NULL, "an unknown status keeps its value via SdkUnknown");
        free(out);
    }

    /* runtimeHostConfig: all defaults when nothing is supplied. */
    out = read_norm(thread, "{\"op\":\"runtimeHostConfig\"}",
                    "query runtimeHostConfig defaults size");
    if (out != NULL) {
        check(strstr(out, "\"bindAddress\":\"0.0.0.0\"") != NULL, "host default bindAddress is 0.0.0.0");
        check(strstr(out, "\"port\":8080") != NULL, "host default port is 8080");
        check(strstr(out, "\"invocationPath\":\"/invocations\"") != NULL, "host default invocationPath");
        check(strstr(out, "\"websocketPath\":\"/ws\"") != NULL, "host default websocketPath");
        check(strstr(out, "\"sessionMode\":\"ISOLATED\"") != NULL, "host default sessionMode is ISOLATED");
        check(strstr(out, "\"abortOnClientDisconnect\":true") != NULL, "host default abort flag is true");
        free(out);
    }

    /* runtimeHostConfig: supplied fields override, the rest keep defaults. */
    out =
        read_norm(thread,
                  "{\"op\":\"runtimeHostConfig\",\"port\":9090,\"sessionMode\":\"SHARED\","
                  "\"abortOnClientDisconnect\":false}",
                  "query runtimeHostConfig partial size");
    if (out != NULL) {
        check(strstr(out, "\"port\":9090") != NULL, "the supplied port wins");
        check(strstr(out, "\"sessionMode\":\"SHARED\"") != NULL, "the supplied sessionMode wins");
        check(strstr(out, "\"abortOnClientDisconnect\":false") != NULL, "the supplied abort flag wins");
        check(strstr(out, "\"pingPath\":\"/ping\"") != NULL, "the omitted pingPath keeps its default");
        free(out);
    }

    /* mcpHostConfig: defaults and full override. */
    out = read_norm(thread, "{\"op\":\"mcpHostConfig\"}",
                    "query mcpHostConfig defaults size");
    if (out != NULL) {
        check(strstr(out, "\"port\":8000") != NULL, "mcp default port is 8000");
        check(strstr(out, "\"path\":\"/mcp\"") != NULL, "mcp default path is /mcp");
        check(strstr(out, "\"authKey\":null") != NULL, "mcp default authKey is null");
        free(out);
    }
    out =
        read_norm(thread,
                  "{\"op\":\"mcpHostConfig\",\"bindAddress\":\"127.0.0.1\",\"port\":8001,"
                  "\"path\":\"/mcp\",\"authKey\":\"k-1\"}",
                  "query mcpHostConfig full size");
    if (out != NULL) {
        check(strstr(out, "\"bindAddress\":\"127.0.0.1\"") != NULL, "the supplied mcp bindAddress wins");
        check(strstr(out, "\"authKey\":\"k-1\"") != NULL, "the supplied mcp authKey wins");
        free(out);
    }

    /* unknown op rejects via the route error. */
    int size = 0;
    int rc = TPipe_AgentCore_RuntimeValue_normalize(thread, "{\"op\":\"nope\"}", NULL, &size);
    check(rc == -1, "an unknown op rejects with the route error");

    /* unknown sessionMode rejects via the route error. */
    rc = TPipe_AgentCore_RuntimeValue_normalize(
        thread, "{\"op\":\"runtimeHostConfig\",\"sessionMode\":\"Bogus\"}", NULL, &size);
    check(rc == -1, "an unknown sessionMode rejects with the route error");

    /* null document rejects. */
    rc = TPipe_AgentCore_RuntimeValue_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
