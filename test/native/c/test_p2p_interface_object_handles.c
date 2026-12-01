#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int failures = 0;
static int checks = 0;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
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

    check(TPipe_init(thread, NULL) == 0, "initialize TPipe");
    tpipe_handle_t p2p = TPipe_P2PInterface_create(thread);
    check(p2p != 0, "create standalone P2PInterface");
    check(TPipe_P2PInterface_getP2pDescriptionHandle(thread, p2p) == 0,
          "absent descriptor returns null handle");
    check(TPipe_P2PInterface_getP2pTransportHandle(thread, p2p) == 0,
          "absent transport returns null handle");
    check(TPipe_P2PInterface_getP2pRequirementsHandle(thread, p2p) == 0,
          "absent requirements return null handle");
    check(TPipe_P2PInterface_getPipelineCount(thread, p2p) == 0,
          "empty generic interface exposes zero Pipeline objects");
    check(TPipe_P2PInterface_getPipelineHandleAt(thread, p2p, 0) == 0L,
          "out-of-range Pipeline lookup returns the null handle");
    check(TPipe_P2PInterface_getPipelineHandleAt(thread, p2p, -1) == 0L,
          "negative Pipeline index returns the null handle");

    tpipe_handle_t descriptor = TPipe_P2PDescriptor_create(thread);
    tpipe_handle_t transport = TPipe_P2PTransport_create(thread);
    tpipe_handle_t requirements = TPipe_P2PRequirements_create(thread);
    check(descriptor != 0 && transport != 0 && requirements != 0,
          "create typed P2P data handles");
    if (p2p != 0 && descriptor != 0 && transport != 0 && requirements != 0) {
        check(TPipe_P2PInterface_setP2pDescriptionHandle(thread, p2p, descriptor) == 0,
              "assign descriptor through generic P2P contract");
        check(TPipe_P2PInterface_setP2pTransportHandle(thread, p2p, transport) == 0,
              "assign transport through generic P2P contract");
        check(TPipe_P2PInterface_setP2pRequirementsHandle(thread, p2p, requirements) == 0,
              "assign requirements through generic P2P contract");
        check(TPipe_P2PInterface_getP2pDescriptionHandle(thread, p2p) == descriptor,
              "descriptor getter returns the same live handle");
        check(TPipe_P2PInterface_getP2pTransportHandle(thread, p2p) == transport,
              "transport getter returns the same live handle");
        check(TPipe_P2PInterface_getP2pRequirementsHandle(thread, p2p) == requirements,
              "requirements getter returns the same live handle");

        check(TPipe_P2PDescriptor_setAgentName(thread, descriptor, "mutated-through-handle") == 0,
              "mutate descriptor through its returned handle");
        check(TPipe_P2PTransport_setTransportAddress(thread, transport, "\"memory://live-object\"") == 0,
              "mutate transport through its returned handle");
        check(TPipe_P2PRequirements_setMaxTokens(thread, requirements, 5432) == 0,
              "mutate requirements through its returned handle");

        char json[2048] = {0};
        int json_size = (int)sizeof(json);
        int json_status = TPipe_P2PInterface_getP2pDescriptionJson(thread, p2p, json, &json_size);
        check(json_status == 0 && strstr(json, "mutated-through-handle") != NULL,
              "JSON convenience route observes the same descriptor object");
        check(TPipe_P2PInterface_setP2pDescriptionHandle(thread, p2p, transport) == -2,
              "reject wrong-kind descriptor handle");

        check(TPipe_P2PInterface_release(thread, p2p) == 0,
              "release standalone P2PInterface");
        check(TPipe_P2PDescriptor_release(thread, descriptor) == 0,
              "release descriptor owner handle once");
        check(TPipe_P2PTransport_release(thread, transport) == 0,
              "release transport owner handle once");
        check(TPipe_P2PRequirements_release(thread, requirements) == 0,
              "release requirements owner handle once");
    }

    check(TPipe_shutdown(thread) == 0, "shutdown TPipe");
    check(TPipe_finalize(thread) == 0, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
