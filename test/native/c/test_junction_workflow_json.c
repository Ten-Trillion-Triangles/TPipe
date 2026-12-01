#include "graalvm_abi.h"

#include <ctype.h>
#include <stdio.h>
#include <string.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

typedef int (*junction_json_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*junction_json_setter)(graal_isolatethread_t*, tpipe_handle_t, const char*);

typedef struct {
    const unsigned char* cursor;
} json_cursor;

static void skip_json_whitespace(json_cursor* parser) {
    while (*parser->cursor == ' ' || *parser->cursor == '\t' ||
           *parser->cursor == '\n' || *parser->cursor == '\r') {
        parser->cursor += 1;
    }
}

static int parse_json_string(json_cursor* parser) {
    if (*parser->cursor != '"') {
        return 0;
    }
    parser->cursor += 1;
    while (*parser->cursor != '\0') {
        unsigned char current = *parser->cursor++;
        if (current == '"') {
            return 1;
        }
        if (current < 0x20) {
            return 0;
        }
        if (current != '\\') {
            continue;
        }
        unsigned char escaped = *parser->cursor++;
        if (escaped == '\0') {
            return 0;
        }
        if (escaped == '"' || escaped == '\\' || escaped == '/' ||
            escaped == 'b' || escaped == 'f' || escaped == 'n' ||
            escaped == 'r' || escaped == 't') {
            continue;
        }
        if (escaped != 'u') {
            return 0;
        }
        for (int digit = 0; digit < 4; ++digit) {
            if (*parser->cursor == '\0' || !isxdigit(*parser->cursor)) {
                return 0;
            }
            parser->cursor += 1;
        }
    }
    return 0;
}

static int parse_json_number(json_cursor* parser) {
    if (*parser->cursor == '-') {
        parser->cursor += 1;
    }
    if (*parser->cursor == '0') {
        parser->cursor += 1;
        if (isdigit(*parser->cursor)) {
            return 0;
        }
    } else {
        if (*parser->cursor < '1' || *parser->cursor > '9') {
            return 0;
        }
        do {
            parser->cursor += 1;
        } while (isdigit(*parser->cursor));
    }
    if (*parser->cursor == '.') {
        parser->cursor += 1;
        if (!isdigit(*parser->cursor)) {
            return 0;
        }
        do {
            parser->cursor += 1;
        } while (isdigit(*parser->cursor));
    }
    if (*parser->cursor == 'e' || *parser->cursor == 'E') {
        parser->cursor += 1;
        if (*parser->cursor == '+' || *parser->cursor == '-') {
            parser->cursor += 1;
        }
        if (!isdigit(*parser->cursor)) {
            return 0;
        }
        do {
            parser->cursor += 1;
        } while (isdigit(*parser->cursor));
    }
    return 1;
}

static int parse_json_value(json_cursor* parser, unsigned int depth) {
    if (depth > 128) {
        return 0;
    }
    skip_json_whitespace(parser);
    if (*parser->cursor == '"') {
        return parse_json_string(parser);
    }
    if (*parser->cursor == '{') {
        parser->cursor += 1;
        skip_json_whitespace(parser);
        if (*parser->cursor == '}') {
            parser->cursor += 1;
            return 1;
        }
        while (parse_json_string(parser)) {
            skip_json_whitespace(parser);
            if (*parser->cursor++ != ':') {
                return 0;
            }
            if (!parse_json_value(parser, depth + 1)) {
                return 0;
            }
            skip_json_whitespace(parser);
            if (*parser->cursor == '}') {
                parser->cursor += 1;
                return 1;
            }
            if (*parser->cursor++ != ',') {
                return 0;
            }
            skip_json_whitespace(parser);
        }
        return 0;
    }
    if (*parser->cursor == '[') {
        parser->cursor += 1;
        skip_json_whitespace(parser);
        if (*parser->cursor == ']') {
            parser->cursor += 1;
            return 1;
        }
        while (parse_json_value(parser, depth + 1)) {
            skip_json_whitespace(parser);
            if (*parser->cursor == ']') {
                parser->cursor += 1;
                return 1;
            }
            if (*parser->cursor++ != ',') {
                return 0;
            }
        }
        return 0;
    }
    if (*parser->cursor == '-' || isdigit(*parser->cursor)) {
        return parse_json_number(parser);
    }
    if (strncmp((const char*)parser->cursor, "true", 4) == 0) {
        parser->cursor += 4;
        return 1;
    }
    if (strncmp((const char*)parser->cursor, "false", 5) == 0) {
        parser->cursor += 5;
        return 1;
    }
    if (strncmp((const char*)parser->cursor, "null", 4) == 0) {
        parser->cursor += 4;
        return 1;
    }
    return 0;
}

