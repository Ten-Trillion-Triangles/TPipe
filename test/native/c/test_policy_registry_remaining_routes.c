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

typedef int (*json_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*json_setter)(graal_isolatethread_t*, tpipe_handle_t, const char*);

static void round_trip(graal_isolatethread_t* thread,
                       tpipe_handle_t handle,
                       json_setter setter,
                       json_getter getter,
                       const char* value,
                       const char* description) {
    char output[2048] = {0};
    int size = (int)sizeof(output);
    int set_status = setter(thread, handle, value);
    int get_status = getter(thread, handle, output, &size);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK && strcmp(output, value) == 0,
          description);
}

static void test_distribution_policies(graal_isolatethread_t* thread) {
    tpipe_handle_t credentials = TPipe_DistributionGridCredentialPolicy_create(thread);
    check(credentials != 0, "create DistributionGrid credential policy");
    if (credentials != 0) {
        round_trip(thread, credentials,
                   TPipe_DistributionGridCredentialPolicy_setAllowCredentialTransforms,
                   TPipe_DistributionGridCredentialPolicy_getAllowCredentialTransforms,
                   "true", "credential policy allow transforms");
        TPipe_DistributionGridCredentialPolicy_release(thread, credentials);
    }

    tpipe_handle_t tracing = TPipe_DistributionGridTracePolicy_create(thread);
    check(tracing != 0, "create DistributionGrid trace policy");
    if (tracing != 0) {
        round_trip(thread, tracing,
                   TPipe_DistributionGridTracePolicy_setAllowTracePersistence,
                   TPipe_DistributionGridTracePolicy_getAllowTracePersistence,
                   "true", "trace policy allow persistence");
        round_trip(thread, tracing,
                   TPipe_DistributionGridTracePolicy_setRejectNonCompliantNodes,
                   TPipe_DistributionGridTracePolicy_getRejectNonCompliantNodes,
                   "true", "trace policy reject non-compliant nodes");
        TPipe_DistributionGridTracePolicy_release(thread, tracing);
    }
}

static void test_lorebook_aliases(graal_isolatethread_t* thread) {
    tpipe_handle_t lorebook = TPipe_LoreBook_create(thread);
    check(lorebook != 0, "create LoreBook for alias route");
    if (lorebook != 0) {
        round_trip(thread, lorebook, TPipe_LoreBook_setAliasKeys,
                   TPipe_LoreBook_getAliasKeys, "[\"alias-a\",\"alias-b\"]",
                   "LoreBook alias keys round-trip");
        TPipe_LoreBook_release(thread, lorebook);
    }
}

static void test_request_templates(graal_isolatethread_t* thread) {
    tpipe_handle_t templates = TPipe_P2PRegistry_getRequestTemplatesHandle(thread);
    check(templates != 0, "get P2P request template map");
    if (templates != 0) {
        TPipe_P2PRegistry_requestTemplatesClear(thread, templates);
        const char* request_json =
            "{\"prompt\":{\"text\":\"hi\"},"
            "\"transport\":{\"transportMethod\":\"Tpipe\",\"transportAddress\":\"\",\"transportAuthBody\":\"\"},"
            "\"contextExplanationMessage\":\"\",\"authBody\":\"\"}";
        check(TPipe_P2PRegistry_requestTemplatesPutStringJson(
                  thread, templates, "abi-template", request_json) == TPIPE_OK,
              "put string P2P request template");
        char output[2048] = {0};
        int size = (int)sizeof(output);
        check(TPipe_P2PRegistry_requestTemplatesGetStringJson(
                  thread, templates, "abi-template", output, &size) == TPIPE_OK &&
              strstr(output, "transport") != NULL,
              "get string P2P request template");
        check(TPipe_P2PRegistry_requestTemplatesRemoveString(
                  thread, templates, "abi-template") == 1,
              "remove string P2P request template");

        tpipe_handle_t key_handle = TPipe_AgentRequest_create(thread);
        tpipe_handle_t value_handle = TPipe_P2PRequest_create(thread);
        check(key_handle != 0 && value_handle != 0,
              "create opaque request-template key and value handles");
        if (key_handle != 0 && value_handle != 0) {
            check(TPipe_P2PRegistry_requestTemplatesPutKeyHandle(
                      thread, templates, key_handle, value_handle) == TPIPE_OK,
                  "put opaque P2P request template");
            tpipe_handle_t fetched = TPipe_P2PRegistry_requestTemplatesGetKeyHandle(
                thread, templates, key_handle);
            check(fetched == value_handle,
                  "get opaque P2P request template by key handle");
            if (fetched != 0 && fetched != value_handle) {
                check(TPipe_P2PRequest_release(thread, fetched) == TPIPE_OK,
                      "release distinct fetched request-template handle");
            }
            check(TPipe_P2PRegistry_requestTemplatesRemoveKeyHandle(
                      thread, templates, key_handle) == 1,
                  "remove opaque P2P request template");
        }
        if (value_handle != 0) TPipe_P2PRequest_release(thread, value_handle);
        if (key_handle != 0) TPipe_AgentRequest_release(thread, key_handle);
        TPipe_P2PRegistry_requestTemplatesRelease(thread, templates);
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;
    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        test_distribution_policies(thread);
        test_lorebook_aliases(thread);
        test_request_templates(thread);
        check(TPipe_ContextLock_isKeyLockedSuspend(thread, "abi-never-locked", 1) == 0,
              "ContextLock unlocked-key suspend query");

        check(TPipe_TraceServerRegistry_useInMemoryStore(thread, 8) == TPIPE_OK,
              "configure TraceServer registry for scope route");
        tpipe_handle_t scope = TPipe_TraceServerRegistry_getBroadcastScope(thread);
        check(scope != 0, "get TraceServer broadcast scope");
        if (scope != 0) {
        check(TPipe_TraceServerCoroutineScope_cancel(thread, scope) == TPIPE_OK,
                  "cancel TraceServer coroutine scope");
            check(TPipe_TraceServerCoroutineScope_isActive(thread, scope) == 0,
                  "TraceServer coroutine scope inactive after cancel");
            check(TPipe_TraceServerCoroutineScope_release(thread, scope) == TPIPE_OK,
                  "release TraceServer coroutine scope");
        }
        check(TPipe_MetadataBank_clear(thread) == TPIPE_OK &&
              TPipe_MetadataBank_setMetaSuspendJson(
                  thread, "abi-policy-meta", "{\"seed\":1}") == TPIPE_OK &&
              TPipe_MetadataBank_emplaceJson(
                  thread, "abi-policy-meta", "{\"value\":2}") == TPIPE_OK &&
              TPipe_MetadataBank_swapMeta(thread, "abi-policy-meta") == TPIPE_OK,
              "MetadataBank suspend-set, emplace, and swap");
        check(TPipe_ContextBank_clearBankedContext(thread) == TPIPE_OK,
              "clear ContextBank banked context");
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
