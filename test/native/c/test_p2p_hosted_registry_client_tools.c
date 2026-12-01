#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) printf("PASS: %s\n", description);
    else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static int json_call_ok(int status, const char* output) {
    return status == TPIPE_OK && output != NULL && output[0] != '\0';
}

static int contains(const char* output, const char* needle) {
    return output != NULL && strstr(output, needle) != NULL;
}

static int accepted_true(const char* output) {
    return contains(output, "\"accepted\":true") ||
           contains(output, "\"accepted\": true") ||
           (output != NULL && strcmp(output, "{}") == 0);
}

static int accepted_false(const char* output) {
    return contains(output, "\"accepted\":false") ||
           contains(output, "\"accepted\": false");
}

static int empty_array(const char* output) {
    return contains(output, "[]");
}

static int has_registry_name(const char* output) { return contains(output, "registryName"); }
static int has_stats(const char* output) { return contains(output, "stats"); }

static void test_client_routes(graal_isolatethread_t* thread,
                               tpipe_handle_t transport) {
    char output[32768] = {0};
    int size;
    const char* empty_query = "{}";
    const char* empty_request = "{}";

    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_getRegistryInfoJson(
                           thread, transport, "", "", output, &size), output) &&
              has_registry_name(output),
          "hosted registry client registry info");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_searchListingsJson(
                           thread, transport, empty_query, "", "", output, &size), output) &&
              accepted_true(output),
          "hosted registry client search listings");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_getRegistryStatusJson(
                           thread, transport, "", "", output, &size), output) &&
              has_registry_name(output),
          "hosted registry client registry status");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_getSearchFacetsJson(
                           thread, transport, empty_query, "", "", output, &size), output) &&
              accepted_true(output),
          "hosted registry client search facets");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_searchAgentListingsJson(
                           thread, transport, empty_query, "", "", output, &size), output) &&
              accepted_true(output),
          "hosted registry client agent search");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_searchGridNodeListingsJson(
                           thread, transport, empty_query, "", "", output, &size), output) &&
              accepted_true(output),
          "hosted registry client grid-node search");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_searchGridRegistryListingsJson(
                           thread, transport, empty_query, "", "", output, &size), output) &&
              accepted_true(output),
          "hosted registry client grid-registry search");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_getListingJson(
                           thread, transport, "missing-listing", "", "", output, &size), output) &&
              accepted_false(output),
          "hosted registry client get missing listing");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_publishListingJson(
                           thread, transport, empty_request, "", "", output, &size), output) &&
              accepted_false(output),
          "hosted registry client publish default-policy result");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_updateListingJson(
                           thread, transport, empty_request, "", "", output, &size), output) &&
              accepted_false(output),
          "hosted registry client update default-policy result");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_renewListingJson(
                           thread, transport, empty_request, "", "", output, &size), output) &&
              accepted_false(output),
          "hosted registry client renew default-policy result");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_removeListingJson(
                           thread, transport, empty_request, "", "", output, &size), output) &&
              accepted_false(output),
          "hosted registry client remove default-policy result");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_moderateListingJson(
                           thread, transport, empty_request, "", "", output, &size), output) &&
              accepted_false(output),
          "hosted registry client moderate default-policy result");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_listAuditRecordsJson(
                           thread, transport, empty_query, "", "", output, &size), output) &&
              accepted_false(output),
          "hosted registry client audit result");

    memset(output, 0, sizeof(output));
    size = (int)sizeof(output);
    check(json_call_ok(TPipe_P2PHostedRegistryClient_pullListingsToLocalRegistryJson(
                           thread, transport, empty_query, "", "", 1, output, &size), output) &&
              accepted_true(output),
          "hosted registry client pull-to-local result");
}

static void test_tool_routes(graal_isolatethread_t* thread) {
    char output[32768] = {0};
    int size;
    const char* address = "abi-hosted-registry";
    const int tpipe_method = 2;
    const char* empty_query = "{}";
    const char* empty_listing = "{}";

#define TOOL_CALL(description, expression, needle) \
    do { \
        memset(output, 0, sizeof(output)); \
        size = (int)sizeof(output); \
        int tool_status = (expression); \
        check(json_call_ok(tool_status, output) && (needle)(output), (description)); \
    } while (0)

    TOOL_CALL("hosted registry tool status",
              TPipe_P2PHostedRegistryTools_getStatusJson(
                  thread, address, tpipe_method, "", output, &size),
              has_stats);
    TOOL_CALL("hosted registry tool search listings",
              TPipe_P2PHostedRegistryTools_searchListingsJson(
                  thread, address, tpipe_method, empty_query, "", output, &size),
              accepted_true);
    TOOL_CALL("hosted registry tool agent search",
              TPipe_P2PHostedRegistryTools_searchAgentListingsJson(
                  thread, address, tpipe_method, empty_query, "", output, &size),
              accepted_true);
    TOOL_CALL("hosted registry tool facets",
              TPipe_P2PHostedRegistryTools_getFacetsJson(
                  thread, address, tpipe_method, empty_query, "", output, &size),
              accepted_true);
    TOOL_CALL("hosted registry tool get missing listing",
              TPipe_P2PHostedRegistryTools_getListingJson(
                  thread, address, "missing-listing", tpipe_method, "", output, &size),
              accepted_false);
    TOOL_CALL("hosted registry tool trusted grid registries",
              TPipe_P2PHostedRegistryTools_listTrustedGridRegistriesJson(
                  thread, address, tpipe_method, empty_query, "", output, &size),
              empty_array);
    TOOL_CALL("hosted registry tool audit",
              TPipe_P2PHostedRegistryTools_listAuditJson(
                  thread, address, tpipe_method, empty_query, "", output, &size),
              accepted_false);
    TOOL_CALL("hosted registry tool trusted-source status",
              TPipe_P2PHostedRegistryTools_getTrustedSourceStatusJson(
                  thread, output, &size),
              empty_array);
    TOOL_CALL("hosted registry tool publish default-policy result",
              TPipe_P2PHostedRegistryTools_publishListingJson(
                  thread, address, empty_listing, 60, 0, tpipe_method, "", output, &size),
              accepted_false);
    TOOL_CALL("hosted registry tool renew default-policy result",
              TPipe_P2PHostedRegistryTools_renewListingJson(
                  thread, address, "missing-listing", "missing-lease", 60,
                  tpipe_method, "", output, &size),
              accepted_false);
    TOOL_CALL("hosted registry tool remove default-policy result",
              TPipe_P2PHostedRegistryTools_removeListingJson(
                  thread, address, "missing-listing", "missing-lease",
                  tpipe_method, "", output, &size),
              accepted_false);

#undef TOOL_CALL
}