static int is_valid_json(const char* json) {
    json_cursor parser = {(const unsigned char*)json};
    skip_json_whitespace(&parser);
    if (!parse_json_value(&parser, 0)) {
        return 0;
    }
    skip_json_whitespace(&parser);
    return *parser.cursor == '\0';
}

static void expect_json_fragment(
    graal_isolatethread_t* thread,
    tpipe_handle_t junction,
    junction_json_getter getter,
    const char* fragment,
    const char* description
) {
    char json[8192];
    memset(json, 0, sizeof(json));
    int capacity = (int)sizeof(json);
    int status = getter(thread, junction, json, &capacity);
    if (status != TPIPE_OK) {
        check(0, description);
        return;
    }
    check(strstr(json, fragment) != NULL, description);
    check(is_valid_json(json), "native C-entrypoint output is strict JSON");
}

static void round_trip_json_surface(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    junction_json_getter getter,
    junction_json_setter setter
) {
    char json[8192];
    memset(json, 0, sizeof(json));
    int capacity = (int)sizeof(json);
    int status = getter(thread, handle, json, &capacity);
    check(status == TPIPE_OK, "read JSON getter output for setter round-trip");
    if (status != TPIPE_OK) {
        return;
    }
    check(is_valid_json(json), "round-trip source is strict JSON");
    check(setter(thread, handle, json) == TPIPE_OK, "matching JSON setter accepts its getter output");
}

