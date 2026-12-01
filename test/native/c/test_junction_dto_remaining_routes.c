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

static int read_string(
    int (*route)(graal_isolatethread_t*, tpipe_handle_t, char*, int*),
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    char* output,
    int capacity) {
    int size = capacity;
    return route(thread, handle, output, &size);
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

    tpipe_handle_t truncation = TPipe_TruncationSettings_create(thread);
    check(truncation != 0, "create TruncationSettings");
    if (truncation != 0) {
        check(TPipe_TruncationSettings_setCountOnlyFirstWordFound(thread, truncation, 1) == TPIPE_OK &&
                  TPipe_TruncationSettings_getCountOnlyFirstWordFound(thread, truncation) == 1,
              "round-trip countOnlyFirstWordFound");
        check(TPipe_TruncationSettings_setCountSubWordsIfSplit(thread, truncation, 1) == TPIPE_OK &&
                  TPipe_TruncationSettings_getCountSubWordsIfSplit(thread, truncation) == 1,
              "round-trip countSubWordsIfSplit");
        check(TPipe_TruncationSettings_setCountSubWordsInFirstWord(thread, truncation, 0) == TPIPE_OK &&
                  TPipe_TruncationSettings_getCountSubWordsInFirstWord(thread, truncation) == 0,
              "round-trip countSubWordsInFirstWord");
        check(TPipe_TruncationSettings_setSplitForNonWordChar(thread, truncation, 0) == TPIPE_OK &&
                  TPipe_TruncationSettings_getSplitForNonWordChar(thread, truncation) == 0,
              "round-trip splitForNonWordChar");
        check(TPipe_TruncationSettings_hasBinaryEncoder(thread, truncation) == 0,
              "binary encoder is initially absent");
        check(TPipe_TruncationSettings_setBinaryEncoderCallback(thread, truncation, 0) == TPIPE_OK &&
                  TPipe_TruncationSettings_hasBinaryEncoder(thread, truncation) == 0,
              "clear binary encoder callback preserves absent state");
    }

    tpipe_handle_t opinion = TPipe_ParticipantOpinion_create(thread);
    check(opinion != 0, "create ParticipantOpinion");
    if (opinion != 0) {
        check(TPipe_ParticipantOpinion_setParticipantName(thread, opinion, "alice") == TPIPE_OK,
              "set ParticipantOpinion participant name");
        check(TPipe_ParticipantOpinion_setOpinion(thread, opinion, "opinion text") == TPIPE_OK,
              "set ParticipantOpinion opinion");
        check(TPipe_ParticipantOpinion_setVote(thread, opinion, "approve") == TPIPE_OK,
              "set ParticipantOpinion vote");
        check(TPipe_ParticipantOpinion_setReasoning(thread, opinion, "reason") == TPIPE_OK,
              "set ParticipantOpinion reasoning");
        check(TPipe_ParticipantOpinion_setRawOutput(thread, opinion, "raw") == TPIPE_OK,
              "set ParticipantOpinion raw output");
        char text[128] = {0};
        check(read_string(TPipe_ParticipantOpinion_getParticipantName, thread, opinion, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "alice") == 0,
              "get ParticipantOpinion participant name");
        check(read_string(TPipe_ParticipantOpinion_getOpinion, thread, opinion, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "opinion text") == 0,
              "get ParticipantOpinion opinion");
        check(read_string(TPipe_ParticipantOpinion_getVote, thread, opinion, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "approve") == 0,
              "get ParticipantOpinion vote");
        check(read_string(TPipe_ParticipantOpinion_getReasoning, thread, opinion, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "reason") == 0,
              "get ParticipantOpinion reasoning");
        check(read_string(TPipe_ParticipantOpinion_getRawOutput, thread, opinion, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "raw") == 0,
              "get ParticipantOpinion raw output");
    }

    tpipe_handle_t phase = TPipe_JunctionWorkflowPhaseResult_create(thread);
    check(phase != 0, "create JunctionWorkflowPhaseResult");
    if (phase != 0) {
        check(TPipe_JunctionWorkflowPhaseResult_setParticipantName(thread, phase, "alice") == TPIPE_OK,
              "set phase participant name");
        check(TPipe_JunctionWorkflowPhaseResult_setText(thread, phase, "phase text") == TPIPE_OK,
              "set phase text");
        check(TPipe_JunctionWorkflowPhaseResult_setInstructions(thread, phase, "instructions") == TPIPE_OK,
              "set phase instructions");
        check(TPipe_JunctionWorkflowPhaseResult_setNotes(thread, phase, "notes") == TPIPE_OK,
              "set phase notes");
        check(TPipe_JunctionWorkflowPhaseResult_setRawOutput(thread, phase, "raw phase") == TPIPE_OK,
              "set phase raw output");
        check(TPipe_JunctionWorkflowPhaseResult_setRepeatRequested(thread, phase, 1) == TPIPE_OK,
              "set phase repeat requested");
        check(TPipe_JunctionWorkflowPhaseResult_setTerminateRequested(thread, phase, 1) == TPIPE_OK,
              "set phase terminate requested");
        char text[128] = {0};
        check(read_string(TPipe_JunctionWorkflowPhaseResult_getParticipantName, thread, phase, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "alice") == 0,
              "get phase participant name");
        check(read_string(TPipe_JunctionWorkflowPhaseResult_getText, thread, phase, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "phase text") == 0,
              "get phase text");
        check(read_string(TPipe_JunctionWorkflowPhaseResult_getInstructions, thread, phase, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "instructions") == 0,
              "get phase instructions");
        check(read_string(TPipe_JunctionWorkflowPhaseResult_getNotes, thread, phase, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "notes") == 0,
              "get phase notes");
        check(read_string(TPipe_JunctionWorkflowPhaseResult_getRawOutput, thread, phase, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "raw phase") == 0,
              "get phase raw output");
        check(TPipe_JunctionWorkflowPhaseResult_isRepeatRequested(thread, phase) == 1,
              "get phase repeat requested");
        check(TPipe_JunctionWorkflowPhaseResult_isTerminateRequested(thread, phase) == 1,
              "get phase terminate requested");
    }

    tpipe_handle_t outcome = TPipe_JunctionWorkflowOutcome_create(thread);
    check(outcome != 0, "create JunctionWorkflowOutcome");
    if (outcome != 0) {
        check(TPipe_JunctionWorkflowOutcome_setTopic(thread, outcome, "topic") == TPIPE_OK,
              "set workflow outcome topic");
        check(TPipe_JunctionWorkflowOutcome_setFinalText(thread, outcome, "final") == TPIPE_OK,
              "set workflow outcome final text");
        check(TPipe_JunctionWorkflowOutcome_setNotes(thread, outcome, "outcome notes") == TPIPE_OK,
              "set workflow outcome notes");
        check(TPipe_JunctionWorkflowOutcome_setHandoffOnly(thread, outcome, 1) == TPIPE_OK,
              "set workflow outcome handoff flag");
        char text[128] = {0};
        check(read_string(TPipe_JunctionWorkflowOutcome_getTopic, thread, outcome, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "topic") == 0,
              "get workflow outcome topic");
        check(read_string(TPipe_JunctionWorkflowOutcome_getFinalText, thread, outcome, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "final") == 0,
              "get workflow outcome final text");
        check(read_string(TPipe_JunctionWorkflowOutcome_getNotes, thread, outcome, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "outcome notes") == 0,
              "get workflow outcome notes");
        check(TPipe_JunctionWorkflowOutcome_isHandoffOnly(thread, outcome) == 1,
              "get workflow outcome handoff flag");
    }

    tpipe_handle_t decision = TPipe_DiscussionDecision_create(thread);
    check(decision != 0, "create DiscussionDecision");
    if (decision != 0) {
        check(TPipe_DiscussionDecision_setTopic(thread, decision, "decision topic") == TPIPE_OK,
              "set discussion decision topic");
        check(TPipe_DiscussionDecision_setDecision(thread, decision, "approve") == TPIPE_OK,
              "set discussion decision text");
        check(TPipe_DiscussionDecision_setModeratorNotes(thread, decision, "moderator") == TPIPE_OK,
              "set discussion decision moderator notes");
        char text[128] = {0};
        check(read_string(TPipe_DiscussionDecision_getTopic, thread, decision, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "decision topic") == 0,
              "get discussion decision topic");
        check(read_string(TPipe_DiscussionDecision_getDecision, thread, decision, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "approve") == 0,
              "get discussion decision text");
        check(read_string(TPipe_DiscussionDecision_getModeratorNotes, thread, decision, text, sizeof(text)) == TPIPE_OK &&
                  strcmp(text, "moderator") == 0,
              "get discussion decision moderator notes");
    }

    tpipe_handle_t junction = TPipe_Junction_create(thread);
    check(junction != 0, "create Junction for memory policy");
    tpipe_handle_t memory_policy = junction == 0
        ? 0
        : TPipe_Junction_getJunctionMemoryPolicyHandle(thread, junction);
    check(memory_policy != 0, "get Junction memory policy handle");
    if (memory_policy != 0) {
        char value[64] = {0};
        int value_size = (int)sizeof(value);
        check(TPipe_JunctionMemoryPolicy_setSafetyReserveTokens(thread, memory_policy, "321") == TPIPE_OK &&
                  TPipe_JunctionMemoryPolicy_getSafetyReserveTokens(thread, memory_policy, value, &value_size) == TPIPE_OK &&
                  strcmp(value, "321") == 0,
              "round-trip memory safety reserve");
        value_size = (int)sizeof(value);
        check(TPipe_JunctionMemoryPolicy_setMinimumCriticalBudget(thread, memory_policy, "432") == TPIPE_OK &&
                  TPipe_JunctionMemoryPolicy_getMinimumCriticalBudget(thread, memory_policy, value, &value_size) == TPIPE_OK &&
                  strcmp(value, "432") == 0,
              "round-trip memory minimum critical budget");
        value_size = (int)sizeof(value);
        check(TPipe_JunctionMemoryPolicy_setMinimumRecentBudget(thread, memory_policy, "543") == TPIPE_OK &&
                  TPipe_JunctionMemoryPolicy_getMinimumRecentBudget(thread, memory_policy, value, &value_size) == TPIPE_OK &&
                  strcmp(value, "543") == 0,
              "round-trip memory minimum recent budget");
        value_size = (int)sizeof(value);
        check(TPipe_JunctionMemoryPolicy_setRecentDiscussionEntries(thread, memory_policy, "5") == TPIPE_OK &&
                  TPipe_JunctionMemoryPolicy_getRecentDiscussionEntries(thread, memory_policy, value, &value_size) == TPIPE_OK &&
                  strcmp(value, "5") == 0,
              "round-trip memory recent discussion entries");
        value_size = (int)sizeof(value);
        check(TPipe_JunctionMemoryPolicy_setRecentOpinionCount(thread, memory_policy, "6") == TPIPE_OK &&
                  TPipe_JunctionMemoryPolicy_getRecentOpinionCount(thread, memory_policy, value, &value_size) == TPIPE_OK &&
                  strcmp(value, "6") == 0,
              "round-trip memory recent opinion count");
        value_size = (int)sizeof(value);
        check(TPipe_JunctionMemoryPolicy_setRecentPhaseResultCount(thread, memory_policy, "7") == TPIPE_OK &&
                  TPipe_JunctionMemoryPolicy_getRecentPhaseResultCount(thread, memory_policy, value, &value_size) == TPIPE_OK &&
                  strcmp(value, "7") == 0,
              "round-trip memory recent phase-result count");
    }

    if (junction != 0) check(TPipe_Junction_release(thread, junction) == TPIPE_OK,
                             "release Junction memory-policy owner");
    if (decision != 0) check(TPipe_DiscussionDecision_release(thread, decision) == TPIPE_OK,
                             "release DiscussionDecision");
    if (outcome != 0) check(TPipe_JunctionWorkflowOutcome_release(thread, outcome) == TPIPE_OK,
                            "release JunctionWorkflowOutcome");
    if (phase != 0) check(TPipe_JunctionWorkflowPhaseResult_release(thread, phase) == TPIPE_OK,
                          "release JunctionWorkflowPhaseResult");
    if (opinion != 0) check(TPipe_ParticipantOpinion_release(thread, opinion) == TPIPE_OK,
                            "release ParticipantOpinion");
    if (truncation != 0) check(TPipe_TruncationSettings_release(thread, truncation) == TPIPE_OK,
                               "release TruncationSettings");

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
