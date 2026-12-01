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

static int read_string(
    int (*route)(graal_isolatethread_t*, tpipe_handle_t, char*, int*),
    graal_isolatethread_t* thread,
    tpipe_handle_t junction,
    char* output,
    int capacity) {
    int size = capacity;
    return route(thread, junction, output, &size);
}

static int read_binding_role_name(
    graal_isolatethread_t* thread,
    tpipe_handle_t junction,
    int slot,
    char* output,
    int capacity) {
    int size = capacity;
    return TPipe_Junction_getBindingRoleName(thread, junction, slot, output, &size);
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

    tpipe_handle_t junction = TPipe_Junction_create(thread);
    tpipe_handle_t components[5] = {
        TPipe_P2PInterface_create(thread),
        TPipe_P2PInterface_create(thread),
        TPipe_P2PInterface_create(thread),
        TPipe_P2PInterface_create(thread),
        TPipe_P2PInterface_create(thread),
    };
    check(junction != 0, "create Junction for remaining routes");
    check(components[0] != 0 && components[1] != 0 && components[2] != 0 &&
              components[3] != 0 && components[4] != 0,
          "create distinct P2P components for Junction bindings");
    if (junction == 0 || components[0] == 0 || components[1] == 0 || components[2] == 0 ||
        components[3] == 0 || components[4] == 0) {
        for (int index = 0; index < 5; ++index) {
            if (components[index] != 0) TPipe_P2PInterface_release(thread, components[index]);
        }
        if (junction != 0) TPipe_Junction_release(thread, junction);
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    const char* component_names[5] = {"planner", "actor", "verifier", "adjuster", "output"};
    for (int index = 0; index < 5; ++index) {
        char description[512];
        snprintf(description, sizeof(description),
                 "{\"agentName\":\"%s\",\"agentDescription\":\"ABI fixture component\","
                 "\"transport\":{},\"requiresAuth\":false,\"usesConverse\":false,"
                 "\"allowsAgentDuplication\":false,\"allowsCustomContext\":true,"
                 "\"allowsCustomAgentJson\":false,\"recordsInteractionContext\":true,"
                 "\"recordsPromptContent\":true,\"allowsExternalContext\":false,"
                 "\"contextProtocol\":\"pcp\"}", component_names[index]);
        check(TPipe_P2PInterface_setP2pDescriptionJson(
                  thread, components[index], description) == TPIPE_OK,
              "set unique P2P component descriptor");
    }

    check(TPipe_Junction_setPlannerHandle(thread, junction, components[0], NULL, NULL) == TPIPE_OK,
          "set planner component handle");
    check(TPipe_Junction_setActorHandle(thread, junction, components[1], NULL, NULL) == TPIPE_OK,
          "set actor component handle");
    check(TPipe_Junction_setVerifierHandle(thread, junction, components[2], NULL, NULL) == TPIPE_OK,
          "set verifier component handle");
    check(TPipe_Junction_setAdjusterHandle(thread, junction, components[3], NULL, NULL) == TPIPE_OK,
          "set adjuster component handle");
    check(TPipe_Junction_setOutputHandlerHandle(thread, junction, components[4], NULL, NULL) == TPIPE_OK,
          "set output component handle");

    const char* binding_json =
        "{\"roleName\":\"json-role\",\"kind\":\"PARTICIPANT\",\"weight\":2.5}";
    check(TPipe_Junction_setPlannerBindingJson(thread, junction, binding_json) == TPIPE_OK,
          "set planner binding JSON");
    check(TPipe_Junction_setActorBindingJson(thread, junction, binding_json) == TPIPE_OK,
          "set actor binding JSON");
    check(TPipe_Junction_setVerifierBindingJson(thread, junction, binding_json) == TPIPE_OK,
          "set verifier binding JSON");
    check(TPipe_Junction_setAdjusterBindingJson(thread, junction, binding_json) == TPIPE_OK,
          "set adjuster binding JSON");
    check(TPipe_Junction_setOutputBindingJson(thread, junction, binding_json) == TPIPE_OK,
          "set output binding JSON");
    char role_name[128] = {0};
    check(read_binding_role_name(thread, junction, 1, role_name, (int)sizeof(role_name)) == TPIPE_OK &&
              strcmp(role_name, "json-role") == 0,
          "read JSON binding role name");

    check(TPipe_Junction_setWorkflowStateRecipe(thread, junction, 0) == TPIPE_OK,
          "set workflow-state recipe");
    check(TPipe_Junction_setWorkflowStateHandoffOnly(thread, junction, 1) == TPIPE_OK,
          "set workflow-state handoff flag");
    check(TPipe_Junction_setWorkflowStateRepeatRequested(thread, junction, 1) == TPIPE_OK,
          "set workflow-state repeat flag");
    check(TPipe_Junction_setWorkflowStatePhaseOrderJson(
              thread, junction, "[\"PLAN\",\"VOTE\",\"OUTPUT\"]") == TPIPE_OK,
          "set workflow-state phase order JSON");
    check(TPipe_Junction_setWorkflowStateActText(thread, junction, "act text") == TPIPE_OK,
          "set workflow-state act text");
    check(TPipe_Junction_setWorkflowStateVerifyText(thread, junction, "verify text") == TPIPE_OK,
          "set workflow-state verify text");
    check(TPipe_Junction_setWorkflowStateAdjustText(thread, junction, "adjust text") == TPIPE_OK,
          "set workflow-state adjust text");

    check(TPipe_Junction_setDiscussionDecisionDecision(thread, junction, "accept") == TPIPE_OK,
          "set discussion decision text");
    check(TPipe_Junction_setDiscussionDecisionStrategy(thread, junction, 0) == TPIPE_OK,
          "set discussion decision strategy");
    check(TPipe_Junction_setDiscussionDecisionModeratorNotes(thread, junction, "moderator note") == TPIPE_OK,
          "set discussion moderator notes");
    char decision[128] = {0};
    check(read_string(TPipe_Junction_getDiscussionDecisionDecision, thread, junction,
                      decision, (int)sizeof(decision)) == TPIPE_OK &&
              strcmp(decision, "accept") == 0,
          "read discussion decision text");
    char strategy[128] = {0};
    check(read_string(TPipe_Junction_getDiscussionDecisionStrategy, thread, junction,
                      strategy, (int)sizeof(strategy)) == TPIPE_OK &&
              strlen(strategy) > 0,
          "read discussion decision strategy");
    char notes[128] = {0};
    check(read_string(TPipe_Junction_getDiscussionDecisionModeratorNotes, thread, junction,
                      notes, (int)sizeof(notes)) == TPIPE_OK &&
              strcmp(notes, "moderator note") == 0,
          "read discussion moderator notes");

    check(TPipe_Junction_setDiscussionDecisionParticipantOpinionsJson(
              thread, junction,
              "{\"participant1\":{\"participantName\":\"participant1\","
              "\"opinion\":\"old opinion\",\"vote\":\"old vote\","
              "\"confidence\":0.25,\"reasoning\":\"old reasoning\","
              "\"rawOutput\":\"old raw\",\"roundNumber\":1}}") == TPIPE_OK,
          "seed participant opinion map");
    check(TPipe_Junction_setParticipantOpinionParticipantName(
              thread, junction, "participant1", "participant display") == TPIPE_OK,
          "set participant opinion display name");
    check(TPipe_Junction_setParticipantOpinionVote(
              thread, junction, "participant1", "approve") == TPIPE_OK,
          "set participant opinion vote");
    check(TPipe_Junction_setParticipantOpinionConfidence(
              thread, junction, "participant1", 0.875) == TPIPE_OK,
          "set participant opinion confidence");
    check(TPipe_Junction_setParticipantOpinionReasoning(
              thread, junction, "participant1", "new reasoning") == TPIPE_OK,
          "set participant opinion reasoning");
    check(TPipe_Junction_setParticipantOpinionRawOutput(
              thread, junction, "participant1", "new raw") == TPIPE_OK,
          "set participant opinion raw output");

    check(TPipe_Junction_setDiscussionDecisionVoteResultsJson(
              thread, junction,
              "[{\"option\":\"approve\",\"weight\":1.0,\"percentage\":50.0,"
              "\"supporters\":[\"participant1\"],\"thresholdMet\":false}]") == TPIPE_OK,
          "seed voting result list");
    check(TPipe_Junction_setVotingResultWeight(thread, junction, 0, 2.0) == TPIPE_OK,
          "set voting-result weight");
    check(TPipe_Junction_setVotingResultPercentage(thread, junction, 0, 87.5) == TPIPE_OK,
          "set voting-result percentage");
    check(TPipe_Junction_setVotingResultSupportersJson(
              thread, junction, 0, "[\"participant display\"]") == TPIPE_OK,
          "set voting-result supporters JSON");
    check(TPipe_Junction_setVotingResultThresholdMet(thread, junction, 0, 1) == TPIPE_OK,
          "set voting-result threshold flag");

    check(TPipe_Junction_release(thread, junction) == TPIPE_OK,
          "release remaining-route Junction");
    for (int index = 0; index < 5; ++index) {
        check(TPipe_P2PInterface_release(thread, components[index]) == TPIPE_OK,
              "release distinct Junction component");
    }
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