static void test_external_registry_route(graal_isolatethread_t* thread) {
    tpipe_handle_t content = TPipe_Content_create(thread);
    tpipe_handle_t request = TPipe_P2PRequest_create(thread);
    check(content != 0 && request != 0,
          "create request for direct external P2P route");
    if (content == 0 || request == 0) {
        if (request != 0) TPipe_P2PRequest_release(thread, request);
        if (content != 0) TPipe_Content_release(thread, content);
        return;
    }

    const char* rpc_message =
        "{\"protocolVersion\":{\"major\":1,\"minor\":0,\"patch\":0},"
        "\"messageType\":\"REGISTRY_INFO\","
        "\"payloadType\":\"P2PHostedRegistryInfo\",\"payloadJson\":\"{}\"}";
    check(TPipe_Content_setText(thread, content, rpc_message) == TPIPE_OK,
          "set direct external P2P RPC payload");
    check(TPipe_P2PRequest_setPrompt(thread, request, content) == TPIPE_OK,
          "set direct external P2P request prompt");
    check(TPipe_P2PRequest_setTransportJson(
              thread, request,
              "{\"transportMethod\":\"Tpipe\",\"transportAddress\":\"abi-hosted-registry\",\"transportAuthBody\":\"\"}") == TPIPE_OK,
          "set direct external P2P Tpipe transport");

    int64_t response = TPipe_P2PRegistry_externalP2PCall(thread, request);
    /* NativeBridge uses these negative sentinels for this entrypoint; other
     * nonzero signed values may be live handles with the sign bit set. */
    int response_is_error = response == TPIPE_ERR_UNKNOWN ||
                            response == TPIPE_ERR_INVALID_HANDLE ||
                            response == TPIPE_ERR_INVALID_ARGUMENT ||
                            response == TPIPE_ERR_OUT_OF_MEMORY ||
                            response == TPIPE_ERR_FEATURE_DISABLED;
    check(response != 0 && !response_is_error,
          "direct external P2P route returns a response handle");
    if (response != 0 && !response_is_error) {
        tpipe_handle_t response_handle = tpipe_i64_as_u64(response);
        tpipe_handle_t output = TPipe_P2PResponse_getOutput(thread, response_handle);
        check(output != 0, "direct external P2P response contains output");
        if (output != 0) {
            char output_text[4096] = {0};
            int output_size = (int)sizeof(output_text);
            check(TPipe_Content_getText(thread, output, output_text, &output_size) == TPIPE_OK &&
                      contains(output_text, "P2PHostedRegistryInfo") &&
                      contains(output_text, "abi-hosted-registry"),
                  "direct external P2P response preserves RPC payload");
            check(TPipe_Content_release(thread, output) == TPIPE_OK,
                  "release direct external P2P output");
        }
        check(TPipe_P2PResponse_release(thread, response_handle) == TPIPE_OK,
              "release direct external P2P response");
    }
    check(TPipe_P2PRequest_release(thread, request) == TPIPE_OK,
          "release direct external P2P request");
    check(TPipe_Content_release(thread, content) == TPIPE_OK,
          "release direct external P2P prompt");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        tpipe_handle_t registry = TPipe_P2PHostedRegistry_create(
            thread, "abi-hosted-registry", "abi-hosted-registry");
        check(registry != 0, "create hosted registry client target");
        if (registry != 0) {
            tpipe_handle_t registry_transport =
                (tpipe_handle_t)TPipe_P2PHostedRegistry_getTransportHandle(thread, registry);
            check(registry_transport != 0, "get hosted registry transport");
            if (registry_transport != 0) {
                check(TPipe_P2PTransport_setTransportMethod(
                          thread, registry_transport, "Tpipe") == TPIPE_OK,
                      "set hosted registry transport to Tpipe");
                check(TPipe_P2PHostedRegistry_setTransportHandle(
                          thread, registry, registry_transport) == TPIPE_OK,
                      "apply hosted registry transport to target");
                check(TPipe_P2PRegistry_registerAgentHandle(thread, registry) == TPIPE_OK,
                      "register hosted registry in local P2P registry");
                test_client_routes(thread, registry_transport);
                test_tool_routes(thread);
                test_external_registry_route(thread);
                check(TPipe_P2PRegistry_removeAgentHandle(thread, registry) == TPIPE_OK,
                      "remove hosted registry from local P2P registry");
                check(TPipe_P2PTransport_release(thread, registry_transport) == TPIPE_OK,
                      "release hosted registry transport");
            }
            check(TPipe_P2PHostedRegistry_release(thread, registry) == TPIPE_OK,
                  "release hosted registry client target");
        }
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }

    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
