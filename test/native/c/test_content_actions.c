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
    if (shutdown_status != TPIPE_OK) {
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        return 0;
    }

    graal_tear_down_isolate(thread);
    return 1;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    tpipe_handle_t content = TPipe_Content_create(thread);
    tpipe_handle_t other = TPipe_Content_create(thread);
    check(content != 0 && other != 0, "create content action fixtures");
    if (content == 0 || other == 0) {
        if (content != 0) TPipe_Content_release(thread, content);
        if (other != 0) TPipe_Content_release(thread, other);
        int finalized = finish_runtime(thread);
        return finalized && failures == 0 ? 0 : 1;
    }

    char value[1024];
    check(TPipe_Content_isEmpty(thread, content) == 1,
          "new Content is empty");
    check(TPipe_Content_hasBinaryContent(thread, content) == 0,
          "new Content has no binary content");
    check(TPipe_Content_shouldTerminate(thread, content) == 1,
          "empty Content should terminate");

    check(TPipe_Content_addText(thread, content, "first") == TPIPE_OK,
          "Content addText first value");
    check(TPipe_Content_addText(thread, content, "second") == TPIPE_OK,
          "Content addText second value");
    check(TPipe_Content_getText(thread, content, value, &(int){(int)sizeof(value)}) == TPIPE_OK &&
              strcmp(value, "first\n\nsecond") == 0,
          "Content addText preserves JVM separator semantics");
    check(TPipe_Content_isEmpty(thread, content) == 0,
          "text Content is not empty");
    check(TPipe_Content_shouldTerminate(thread, content) == 0,
          "nonempty Content does not terminate");

    check(TPipe_Content_terminate(thread, content) == TPIPE_OK,
          "Content terminate action");
    check(TPipe_Content_IsTerminatePipeline(thread, content) == 1 &&
              TPipe_Content_shouldTerminate(thread, content) == 1,
          "terminate sets pipeline flag and shouldTerminate");
    check(TPipe_Content_interupt(thread, content) == TPIPE_OK,
          "Content interupt action");
    check(TPipe_Content_IsInteruptPipeline(thread, content) == 1,
          "interupt sets interuptPipeline flag");
    check(TPipe_Content_repeat(thread, content) == TPIPE_OK,
          "Content repeat action");
    check(TPipe_Content_IsRepeatPipe(thread, content) == 1,
          "repeat sets repeatPipe flag");
    check(TPipe_Content_skipReasoning(thread, content) == TPIPE_OK,
          "Content skipReasoning action");
    check(TPipe_Content_IsSkipReasoningPipe(thread, content) == 1,
          "skipReasoning sets skip flag");
    check(TPipe_Content_terminateAndPassPipeline(thread, content) == TPIPE_OK,
          "Content terminateAndPassPipeline action");
    check(TPipe_Content_IsPassPipeline(thread, content) == 1,
          "terminateAndPassPipeline sets passPipeline flag");

    check(TPipe_Content_skipToNextPipe(thread, content) == TPIPE_OK,
          "Content skipToNextPipe action");
    int jump_size = (int)sizeof(value);
    check(TPipe_Content_getJumpToPipe(thread, content, value, &jump_size) == TPIPE_OK &&
              strcmp(value, "skip-to-next-pipe") == 0,
          "skipToNextPipe preserves reserved destination");
    check(TPipe_Content_clearJumpToPipe(thread, content) == TPIPE_OK,
          "Content clearJumpToPipe after skip");
    jump_size = (int)sizeof(value);
    check(TPipe_Content_getJumpToPipe(thread, content, value, &jump_size) == TPIPE_OK &&
              strcmp(value, "") == 0,
          "clearJumpToPipe clears destination");
    check(TPipe_Content_jumpToPipe(thread, content, "named-next") == TPIPE_OK,
          "Content jumpToPipe named destination");
    jump_size = (int)sizeof(value);
    check(TPipe_Content_getJumpToPipe(thread, content, value, &jump_size) == TPIPE_OK &&
              strcmp(value, "named-next") == 0,
          "jumpToPipe returns named destination");
    check(TPipe_Content_jumpToPipe(thread, content, "skip-to-next-pipe") == TPIPE_ERR_INVALID_ARGUMENT,
          "jumpToPipe rejects reserved destination");
    jump_size = (int)sizeof(value);
    check(TPipe_Content_getJumpToPipe(thread, content, value, &jump_size) == TPIPE_OK &&
              strcmp(value, "named-next") == 0,
          "reserved jump rejection preserves prior destination");
    check(TPipe_Content_clearJumpToPipe(thread, content) == TPIPE_OK,
          "Content clearJumpToPipe after named jump");

    const unsigned char binary[] = {0x01u, 0x02u, 0xFFu};
    check(TPipe_Content_addBinary(thread, content, binary, (int)sizeof(binary),
                                  "application/octet-stream", "action.bin") == TPIPE_OK,
          "add binary Content for copy and predicate checks");
    check(TPipe_Content_hasBinaryContent(thread, content) == 1,
          "Content has binary content after addBinary");

    tpipe_handle_t copied = TPipe_Content_copyMultimodal(thread, content);
    check(copied != 0 && copied != content,
          "copyMultimodal allocates a distinct content handle");
    if (copied != 0 && copied != content) {
        int copied_size = (int)sizeof(value);
        check(TPipe_Content_getText(thread, copied, value, &copied_size) == TPIPE_OK &&
                  strcmp(value, "first\n\nsecond") == 0,
              "copyMultimodal preserves text");
        check(TPipe_Content_setText(thread, content, "source-after-copy") == TPIPE_OK,
              "mutate source after copyMultimodal");
        copied_size = (int)sizeof(value);
        check(TPipe_Content_getText(thread, copied, value, &copied_size) == TPIPE_OK &&
                  strcmp(value, "first\n\nsecond") == 0,
              "copyMultimodal text remains detached from source");
        check(TPipe_Content_setText(thread, copied, "copy-after-source") == TPIPE_OK,
              "mutate copied content");
        copied_size = (int)sizeof(value);
        check(TPipe_Content_getText(thread, content, value, &copied_size) == TPIPE_OK &&
                  strcmp(value, "source-after-copy") == 0,
              "source text remains detached from copied content");
        check(TPipe_Content_release(thread, copied) == TPIPE_OK,
              "release copied Content");
    }

    check(TPipe_Content_setText(thread, other, "merge-source") == TPIPE_OK,
          "set merge source text");
    const unsigned char other_binary[] = {0x7Fu};
    check(TPipe_Content_addBinary(thread, other, other_binary, (int)sizeof(other_binary),
                                  "image/test", "merge.bin") == TPIPE_OK,
          "set merge source binary");
    check(TPipe_Content_merge(thread, content, other) == TPIPE_OK,
          "Content merge action");
    int merged_size = (int)sizeof(value);
    check(TPipe_Content_getText(thread, content, value, &merged_size) == TPIPE_OK &&
              strcmp(value, "source-after-copy\n\nmerge-source") == 0,
          "merge appends source text using JVM semantics");
    char merged_mime[64] = {0};
    int merged_mime_size = (int)sizeof(merged_mime);
    char merged_filename[64] = {0};
    int merged_filename_size = (int)sizeof(merged_filename);
    unsigned char merged_binary[8] = {0};
    int merged_binary_size = (int)sizeof(merged_binary);
    check(TPipe_Content_getBinaryCount(thread, content) == 1 &&
              TPipe_Content_getBinaryByteSize(thread, content, 0) == 1 &&
              TPipe_Content_getBinaryMime(thread, content, 0, merged_mime, &merged_mime_size) == TPIPE_OK &&
              strcmp(merged_mime, "image/test") == 0 &&
              TPipe_Content_getBinaryFilename(thread, content, 0, merged_filename, &merged_filename_size) == TPIPE_OK &&
              strcmp(merged_filename, "merge.bin") == 0 &&
              TPipe_Content_getBinaryBytes(thread, content, 0, (char*)merged_binary, &merged_binary_size) == TPIPE_OK &&
              merged_binary_size == 2 && merged_binary[0] == 0x7Fu,
          "merge replaces binary list and preserves source binary payload metadata");

    check(TPipe_Content_setTodoTaskNumber(thread, content, 7) == TPIPE_OK,
          "set todo task number in Content metadata");
    int metadata_size = (int)sizeof(value);
    check(TPipe_Content_getMetadataJson(thread, content, value, &metadata_size) == TPIPE_OK &&
              strstr(value, "todoTaskNumber") != NULL && strstr(value, "7") != NULL,
          "todo task number is visible in metadata");

    tpipe_handle_t directive = TPipe_DistributionGridDirective_create(thread);
    check(directive != 0, "create DistributionGridDirective for Content metadata");
    if (directive != 0) {
        check(TPipe_Content_setDistributionGridDirectiveHandle(thread, content, directive) == TPIPE_OK,
              "attach DistributionGridDirective to Content");
        tpipe_handle_t attached_directive =
            TPipe_Content_getDistributionGridDirectiveHandle(thread, content);
        check(attached_directive == directive,
              "get attached DistributionGridDirective identity");
        tpipe_handle_t retained_directive =
            TPipe_Content_getDistributionGridDirectiveHandle(thread, content);
        check(retained_directive == directive,
              "repeated directive getter preserves handle identity");
        check(TPipe_Content_setDistributionGridDirectiveHandle(thread, content, 0) == TPIPE_ERR_INVALID_HANDLE,
              "null directive handle is rejected without clearing metadata");
        tpipe_handle_t preserved_directive =
            TPipe_Content_getDistributionGridDirectiveHandle(thread, content);
        check(preserved_directive == directive,
              "invalid directive replacement preserves attached directive");

        tpipe_handle_t transport = TPipe_P2PTransport_create(thread);
        check(transport != 0, "create nested transport for Content copy");
        if (transport != 0) {
            check(TPipe_P2PTransport_setTransportMethod(thread, transport, "\"Http\"") == TPIPE_OK,
                  "set nested transport method before Content copy");
            check(TPipe_P2PTransport_setTransportAddress(
                      thread, transport, "\"https://peer.example.test\"") == TPIPE_OK,
                  "set nested transport address before Content copy");
            check(TPipe_P2PTransport_setTransportAuthBody(thread, transport, "\"source-auth\"") == TPIPE_OK,
                  "set nested transport auth before Content copy");
            check(TPipe_DistributionGridDirective_setKind(
                      thread, directive, "\"TRY_ALTERNATE_PEER\"") == TPIPE_OK,
                  "set non-default directive kind before Content copy");
            check(TPipe_DistributionGridDirective_setTargetNodeId(
                      thread, directive, "\"node-a\"") == TPIPE_OK,
                  "set directive target node before Content copy");
            check(TPipe_DistributionGridDirective_setTargetPeerId(
                      thread, directive, "\"peer-a\"") == TPIPE_OK,
                  "set directive target peer before Content copy");
            check(TPipe_DistributionGridDirective_setNotes(
                      thread, directive, "\"route-note\"") == TPIPE_OK,
                  "set directive notes before Content copy");
            check(TPipe_DistributionGridDirective_setAlternatePeerIds(
                      thread, directive, "[\"peer-b\"]") == TPIPE_OK,
                  "set directive alternate peers before Content copy");
            check(TPipe_DistributionGridDirective_setRejectReason(
                      thread, directive, "\"none\"") == TPIPE_OK,
                  "set directive reject reason before Content copy");
            check(TPipe_DistributionGridDirective_setTargetTransportHandle(
                      thread, directive, transport) == TPIPE_OK,
                  "attach nested transport before Content copy");

            tpipe_handle_t copied_content = TPipe_Content_copyMultimodal(thread, content);
            tpipe_handle_t copied_directive = 0;
            tpipe_handle_t copied_transport = 0;
            check(copied_content != 0 && copied_content != content,
                  "typed directive Content copy allocates a distinct content handle");
            if (copied_content != 0) {
                copied_directive = TPipe_Content_getDistributionGridDirectiveHandle(thread, copied_content);
                check(copied_directive != 0 && copied_directive != directive,
                      "typed directive metadata is detached by Content copy");
            }
            if (copied_directive != 0) {
                copied_transport =
                    TPipe_DistributionGridDirective_getTargetTransportHandle(thread, copied_directive);
                check(copied_transport != 0 && copied_transport != transport,
                      "nested P2PTransport is detached by Content copy");

                int field_size = (int)sizeof(value);
                int fields_preserved =
                    TPipe_DistributionGridDirective_getKind(
                        thread, copied_directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"TRY_ALTERNATE_PEER\"") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_DistributionGridDirective_getTargetNodeId(
                        thread, copied_directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"node-a\"") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_DistributionGridDirective_getTargetPeerId(
                        thread, copied_directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"peer-a\"") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_DistributionGridDirective_getNotes(
                        thread, copied_directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"route-note\"") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_DistributionGridDirective_getAlternatePeerIds(
                        thread, copied_directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "[\"peer-b\"]") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_DistributionGridDirective_getRejectReason(
                        thread, copied_directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"none\"") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_P2PTransport_getTransportMethod(
                        thread, copied_transport, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"Http\"") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_P2PTransport_getTransportAddress(
                        thread, copied_transport, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"https://peer.example.test\"") == 0;
                field_size = (int)sizeof(value);
                fields_preserved = fields_preserved &&
                    TPipe_P2PTransport_getTransportAuthBody(
                        thread, copied_transport, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"source-auth\"") == 0;
                check(fields_preserved,
                      "Content copy preserves every directive and nested transport field");

                check(TPipe_DistributionGridDirective_setTargetPeerId(
                          thread, directive, "\"source-after-copy\"") == TPIPE_OK &&
                          TPipe_P2PTransport_setTransportAuthBody(
                              thread, transport, "\"source-after-copy\"") == TPIPE_OK,
                      "mutate source directive and transport after Content copy");
                field_size = (int)sizeof(value);
                int copy_detached_from_source =
                    TPipe_DistributionGridDirective_getTargetPeerId(
                        thread, copied_directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"peer-a\"") == 0;
                field_size = (int)sizeof(value);
                copy_detached_from_source = copy_detached_from_source &&
                    TPipe_P2PTransport_getTransportAuthBody(
                        thread, copied_transport, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"source-auth\"") == 0;
                check(copy_detached_from_source,
                      "copy directive and transport stay detached from source mutation");

                check(TPipe_DistributionGridDirective_setTargetPeerId(
                          thread, copied_directive, "\"copy-after-source\"") == TPIPE_OK &&
                          TPipe_P2PTransport_setTransportAuthBody(
                              thread, copied_transport, "\"copy-after-source\"") == TPIPE_OK,
                      "mutate copied directive and transport after source mutation");
                field_size = (int)sizeof(value);
                int source_detached_from_copy =
                    TPipe_DistributionGridDirective_getTargetPeerId(
                        thread, directive, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"source-after-copy\"") == 0;
                field_size = (int)sizeof(value);
                source_detached_from_copy = source_detached_from_copy &&
                    TPipe_P2PTransport_getTransportAuthBody(
                        thread, transport, value, &field_size) == TPIPE_OK &&
                    strcmp(value, "\"source-after-copy\"") == 0;
                check(source_detached_from_copy,
                      "source directive and transport stay detached from copy mutation");
            }

            if (copied_transport != 0)
                check(TPipe_P2PTransport_release(thread, copied_transport) == TPIPE_OK,
                      "release copied nested transport handle");
            if (copied_directive != 0)
                check(TPipe_DistributionGridDirective_release(thread, copied_directive) == TPIPE_OK,
                      "release copied directive handle");
            if (copied_content != 0)
                check(TPipe_Content_release(thread, copied_content) == TPIPE_OK,
                      "release copied directive Content");
            check(TPipe_P2PTransport_release(thread, transport) == TPIPE_OK,
                  "release original nested transport handle");
        }

        check(TPipe_DistributionGridDirective_release(thread, directive) == TPIPE_OK,
              "release original directive handle while retained aliases exist");
        check(TPipe_DistributionGridDirective_setKind(thread, preserved_directive, "\"REJECT\"") == TPIPE_OK,
              "retained directive remains usable after original release");
        int directive_kind_size = (int)sizeof(value);
        check(TPipe_DistributionGridDirective_getKind(
                  thread, preserved_directive, value, &directive_kind_size) == TPIPE_OK &&
                  strcmp(value, "\"REJECT\"") == 0,
              "retained directive mutation remains visible through ABI");
        check(TPipe_DistributionGridDirective_release(thread, preserved_directive) == TPIPE_OK,
              "release preserved retained directive handle");
        check(TPipe_DistributionGridDirective_release(thread, retained_directive) == TPIPE_OK,
              "release repeated retained directive handle");
        check(TPipe_DistributionGridDirective_release(thread, attached_directive) == TPIPE_OK,
              "release initially retained directive handle");
    }

    check(TPipe_Content_isEmpty(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "Content predicate rejects null handle");
    check(TPipe_Content_release(thread, other) == TPIPE_OK,
          "release merge-source Content");
    check(TPipe_Content_release(thread, content) == TPIPE_OK,
          "release action Content");
    check(TPipe_Content_isEmpty(thread, content) == TPIPE_ERR_INVALID_HANDLE,
          "released Content is stale");

    int finalized = finish_runtime(thread);
    printf("Content action checks: %d passed, %d failed\n", checks - failures, failures);
    return finalized && failures == 0 ? 0 : 1;
}
