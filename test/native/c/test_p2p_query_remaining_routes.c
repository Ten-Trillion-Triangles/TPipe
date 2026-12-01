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

typedef int (*query_set_route)(graal_isolatethread_t*, tpipe_handle_t, const char*);
typedef int (*query_get_route)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static void round_trip(
    graal_isolatethread_t* thread,
    tpipe_handle_t query,
    query_set_route setter,
    query_get_route getter,
    const char* value,
    const char* description) {
    char output[256] = {0};
    int output_size = (int)sizeof(output);
    int set_status = setter(thread, query, value);
    int get_status = getter(thread, query, output, &output_size);
    char detail[512];
    snprintf(detail, sizeof(detail), "%s (set rc=%d, get rc=%d, value=%s)",
             description, set_status, get_status, output);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK && strcmp(output, value) == 0, detail);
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

    tpipe_handle_t query = TPipe_P2PHostedRegistryQuery_create(thread);
    check(query != 0, "create P2P hosted-registry query");
    if (query != 0) {
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setExactTitle,
                   TPipe_P2PHostedRegistryQuery_getExactTitle, "\"exact title\"", "query exact title");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setTitlePrefix,
                   TPipe_P2PHostedRegistryQuery_getTitlePrefix, "\"prefix\"", "query title prefix");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setCategories,
                   TPipe_P2PHostedRegistryQuery_getCategories, "[\"category\"]", "query categories");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setTags,
                   TPipe_P2PHostedRegistryQuery_getTags, "[\"tag\"]", "query tags");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setSkillOrCapabilityFilters,
                   TPipe_P2PHostedRegistryQuery_getSkillOrCapabilityFilters, "[\"skill\"]", "query skill filters");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setTrustDomainIds,
                   TPipe_P2PHostedRegistryQuery_getTrustDomainIds, "[\"trust\"]", "query trust domains");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setRegistryIds,
                   TPipe_P2PHostedRegistryQuery_getRegistryIds, "[\"registry\"]", "query registry IDs");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setActsAsRegistry,
                   TPipe_P2PHostedRegistryQuery_getActsAsRegistry, "true", "query acts-as-registry");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setHealthyOnly,
                   TPipe_P2PHostedRegistryQuery_getHealthyOnly, "true", "query healthy-only");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setVerifiedOnly,
                   TPipe_P2PHostedRegistryQuery_getVerifiedOnly, "true", "query verified-only");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setCreatedAfterEpochMillis,
                   TPipe_P2PHostedRegistryQuery_getCreatedAfterEpochMillis, "1000", "query created-after");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setCreatedBeforeEpochMillis,
                   TPipe_P2PHostedRegistryQuery_getCreatedBeforeEpochMillis, "2000", "query created-before");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setUpdatedAfterEpochMillis,
                   TPipe_P2PHostedRegistryQuery_getUpdatedAfterEpochMillis, "3000", "query updated-after");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setUpdatedBeforeEpochMillis,
                   TPipe_P2PHostedRegistryQuery_getUpdatedBeforeEpochMillis, "4000", "query updated-before");
        round_trip(thread, query, TPipe_P2PHostedRegistryQuery_setLimit,
                   TPipe_P2PHostedRegistryQuery_getLimit, "12", "query limit");
    }

    if (query != 0) check(TPipe_P2PHostedRegistryQuery_release(thread, query) == TPIPE_OK,
                          "release P2P hosted-registry query");
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
