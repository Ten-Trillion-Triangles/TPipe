#define _XOPEN_SOURCE 700
#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Sweep-gap closure fixture (2026-10-24).
 *
 * Exercises the 17 C entrypoints added to close the genuine ABI gaps found by
 * the 11-lens deep-dive sweep:
 *   - P2PInterface recursive streaming-callback removal trio
 *     (remove / clear / supportsStreamingCallbackRemoval)
 *   - Util semantic-compression corpus audit
 *   - Secure scope-aware memory-introspection tool family (10 tools + register)
 *   - ContextAccess denial-reason ordinal/name enumeration
 *
 * The P2P trio reuses the identity-stable per-token streaming binding, so a
 * callback installed via setStreamingCallbackRecursive(token) can later be
 * detached via removeStreamingCallbackRecursive(token) by reference. That
 * round-trip is proven through a Pipeline with a child Pipe: Pipe does not
 * override the recursive set propagation itself, so the container path is
 * the genuine install->detach path, observed via the child pipe's
 * StreamingCallbackManager callback count.
 */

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

/* Streaming-text callback body captured by the LLDB / runtime harness. */
static void on_streaming_text(const char* chunk, void* user_data) {
    (void) chunk;
    (void) user_data;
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

    /* P2PInterface recursive streaming-callback removal trio. */
    {
        tpipe_handle_t bare = TPipe_P2PInterface_create(thread);
        check(bare != 0, "create bare P2PInterface");
        if (bare != 0) {
            int supports = TPipe_P2PInterface_supportsStreamingCallbackRemoval(thread, bare);
            check(supports == 0, "bare P2PInterface does not support callback removal by default");

            tpipe_callback_token_t token = TPipe_RegisterLambda(
                thread, TPIPE_CALLBACK_KIND_STREAMING_TEXT,
                (void (*)(void)) on_streaming_text, (void*) 0x01);
            check(token != 0, "register streaming-text lambda for P2P set");
            if (token != 0) {
                int set_rc = TPipe_P2PInterface_setStreamingCallbackRecursive(thread, bare, token);
                check(set_rc == TPIPE_OK, "P2P setStreamingCallbackRecursive returns OK");
                int remove_rc = TPipe_P2PInterface_removeStreamingCallbackRecursive(thread, bare, token);
                check(remove_rc == TPIPE_OK, "P2P removeStreamingCallbackRecursive returns OK");
                int clear_rc = TPipe_P2PInterface_clearStreamingCallbacksRecursive(thread, bare);
                check(clear_rc == TPIPE_OK, "P2P clearStreamingCallbacksRecursive returns OK");
                int zero_rc = TPipe_P2PInterface_removeStreamingCallbackRecursive(thread, bare, 0);
                check(zero_rc == TPIPE_ERR_INVALID_ARGUMENT, "P2P remove rejects a zero token");
                int stale_rc = TPipe_P2PInterface_removeStreamingCallbackRecursive(thread, bare, 0xdeadbeefL);
                check(stale_rc == TPIPE_ERR_INVALID_ARGUMENT, "P2P remove rejects an unregistered token");
                TPipe_ReleaseLambda(thread, token);
            }
            check(TPipe_P2PInterface_release(thread, bare) == TPIPE_OK, "release bare P2PInterface");
        }

        tpipe_handle_t pipe = TPipe_Pipe_create(thread);
        check(pipe != 0, "create a concrete Pipe");
        if (pipe != 0) {
            int supports = TPipe_P2PInterface_supportsStreamingCallbackRemoval(thread, pipe);
            check(supports == 1, "concrete Pipe supports streaming-callback removal");
            tpipe_callback_token_t token = TPipe_RegisterLambda(
                thread, TPIPE_CALLBACK_KIND_STREAMING_TEXT,
                (void (*)(void)) on_streaming_text, (void*) 0x02);
            check(token != 0, "register streaming-text lambda for Pipe P2P set");
            if (token != 0) {
                int set_rc = TPipe_P2PInterface_setStreamingCallbackRecursive(thread, pipe, token);
                check(set_rc == TPIPE_OK, "Pipe P2P setStreamingCallbackRecursive returns OK");
                int remove_rc = TPipe_P2PInterface_removeStreamingCallbackRecursive(thread, pipe, token);
                check(remove_rc == TPIPE_OK, "Pipe P2P removeStreamingCallbackRecursive returns OK");
                int clear_rc = TPipe_P2PInterface_clearStreamingCallbacksRecursive(thread, pipe);
                check(clear_rc == TPIPE_OK, "Pipe P2P clearStreamingCallbacksRecursive returns OK");
                TPipe_ReleaseLambda(thread, token);
            }
            check(TPipe_Pipe_release(thread, pipe) == TPIPE_OK, "release concrete Pipe");
        }
    }

    /* P2P install->detach round-trip through a container. Pipe does not
       override the recursive set propagation (that belongs to the
       containers), so the genuine identity-stable proof goes through a
       Pipeline whose child Pipe receives the stable per-token lambda in its
       StreamingCallbackManager: removing the same token detaches exactly
       the installed lambda; a different token leaves it in place. */
    {
        tpipe_handle_t pipeline = TPipe_Pipeline_create(thread);
        check(pipeline != 0, "create a Pipeline container");
        if (pipeline != 0) {
            tpipe_handle_t child = TPipe_Pipe_create(thread);
            check(child != 0, "create a child Pipe");
            if (child != 0) {
                check(TPipe_Pipeline_add(thread, pipeline, child) == TPIPE_OK, "add the child pipe to the pipeline");
                check(TPipe_P2PInterface_supportsStreamingCallbackRemoval(thread, pipeline) == 1,
                      "a Pipeline container supports streaming-callback removal");

                tpipe_callback_token_t token_a = TPipe_RegisterLambda(
                    thread, TPIPE_CALLBACK_KIND_STREAMING_TEXT,
                    (void (*)(void)) on_streaming_text, (void*) 0x03);
                check(token_a != 0, "register streaming-text lambda for the round trip");
                if (token_a != 0) {
                    check(TPipe_P2PInterface_setStreamingCallbackRecursive(thread, pipeline, token_a) == TPIPE_OK,
                          "P2P set installs on the pipeline's child pipes");
                    /* The manager is materialized by the propagation above. */
                    tpipe_handle_t mgr = (tpipe_handle_t) TPipe_Pipe_getStreamingCallbackManagerHandle(thread, child);
                    check(mgr != 0, "resolve the child pipe's streaming callback manager");
                    if (mgr != 0) {
                        check(TPipe_StreamingCallbackManager_callbackCount(thread, mgr) == 1,
                              "set installed exactly one callback on the child pipe");
                        check(TPipe_P2PInterface_removeStreamingCallbackRecursive(thread, pipeline, token_a) == TPIPE_OK,
                              "P2P remove detaches the installed callback");
                        check(TPipe_StreamingCallbackManager_callbackCount(thread, mgr) == 0,
                              "the installed callback was detached by reference");

                        tpipe_callback_token_t token_b = TPipe_RegisterLambda(
                            thread, TPIPE_CALLBACK_KIND_STREAMING_TEXT,
                            (void (*)(void)) on_streaming_text, (void*) 0x04);
                        tpipe_callback_token_t token_c = TPipe_RegisterLambda(
                            thread, TPIPE_CALLBACK_KIND_STREAMING_TEXT,
                            (void (*)(void)) on_streaming_text, (void*) 0x05);
                        if (token_b != 0 && token_c != 0) {
                            check(TPipe_P2PInterface_setStreamingCallbackRecursive(thread, pipeline, token_b) == TPIPE_OK,
                                  "a second token installs its distinct lambda");
                            check(TPipe_StreamingCallbackManager_callbackCount(thread, mgr) == 1,
                                  "the child pipe carries the second callback");
                            check(TPipe_P2PInterface_setStreamingCallbackRecursive(thread, pipeline, token_c) == TPIPE_OK,
                                  "a third token installs its distinct lambda");
                            check(TPipe_StreamingCallbackManager_callbackCount(thread, mgr) == 2,
                                  "two distinct tokens carry two coexisting callbacks");
                            check(TPipe_P2PInterface_removeStreamingCallbackRecursive(thread, pipeline, token_b) == TPIPE_OK,
                                  "removing one token detaches only its own lambda");
                            check(TPipe_StreamingCallbackManager_callbackCount(thread, mgr) == 1,
                                  "the other token's callback stays in place (by-reference matching)");
                            check(TPipe_P2PInterface_removeStreamingCallbackRecursive(thread, pipeline, token_c) == TPIPE_OK,
                                  "removing the last token detaches its lambda");
                            check(TPipe_StreamingCallbackManager_callbackCount(thread, mgr) == 0,
                                  "the child pipe is back to zero callbacks");
                            TPipe_ReleaseLambda(thread, token_b);
                            TPipe_ReleaseLambda(thread, token_c);
                        }
                        check(TPipe_P2PInterface_clearStreamingCallbacksRecursive(thread, pipeline) == TPIPE_OK,
                              "clear detaches any remaining callbacks");
                        check(TPipe_StreamingCallbackManager_callbackCount(thread, mgr) == 0,
                              "clear left the child pipe with zero callbacks");
                        check(TPipe_StreamingCallbackManager_release(thread, mgr) == TPIPE_OK, "release the manager handle");
                    }
                    TPipe_ReleaseLambda(thread, token_a);
                }
                check(TPipe_Pipe_release(thread, child) == TPIPE_OK, "release the child pipe");
                check(TPipe_Pipeline_release(thread, pipeline) == TPIPE_OK, "release the pipeline container");
            } else {
                check(TPipe_Pipeline_release(thread, pipeline) == TPIPE_OK, "release the pipeline container (child create failed)");
            }
        }
    }

    /* Util semantic-compression corpus audit. */
    {
        const char* corpus = "[\"the quick brown fox jumps over the lazy dog\", \"the quick brown fox\"]";
        const char* settings = "{\"maxLegendEntries\":48}";
        char out[2048];
        int out_size = (int)sizeof(out);
        int rc = TPipe_Util_auditSemanticCompressionCorpus(
            thread, corpus, settings, 2, 5, 10, out, &out_size);
        check(rc == TPIPE_OK, "audit semantic-compression corpus returns OK");
        check(strstr(out, "\"inputCount\":2") != NULL, "corpus audit reports the audited input count");
        check(strstr(out, "\"rawTokenCount\":") != NULL, "corpus audit reports raw token count");
        check(strstr(out, "\"compressedTokenCount\":") != NULL, "corpus audit reports compressed token count");
        check(strstr(out, "\"residualPhrases\":") != NULL, "corpus audit surfaces residual phrases");

        out_size = (int)sizeof(out);
        int bad_rc = TPipe_Util_auditSemanticCompressionCorpus(
            thread, "not-a-json-array", settings, 2, 5, 10, out, &out_size);
        check(bad_rc == TPIPE_ERR_INVALID_ARGUMENT, "corpus audit rejects malformed inputs JSON");

        out_size = (int)sizeof(out);
        int empty_rc = TPipe_Util_auditSemanticCompressionCorpus(
            thread, "[]", NULL, 2, 5, 10, out, &out_size);
        check(empty_rc == TPIPE_OK, "corpus audit of an empty corpus returns OK");
        check(strstr(out, "\"inputCount\":0") != NULL, "empty corpus audit reports zero inputs");
    }

    /* Secure scope-aware memory-introspection tool family (all 11 routes). */
    {
        char out[2048];
        int out_size = (int)sizeof(out);

        out_size = (int)sizeof(out);
        int rc = TPipe_SecureMemoryIntrospectionTools_listPageKeysJson(thread, out, &out_size);
        check(rc == TPIPE_OK, "secure listPageKeys returns OK");
        check(strcmp(out, "[]") == 0, "secure listPageKeys returns an empty page list with no scope");

        out_size = (int)sizeof(out);
        rc = TPipe_SecureMemoryIntrospectionTools_getLorebookJson(thread, "missing-page", out, &out_size);
        check(rc == TPIPE_OK, "secure getLorebook returns OK");
        check(strcmp(out, "{}") == 0, "secure getLorebook of an absent page returns an empty object");

        out_size = (int)sizeof(out);
        rc = TPipe_SecureMemoryIntrospectionTools_getLorebookEntryJson(
            thread, "{\"pageKey\":\"missing-page\",\"key\":\"entry\"}", out, &out_size);
        check(rc == TPIPE_OK, "secure getLorebookEntry returns OK");
        check(strcmp(out, "null") == 0, "secure getLorebookEntry of an absent entry returns JSON null");

        out_size = (int)sizeof(out);
        rc = TPipe_SecureMemoryIntrospectionTools_queryLorebookJson(
            thread, "{\"pageKey\":\"missing-page\",\"query\":\"entry\"}", out, &out_size);
        check(rc == TPIPE_OK, "secure queryLorebook returns OK");
        check(strcmp(out, "[]") == 0, "secure queryLorebook of an absent page returns an empty list");

        out_size = (int)sizeof(out);
        rc = TPipe_SecureMemoryIntrospectionTools_simulateLorebookTriggerJson(
            thread, "{\"pageKey\":\"missing-page\",\"text\":\"entry\"}", out, &out_size);
        check(rc == TPIPE_OK, "secure simulateLorebookTrigger returns OK");
        check(strcmp(out, "[]") == 0, "secure simulateLorebookTrigger returns no triggers for an absent page");

        out_size = (int)sizeof(out);
        rc = TPipe_SecureMemoryIntrospectionTools_searchMemoryJson(
            thread, "{\"pageKey\":\"missing-page\",\"query\":\"entry\"}", out, &out_size);
        check(rc == TPIPE_OK, "secure searchMemory returns OK");
        check(strcmp(out, "{\"lorebookMatches\":[],\"elementMatches\":[]}") == 0,
              "secure searchMemory of an absent page returns empty result sets");

        out_size = (int)sizeof(out);
        rc = TPipe_SecureMemoryIntrospectionTools_getTodoListJson(thread, "missing-page", out, &out_size);
        check(rc == TPIPE_OK, "secure getTodoList returns OK");
        check(strcmp(out, "null") == 0, "secure getTodoList of an absent page returns JSON null");

        /* Malformed request objects are rejected before any JVM call. A
           non-JSON payload is a generic bridge error (-1, lastError set);
           a valid object missing a required field is a validation error (-5). */
        out_size = (int)sizeof(out);
        int bad_rc = TPipe_SecureMemoryIntrospectionTools_queryLorebookJson(
            thread, "not-an-object", out, &out_size);
        check(bad_rc == TPIPE_ERR_UNKNOWN, "secure queryLorebook rejects non-JSON payloads as a bridge error");

        out_size = (int)sizeof(out);
        int missing_rc = TPipe_SecureMemoryIntrospectionTools_queryLorebookJson(
            thread, "{\"query\":\"x\"}", out, &out_size);
        check(missing_rc == TPIPE_ERR_INVALID_ARGUMENT, "secure queryLorebook rejects a request missing pageKey");

        /* With no scope installed the default memory leash is read-only, so
           the secure write routes deny the operation and report zero (the
           original tools return false), never an error. */
        int up_rc = TPipe_SecureMemoryIntrospectionTools_updateLorebookEntryJson(
            thread, "{\"pageKey\":\"sweep-gap-secure-page\",\"entry\":{\"key\":\"sweep-entry\",\"value\":\"sweep-value\"}}");
        check(up_rc == 0, "secure updateLorebookEntry is denied by the default read-only leash");
        int del_rc = TPipe_SecureMemoryIntrospectionTools_deleteLorebookEntryJson(
            thread, "{\"pageKey\":\"sweep-gap-secure-page\",\"key\":\"sweep-entry\"}");
        check(del_rc == 0, "secure deleteLorebookEntry is denied by the default read-only leash");
        int todo_rc = TPipe_SecureMemoryIntrospectionTools_updateTodoListJson(
            thread, "{\"pageKey\":\"sweep-gap-secure-page\",\"todoList\":{\"tasks\":{\"tasks\":[]}}}");
        check(todo_rc == 0, "secure updateTodoList is denied by the default read-only leash");
    }

    /* ContextAccess denial-reason enumeration. */
    {
        char out[128];
        int out_size = (int)sizeof(out);

        int o = TPipe_ContextAccess_denialReasonOrdinal(thread, "METADATA_UNAVAILABLE");
        check(o >= 0, "denialReasonOrdinal resolves METADATA_UNAVAILABLE");
        int o2 = TPipe_ContextAccess_denialReasonOrdinal(thread, "MISSING_PERMISSION");
        check(o2 >= 0, "denialReasonOrdinal resolves MISSING_PERMISSION");
        int o3 = TPipe_ContextAccess_denialReasonOrdinal(thread, "NOT_A_REAL_REASON");
        check(o3 == -5, "denialReasonOrdinal returns -5 for an unknown reason name");

        out_size = (int)sizeof(out);
        int name_rc = TPipe_ContextAccess_denialReasonName(thread, 0, out, &out_size);
        check(name_rc == TPIPE_OK && strcmp(out, "MISSING_PERMISSION") == 0,
              "denialReasonName round-trips ordinal 0 to MISSING_PERMISSION");

        out_size = (int)sizeof(out);
        name_rc = TPipe_ContextAccess_denialReasonName(thread, 4, out, &out_size);
        check(name_rc == TPIPE_OK && strcmp(out, "UNSCOPED_EXECUTION") == 0,
              "denialReasonName round-trips ordinal 4 to UNSCOPED_EXECUTION");

        out_size = (int)sizeof(out);
        int oor_rc = TPipe_ContextAccess_denialReasonName(thread, 99, out, &out_size);
        check(oor_rc == -5, "denialReasonName returns -5 for an out-of-range ordinal");
    }

    /* Secure registerAndEnable binds the secure_* PCP options onto a context. */
    {
        tpipe_handle_t ctx = TPipe_PcpContext_create(thread);
        check(ctx != 0, "create PCP context handle for secure registration");
        if (ctx != 0) {
            int reg_rc = TPipe_SecureMemoryIntrospectionTools_registerAndEnable(thread, ctx);
            check(reg_rc == TPIPE_OK, "secure registerAndEnable returns OK");
            char opts[4096];
            int opts_size = (int)sizeof(opts);
            int opts_rc = TPipe_PcpContext_getTPipeOptionsAllJson(thread, ctx, opts, &opts_size);
            check(opts_rc == TPIPE_OK, "read back TPipe options after secure registration");
            check(strstr(opts, "secure_") != NULL, "options expose the secure_* tool family");
            check(TPipe_PcpContext_release(thread, ctx) == TPIPE_OK, "release PCP context");
        }
    }

    /* --------------------------------------------------------------- */
    /* Summary and runtime teardown.                                   */
    /* --------------------------------------------------------------- */
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return (failures == 0 && runtime_status) ? 0 : 1;
}
