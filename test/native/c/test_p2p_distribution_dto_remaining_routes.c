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
    char output[256] = {0};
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

    tpipe_handle_t imported = TPipe_P2PTrustedImportedAgentInfo_create(thread);
    check(imported != 0, "create trusted imported-agent info");
    if (imported != 0) {
        round_trip(thread, imported, TPipe_P2PTrustedImportedAgentInfo_setAgentName,
                   TPipe_P2PTrustedImportedAgentInfo_getAgentName, "\"agent\"", "imported agent name");
        round_trip(thread, imported, TPipe_P2PTrustedImportedAgentInfo_setAttestationRef,
                   TPipe_P2PTrustedImportedAgentInfo_getAttestationRef, "\"attestation\"", "imported attestation ref");
        round_trip(thread, imported, TPipe_P2PTrustedImportedAgentInfo_setSourceId,
                   TPipe_P2PTrustedImportedAgentInfo_getSourceId, "\"source-id\"", "imported source ID");
        round_trip(thread, imported, TPipe_P2PTrustedImportedAgentInfo_setSourceLabel,
                   TPipe_P2PTrustedImportedAgentInfo_getSourceLabel, "\"source label\"", "imported source label");
    }

    tpipe_handle_t status = TPipe_P2PTrustedRegistrySourceStatus_create(thread);
    check(status != 0, "create trusted registry source status");
    if (status != 0) {
        round_trip(thread, status, TPipe_P2PTrustedRegistrySourceStatus_setSourceId,
                   TPipe_P2PTrustedRegistrySourceStatus_getSourceId, "\"source-id\"", "source status source ID");
        round_trip(thread, status, TPipe_P2PTrustedRegistrySourceStatus_setLastPullAttemptEpochMillis,
                   TPipe_P2PTrustedRegistrySourceStatus_getLastPullAttemptEpochMillis, "1000", "source status last pull attempt");
        round_trip(thread, status, TPipe_P2PTrustedRegistrySourceStatus_setLastSuccessfulPullEpochMillis,
                   TPipe_P2PTrustedRegistrySourceStatus_getLastSuccessfulPullEpochMillis, "900", "source status last successful pull");
        round_trip(thread, status, TPipe_P2PTrustedRegistrySourceStatus_setCollisionCount,
                   TPipe_P2PTrustedRegistrySourceStatus_getCollisionCount, "2", "source status collision count");
    }

    tpipe_handle_t session_ref = TPipe_DistributionGridSessionRef_create(thread);
    check(session_ref != 0, "create DistributionGrid session reference");
    if (session_ref != 0) {
        round_trip(thread, session_ref, TPipe_DistributionGridSessionRef_setRegistryId,
                   TPipe_DistributionGridSessionRef_getRegistryId, "\"registry\"", "session reference registry ID");
        round_trip(thread, session_ref, TPipe_DistributionGridSessionRef_setRequesterNodeId,
                   TPipe_DistributionGridSessionRef_getRequesterNodeId, "\"requester\"", "session reference requester node");
        round_trip(thread, session_ref, TPipe_DistributionGridSessionRef_setResponderNodeId,
                   TPipe_DistributionGridSessionRef_getResponderNodeId, "\"responder\"", "session reference responder node");
    }

    tpipe_handle_t listing = TPipe_DistributionGridPublicListingOptions_create(thread);
    check(listing != 0, "create public listing options");
    if (listing != 0) {
        round_trip(thread, listing, TPipe_DistributionGridPublicListingOptions_setSummary,
                   TPipe_DistributionGridPublicListingOptions_getSummary, "\"summary\"", "listing summary");
        round_trip(thread, listing, TPipe_DistributionGridPublicListingOptions_setTags,
                   TPipe_DistributionGridPublicListingOptions_getTags, "[\"tag\"]", "listing tags");
        round_trip(thread, listing, TPipe_DistributionGridPublicListingOptions_setRequestedLeaseSeconds,
                   TPipe_DistributionGridPublicListingOptions_getRequestedLeaseSeconds, "600", "listing requested lease");
        check(TPipe_DistributionGridPublicListingOptions_setTitle(thread, listing, "\"title\"") == TPIPE_OK,
              "set listing title");
    }

    if (listing != 0) check(TPipe_DistributionGridPublicListingOptions_release(thread, listing) == TPIPE_OK,
                            "release public listing options");
    if (session_ref != 0) check(TPipe_DistributionGridSessionRef_release(thread, session_ref) == TPIPE_OK,
                                "release DistributionGrid session reference");
    if (status != 0) check(TPipe_P2PTrustedRegistrySourceStatus_release(thread, status) == TPIPE_OK,
                           "release trusted registry source status");
    if (imported != 0) check(TPipe_P2PTrustedImportedAgentInfo_release(thread, imported) == TPIPE_OK,
                             "release trusted imported-agent info");

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