int main(void) {
    check(is_valid_json("{\"valid\":[true,1,null,\"escaped\\ntext\"]}"),
          "strict JSON validator accepts valid nested JSON");
    check(!is_valid_json("{\"invalid\":\"raw\ncontrol\"}"),
          "strict JSON validator rejects raw control bytes in strings");
    check(!is_valid_json("[true,]"), "strict JSON validator rejects trailing commas");

    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create GraalVM isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_detach_all_threads_and_tear_down_isolate(thread);
        return 1;
    }

    tpipe_handle_t junction = TPipe_Junction_create(thread);
    check(junction != 0, "create Junction for workflow-state JSON probe");
    if (junction != 0) {
        const char* phase_results =
            "[{\"phase\":\"PLAN\",\"cycleNumber\":3,\"participantName\":\"planner\","
            "\"text\":\"phase line\\ncontinued\",\"instructions\":\"tab\\tvalue\","
            "\"passed\":true,\"repeatRequested\":false,\"terminateRequested\":false,"
            "\"notes\":\"control\\u0001value\",\"rawOutput\":\"raw\\rline\"}]";
        const char* round_log = "[\"round\\nline\",\"tab\\tvalue\",\"control\\u0001value\"]";
        const char* decision =
            "{\"topic\":\"topic\\ncontinued\",\"decision\":\"yes\\tindeed\","
            "\"moderatorNotes\":\"note\\u0001control\","
            "\"participantOpinions\":{\"reviewer\\nkey\":{\"participantName\":\"reviewer display\","
            "\"participant\":\"stale alias\","
            "\"opinion\":\"opinion\\ntext\",\"rawOutput\":\"raw opinion\\noutput\",\"confidence\":NaN}},"
            "\"voteResults\":[{\"option\":\"approve\\nchange\",\"weight\":Infinity,\"percentage\":-Infinity,"
            "\"supporters\":[\"supporter\\nname\"]}]}";

        check(TPipe_Junction_setWorkflowStatePhaseResultsJson(thread, junction, phase_results) == TPIPE_OK,
              "set phase results containing JSON-escaped control characters");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStatePhaseResultsJson,
                             "\"text\":\"phase line\\ncontinued\"",
                             "phase-result text is emitted with valid JSON escaping");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStatePhaseResultsJson,
                             "\"notes\":\"control\\u0001value\"",
                             "phase-result control bytes are escaped");
        round_trip_json_surface(thread, junction,
                                TPipe_Junction_getWorkflowStatePhaseResultsJson,
                                TPipe_Junction_setWorkflowStatePhaseResultsJson);
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStatePhaseResultsJson,
                             "\"rawOutput\":\"raw\\rline\"",
                             "phase-result raw output survives JSON round-trip");

        check(TPipe_Junction_setWorkflowStateRoundLogJson(thread, junction, round_log) == TPIPE_OK,
              "set round log containing JSON-escaped control characters");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateRoundLogJson,
                             "round\\nline",
                             "round-log newline is emitted as a JSON escape");
        round_trip_json_surface(thread, junction,
                                TPipe_Junction_getWorkflowStateRoundLogJson,
                                TPipe_Junction_setWorkflowStateRoundLogJson);
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateRoundLogJson,
                             "control\\u0001value",
                             "round-log control bytes survive JSON round-trip");

        check(TPipe_Junction_setWorkflowStateDiscussionDecisionJson(thread, junction, decision) == TPIPE_OK,
              "set discussion decision with nested control characters");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"topic\":\"topic\\ncontinued\"",
                             "decision topic is emitted with valid JSON escaping");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"reviewer\\nkey\":",
                             "participant-opinion map key is emitted with valid JSON escaping");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"opinion\":\"opinion\\ntext\"",
                             "participant-opinion text is emitted with valid JSON escaping");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"rawOutput\":\"raw opinion\\noutput\"",
                             "participant-opinion raw output remains present and escaped");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"participantName\":\"reviewer display\"",
                             "canonical participantName is emitted for model round-trip");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"participant\":\"reviewer display\"",
                             "historical participant alias remains available");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"confidence\":\"NaN\"",
                             "non-finite opinion confidence is encoded as strict JSON");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"weight\":\"Infinity\"",
                             "non-finite vote weight is encoded as strict JSON");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"percentage\":\"-Infinity\"",
                             "non-finite vote percentage is encoded as strict JSON");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"supporter\\nname\"",
                             "vote supporter is emitted with valid JSON escaping");

        char decision_round_trip[8192];
        memset(decision_round_trip, 0, sizeof(decision_round_trip));
        int decision_capacity = (int)sizeof(decision_round_trip);
        check(TPipe_Junction_getWorkflowStateDiscussionDecisionJson(thread, junction,
                                                                     decision_round_trip, &decision_capacity) == TPIPE_OK,
              "read strict discussion-decision JSON for setter round-trip");
        check(TPipe_Junction_setWorkflowStateDiscussionDecisionJson(thread, junction, decision_round_trip) == TPIPE_OK,
              "quoted non-finite sentinels round-trip through the discussion-decision setter");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"participantName\":\"reviewer display\"",
                             "canonical participant name survives composite JSON round-trip");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionDecisionParticipantOpinionsJson,
                             "\"confidence\": \"NaN\"",
                             "participant-opinion JSON getter preserves strict non-finite values");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionDecisionVoteResultsJson,
                             "\"percentage\": \"-Infinity\"",
                             "vote-results JSON getter preserves strict non-finite values");
        round_trip_json_surface(thread, junction,
                                TPipe_Junction_getDiscussionDecisionParticipantOpinionsJson,
                                TPipe_Junction_setDiscussionDecisionParticipantOpinionsJson);
        round_trip_json_surface(thread, junction,
                                TPipe_Junction_getDiscussionDecisionVoteResultsJson,
                                TPipe_Junction_setDiscussionDecisionVoteResultsJson);

        const char* legacy_opinions =
            "{\"legacy\":{\"participant\":\"legacy display\",\"confidence\":NaN}}";
        check(TPipe_Junction_setWorkflowStateDiscussionDecisionJson(thread, junction,
                  "{\"participantOpinions\":{\"legacy\":{\"participant\":\"legacy display\"}}}") == TPIPE_OK,
              "accept legacy participant-only opinion input");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"participantName\":\"legacy display\"",
                             "legacy participant alias restores the canonical model field");

        const char* finite_decision =
            "{\"participantOpinions\":{\"finite\":{\"participantName\":\"finite\",\"confidence\":0.625}},"
            "\"voteResults\":[{\"option\":\"maybe\",\"weight\":0.75,\"percentage\":75.0}]}";
        check(TPipe_Junction_setWorkflowStateDiscussionDecisionJson(thread, junction, finite_decision) == TPIPE_OK,
              "set finite DiscussionDecision values");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"confidence\":0.625",
                             "finite opinion confidence remains a JSON number");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"weight\":0.75",
                             "finite vote weight remains a JSON number");
        expect_json_fragment(thread, junction, TPipe_Junction_getWorkflowStateDiscussionDecisionJson,
                             "\"percentage\":75.0",
                             "finite vote percentage remains a JSON number");

        check(TPipe_Junction_setDiscussionStateParticipantOpinionsJson(thread, junction, legacy_opinions) == TPIPE_OK,
              "set DiscussionState opinion with a legacy name and non-finite confidence");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateParticipantOpinionsJson,
                             "\"participantName\": \"legacy display\"",
                             "DiscussionState JSON getter restores the canonical opinion name");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateParticipantOpinionsJson,
                             "\"confidence\": \"NaN\"",
                             "DiscussionState JSON getter emits strict non-finite confidence");
        round_trip_json_surface(thread, junction,
                                TPipe_Junction_getDiscussionStateParticipantOpinionsJson,
                                TPipe_Junction_setDiscussionStateParticipantOpinionsJson);
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateParticipantOpinionsJson,
                             "\"participantName\": \"legacy display\"",
                             "DiscussionState opinion survives JSON round-trip");
        const char* state_votes =
            "[{\"option\":\"approve\",\"weight\":Infinity,\"percentage\":-Infinity}]";
        check(TPipe_Junction_setDiscussionStateVoteResultsJson(thread, junction, state_votes) == TPIPE_OK,
              "set DiscussionState votes with non-finite weight and percentage");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateVoteResultsJson,
                             "\"weight\": \"Infinity\"",
                             "DiscussionState vote getter emits strict non-finite weight");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateVoteResultsJson,
                             "\"percentage\": \"-Infinity\"",
                             "DiscussionState vote getter emits strict non-finite percentage");
        round_trip_json_surface(thread, junction,
                                TPipe_Junction_getDiscussionStateVoteResultsJson,
                                TPipe_Junction_setDiscussionStateVoteResultsJson);
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateVoteResultsJson,
                             "\"weight\": \"Infinity\"",
                             "DiscussionState vote values survive JSON round-trip");
        check(TPipe_Junction_setDiscussionStateParticipantOpinionsJson(thread, junction,
                  "{\"finite\":{\"participantName\":\"finite\",\"confidence\":0.625}}") == TPIPE_OK,
              "set finite DiscussionState opinion confidence");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateParticipantOpinionsJson,
                             "\"confidence\": 0.625",
                             "finite DiscussionState confidence remains a JSON number");
        check(TPipe_Junction_setDiscussionStateVoteResultsJson(thread, junction,
                  "[{\"option\":\"maybe\",\"weight\":0.75,\"percentage\":75.0}]") == TPIPE_OK,
              "set finite DiscussionState vote values");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateVoteResultsJson,
                             "\"weight\": 0.75",
                             "finite DiscussionState vote weight remains a JSON number");
        expect_json_fragment(thread, junction, TPipe_Junction_getDiscussionStateVoteResultsJson,
                             "\"percentage\": 75.0",
                             "finite DiscussionState vote percentage remains a JSON number");

        tpipe_handle_t decision_handle = TPipe_DiscussionDecision_create(thread);
        check(decision_handle != 0, "create standalone DiscussionDecision for JSON parity probe");
        if (decision_handle != 0) {
            check(TPipe_DiscussionDecision_setParticipantOpinionsJson(thread, decision_handle, legacy_opinions) == TPIPE_OK,
                  "set standalone decision opinions with legacy alias and non-finite confidence");
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getParticipantOpinionsJson,
                                 "\"participantName\": \"legacy display\"",
                                 "standalone decision opinion getter restores canonical participant name");
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getParticipantOpinionsJson,
                                 "\"confidence\": \"NaN\"",
                                 "standalone decision opinion getter emits strict non-finite confidence");
            check(TPipe_DiscussionDecision_setVoteResultsJson(thread, decision_handle, state_votes) == TPIPE_OK,
                  "set standalone decision votes with non-finite values");
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getVoteResultsJson,
                                 "\"weight\": \"Infinity\"",
                                 "standalone decision vote getter emits strict non-finite weight");
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getVoteResultsJson,
                                 "\"percentage\": \"-Infinity\"",
                                 "standalone decision vote getter emits strict non-finite percentage");
            round_trip_json_surface(thread, decision_handle,
                                    TPipe_DiscussionDecision_getParticipantOpinionsJson,
                                    TPipe_DiscussionDecision_setParticipantOpinionsJson);
            round_trip_json_surface(thread, decision_handle,
                                    TPipe_DiscussionDecision_getVoteResultsJson,
                                    TPipe_DiscussionDecision_setVoteResultsJson);
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getParticipantOpinionsJson,
                                 "\"participantName\": \"legacy display\"",
                                 "standalone decision opinion survives JSON round-trip");
            check(TPipe_DiscussionDecision_setParticipantOpinionsJson(thread, decision_handle,
                      "{\"finite\":{\"participantName\":\"finite\",\"confidence\":0.625}}") == TPIPE_OK,
                  "set finite standalone opinion confidence");
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getParticipantOpinionsJson,
                                 "\"confidence\": 0.625",
                                 "finite standalone confidence remains a JSON number");
            check(TPipe_DiscussionDecision_setVoteResultsJson(thread, decision_handle,
                      "[{\"option\":\"maybe\",\"weight\":0.75,\"percentage\":75.0}]") == TPIPE_OK,
                  "set finite standalone vote values");
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getVoteResultsJson,
                                 "\"weight\": 0.75",
                                 "finite standalone vote weight remains a JSON number");
            expect_json_fragment(thread, decision_handle, TPipe_DiscussionDecision_getVoteResultsJson,
                                 "\"percentage\": 75.0",
                                 "finite standalone vote percentage remains a JSON number");
            check(TPipe_DiscussionDecision_release(thread, decision_handle) == TPIPE_OK,
                  "release standalone DiscussionDecision");
        }

        tpipe_handle_t voting_result = TPipe_VotingResult_create(thread);
        check(voting_result != 0, "create VotingResult for supporters JSON parity probe");
        if (voting_result != 0) {
            const char* supporters = "[\"vote\\nsupporter\"]";
            check(TPipe_VotingResult_setSupportersJson(thread, voting_result, supporters) == TPIPE_OK,
                  "set VotingResult supporters with escaped string content");
            expect_json_fragment(thread, voting_result, TPipe_VotingResult_getSupportersJson,
                                 "vote\\nsupporter",
                                 "VotingResult supporters getter preserves escaped string content");
            round_trip_json_surface(thread, voting_result,
                                    TPipe_VotingResult_getSupportersJson,
                                    TPipe_VotingResult_setSupportersJson);
            check(TPipe_VotingResult_release(thread, voting_result) == TPIPE_OK,
                  "release VotingResult");
        }

        tpipe_handle_t directive = TPipe_ModeratorDirective_create(thread);
        check(directive != 0, "create ModeratorDirective for selected-participants JSON probe");
        if (directive != 0) {
            const char* participants = "[\"selected\\nparticipant\"]";
            check(TPipe_ModeratorDirective_setSelectedParticipantsJson(thread, directive, participants) == TPIPE_OK,
                  "set ModeratorDirective selected participants with escaped string content");
            expect_json_fragment(thread, directive, TPipe_ModeratorDirective_getSelectedParticipantsJson,
                                 "selected\\nparticipant",
                                 "ModeratorDirective getter preserves escaped selected-participant content");
            round_trip_json_surface(thread, directive,
                                    TPipe_ModeratorDirective_getSelectedParticipantsJson,
                                    TPipe_ModeratorDirective_setSelectedParticipantsJson);
            check(TPipe_ModeratorDirective_release(thread, directive) == TPIPE_OK,
                  "release ModeratorDirective");
        }

        tpipe_handle_t outcome = TPipe_JunctionWorkflowOutcome_create(thread);
        check(outcome != 0, "create JunctionWorkflowOutcome for decision JSON parity probe");
        if (outcome != 0) {
            const char* phase_results =
                "[{\"phase\":\"PLAN\",\"cycleNumber\":2,\"participantName\":\"planner\","
                "\"text\":\"phase\\ntext\",\"instructions\":\"\",\"passed\":true,"
                "\"repeatRequested\":false,\"terminateRequested\":false,\"notes\":\"\","
                "\"rawOutput\":\"raw\\nphase\"}]";
            check(TPipe_JunctionWorkflowOutcome_setPhaseResultsJson(thread, outcome, phase_results) == TPIPE_OK,
                  "set workflow outcome phase results with escaped string values");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getPhaseResultsJson,
                                 "\"text\": \"phase\\ntext\"",
                                 "workflow outcome phase-results getter escapes phase text");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getPhaseResultsJson,
                                 "\"rawOutput\": \"raw\\nphase\"",
                                 "workflow outcome phase-results getter escapes raw output");
            round_trip_json_surface(thread, outcome,
                                    TPipe_JunctionWorkflowOutcome_getPhaseResultsJson,
                                    TPipe_JunctionWorkflowOutcome_setPhaseResultsJson);

            const char* outcome_decision =
                "{\"topic\":\"outcome\\ntopic\",\"participantOpinions\":{\"legacy\":{"
                "\"participant\":\"legacy display\",\"confidence\":NaN,\"rawOutput\":\"legacy raw\\noutput\"}},"
                "\"voteResults\":[{\"option\":\"approve\",\"weight\":Infinity,\"percentage\":-Infinity}]}";
            check(TPipe_JunctionWorkflowOutcome_setDiscussionDecisionJson(thread, outcome, outcome_decision) == TPIPE_OK,
                  "set workflow outcome decision with legacy alias and non-finite values");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"participantName\": \"legacy display\"",
                                 "workflow outcome getter restores canonical participant name");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"rawOutput\": \"legacy raw\\noutput\"",
                                 "workflow outcome getter preserves escaped raw output");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"topic\": \"outcome\\ntopic\"",
                                 "workflow outcome getter preserves escaped decision topic");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"confidence\": \"NaN\"",
                                 "workflow outcome getter emits strict non-finite confidence");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"weight\": \"Infinity\"",
                                 "workflow outcome getter emits strict non-finite vote weight");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"percentage\": \"-Infinity\"",
                                 "workflow outcome getter emits strict non-finite vote percentage");
            round_trip_json_surface(thread, outcome,
                                    TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                    TPipe_JunctionWorkflowOutcome_setDiscussionDecisionJson);
            check(TPipe_JunctionWorkflowOutcome_setDiscussionDecisionJson(thread, outcome,
                      "{\"participantOpinions\":{\"finite\":{\"participantName\":\"finite\",\"confidence\":0.625}},"
                      "\"voteResults\":[{\"option\":\"maybe\",\"weight\":0.75,\"percentage\":75.0}]}") == TPIPE_OK,
                  "set finite workflow outcome decision values");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"confidence\": 0.625",
                                 "finite workflow outcome confidence remains a JSON number");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"weight\": 0.75",
                                 "finite workflow outcome vote weight remains a JSON number");
            expect_json_fragment(thread, outcome, TPipe_JunctionWorkflowOutcome_getDiscussionDecisionJson,
                                 "\"percentage\": 75.0",
                                 "finite workflow outcome percentage remains a JSON number");
            check(TPipe_JunctionWorkflowOutcome_release(thread, outcome) == TPIPE_OK,
                  "release JunctionWorkflowOutcome");
        }

        check(TPipe_Junction_release(thread, junction) == TPIPE_OK, "release Junction");
    }

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        fprintf(stderr, "FAIL: skipping finalize/isolate teardown after shutdown failure\n");
        return 1;
    }
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        fprintf(stderr, "FAIL: skipping isolate teardown after finalize failure\n");
        return 1;
    }
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down GraalVM isolate");

    printf("Junction workflow JSON checks: %d passed, %d failed\n", checks - failures, failures);
    return failures == 0 && teardown_status == 0 ? 0 : 1;
}
