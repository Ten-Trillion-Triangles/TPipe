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

static int is_handle_error(tpipe_handle_t handle) {
    return handle == 0 ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_UNKNOWN ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_INVALID_HANDLE ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_INVALID_ARGUMENT ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_OUT_OF_MEMORY ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_FEATURE_DISABLED;
}

static int read_string(
    graal_isolatethread_t* thread,
    int (*getter)(graal_isolatethread_t*, tpipe_handle_t, int, char*, int*),
    tpipe_handle_t handle,
    int index,
    char* buffer,
    int capacity
) {
    int size = capacity;
    return getter(thread, handle, index, buffer, &size);
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        puts("Skipping isolate teardown because TPipe_shutdown failed.");
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        puts("Skipping isolate teardown because TPipe_finalize failed.");
        return 0;
    }

    return graal_tear_down_isolate(thread) == 0;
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
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t content = TPipe_Content_create(thread);
    check(!is_handle_error(content), "create MultimodalContent");
    if (!is_handle_error(content)) {
        const unsigned char raw_bytes[] = {1, 2, 3};
        const char utf8_text[] = "plain \xE2\x98\x83 document";
        const char utf8_filename[] = "notes-\xC3\xA9.txt";
        check(TPipe_Content_addBinary(thread, content, raw_bytes, 3, "image/png", "raw.png") == TPIPE_OK,
              "append JVM Bytes variant");
        check(TPipe_Content_addBinaryBase64String(thread, content, "AQID", "image/png", "encoded.png") == TPIPE_OK,
              "append JVM Base64String variant");
        check(TPipe_Content_addBinaryCloudReference(thread, content, "s3://bucket/document.pdf", "application/pdf", NULL) == TPIPE_OK,
              "append JVM CloudReference variant with null filename");
        check(TPipe_Content_addBinaryTextDocument(thread, content, utf8_text, "text/plain", utf8_filename) == TPIPE_OK,
              "append JVM TextDocument variant");
        check(TPipe_Content_addBinaryBase64String(thread, content, "!", "application/octet-stream", NULL) == TPIPE_OK,
              "preserve lazy Base64String validation on insertion");
        check(TPipe_Content_addBinaryTextDocument(thread, content, "default MIME document", NULL, NULL) == TPIPE_OK,
              "TextDocument null MIME preserves the JVM text/plain default");
        check(TPipe_Content_addBinaryBase64String(thread, content, "AQI=", NULL, NULL) == TPIPE_OK,
              "Base64String null MIME uses the ABI octet-stream default");
        check(TPipe_Content_addBinaryCloudReference(thread, content, "s3://bucket/default-mime.bin", NULL, NULL) == TPIPE_OK,
              "CloudReference null MIME uses the ABI octet-stream default");

        check(TPipe_Content_getBinaryCount(thread, content) == 8,
              "all four JVM BinaryContent variants remain in the live list");
        check(TPipe_Content_getBinaryVariant(thread, content, 0) == 0,
              "raw bytes retain variant ordinal");
        check(TPipe_Content_getBinaryVariant(thread, content, 1) == 1,
              "base64 string retains variant ordinal");
        check(TPipe_Content_getBinaryVariant(thread, content, 2) == 2,
              "cloud reference retains variant ordinal");
        check(TPipe_Content_getBinaryVariant(thread, content, 3) == 3,
              "text document retains variant ordinal");
        check(TPipe_Content_getBinaryVariant(thread, content, 4) == 1,
              "invalid base64 is still represented as Base64String");
        check(TPipe_Content_getBinaryVariant(thread, content, 5) == 3,
              "TextDocument with default MIME retains its JVM variant");
        check(TPipe_Content_getBinaryVariant(thread, content, 6) == 1,
              "Base64String with default MIME retains its JVM variant");
        check(TPipe_Content_getBinaryVariant(thread, content, 7) == 2,
              "CloudReference with default MIME retains its JVM variant");

        char buffer[4096] = {0};
        check(read_string(thread, TPipe_Content_getBinaryMime, content, 2, buffer, sizeof(buffer)) == TPIPE_OK &&
                  strcmp(buffer, "application/pdf") == 0,
              "cloud-reference MIME type round-trips");
        memset(buffer, 0, sizeof(buffer));
        check(read_string(thread, TPipe_Content_getBinaryMime, content, 5, buffer, sizeof(buffer)) == TPIPE_OK &&
                  strcmp(buffer, "text/plain") == 0,
              "TextDocument null MIME matches the JVM constructor default");
        memset(buffer, 0, sizeof(buffer));
        check(read_string(thread, TPipe_Content_getBinaryMime, content, 6, buffer, sizeof(buffer)) == TPIPE_OK &&
                  strcmp(buffer, "application/octet-stream") == 0,
              "Base64String null MIME uses application/octet-stream");
        memset(buffer, 0, sizeof(buffer));
        check(read_string(thread, TPipe_Content_getBinaryMime, content, 7, buffer, sizeof(buffer)) == TPIPE_OK &&
                  strcmp(buffer, "application/octet-stream") == 0,
              "CloudReference null MIME uses application/octet-stream");
        int filename_size = sizeof(buffer);
        check(TPipe_Content_getBinaryFilename(thread, content, 2, buffer, &filename_size) ==
                  TPIPE_ERR_INVALID_ARGUMENT,
              "null filename remains absent");
        filename_size = sizeof(buffer);
        check(TPipe_Content_getBinaryFilename(thread, content, 5, buffer, &filename_size) ==
                  TPIPE_ERR_INVALID_ARGUMENT,
              "TextDocument null filename remains absent");
        filename_size = sizeof(buffer);
        check(TPipe_Content_getBinaryFilename(thread, content, 6, buffer, &filename_size) ==
                  TPIPE_ERR_INVALID_ARGUMENT,
              "Base64String null filename remains absent");
        check(TPipe_Content_getBinaryByteSize(thread, content, 0) == 3,
              "raw byte size remains exact");
        check(TPipe_Content_getBinaryByteSize(thread, content, 1) == 4,
              "base64 variant reports its encoded string size");
        check(TPipe_Content_getBinaryByteSize(thread, content, 2) == (int)strlen("s3://bucket/document.pdf"),
              "cloud-reference byte size follows JVM URI-length behavior");
        check(TPipe_Content_getBinaryByteSize(thread, content, 3) == (int)strlen(utf8_text),
              "text-document byte size follows UTF-8 content length");

        memset(buffer, 0, sizeof(buffer));
        check(read_string(thread, TPipe_Content_getBinaryBytes, content, 1, buffer, sizeof(buffer)) == TPIPE_OK &&
                  strcmp(buffer, "AQID") == 0,
              "base64 bytes accessor returns encoded ASCII data");
        memset(buffer, 0, sizeof(buffer));
        check(read_string(thread, TPipe_Content_getBinaryBytes, content, 2, buffer, sizeof(buffer)) == TPIPE_OK &&
                  strcmp(buffer, "s3://bucket/document.pdf") == 0,
              "cloud-reference bytes accessor returns URI data");
        memset(buffer, 0, sizeof(buffer));
        check(read_string(thread, TPipe_Content_getBinaryBytes, content, 3, buffer, sizeof(buffer)) == TPIPE_OK &&
                  strcmp(buffer, utf8_text) == 0,
              "text-document bytes accessor returns UTF-8 content");
        memset(buffer, 0, sizeof(buffer));
        int utf8_filename_size = sizeof(buffer);
        check(TPipe_Content_getBinaryFilename(thread, content, 3, buffer, &utf8_filename_size) == TPIPE_OK &&
                  strcmp(buffer, utf8_filename) == 0,
              "TextDocument filename preserves UTF-8 bytes");

        memset(buffer, 0, sizeof(buffer));
        int json_size = sizeof(buffer);
        check(TPipe_Content_binaryToBase64Json(thread, content, 0, buffer, &json_size) == TPIPE_OK &&
                  strstr(buffer, "AQID") != NULL,
              "JVM Bytes.toBase64 conversion remains available");
        memset(buffer, 0, sizeof(buffer));
        json_size = sizeof(buffer);
        check(TPipe_Content_binaryToBytesJson(thread, content, 1, buffer, &json_size) == TPIPE_OK &&
                  strstr(buffer, "data") != NULL && strstr(buffer, "1") != NULL && strstr(buffer, "2") != NULL,
              "JVM Base64String.toBytes conversion remains available");
        check(TPipe_Content_binaryToBase64Json(thread, content, 1, buffer, &json_size) ==
                  TPIPE_ERR_INVALID_ARGUMENT,
              "wrong-variant Base64 conversion preserves error result");
        check(TPipe_Content_binaryToBytesJson(thread, content, 0, buffer, &json_size) ==
                  TPIPE_ERR_INVALID_ARGUMENT,
              "wrong-variant byte conversion preserves error result");
        check(TPipe_Content_binaryToBytesJson(thread, content, 4, buffer, &json_size) == TPIPE_ERR_UNKNOWN,
              "invalid Base64 conversion preserves JVM decoder failure");
        check(TPipe_Content_getBinaryVariant(thread, content, 8) == TPIPE_ERR_INVALID_ARGUMENT,
              "out-of-range variant lookup preserves error result");

        memset(buffer, 0, sizeof(buffer));
        json_size = sizeof(buffer);
        check(TPipe_Content_getImagesJson(thread, content, buffer, &json_size) == TPIPE_OK &&
                  strstr(buffer, "raw.png") != NULL && strstr(buffer, "encoded.png") != NULL,
              "JVM image filter includes both image variants");
        memset(buffer, 0, sizeof(buffer));
        json_size = sizeof(buffer);
        check(TPipe_Content_getDocumentsJson(thread, content, buffer, &json_size) == TPIPE_OK &&
                  strstr(buffer, "s3://bucket/document.pdf") != NULL &&
                  strstr(buffer, "plain") != NULL &&
                  strstr(buffer, "default MIME document") != NULL,
              "JVM document filter includes CloudReference and TextDocument variants");

        check(TPipe_Content_addBinaryCloudReference(thread, TPIPE_ERR_INVALID_HANDLE,
                  "s3://bucket/invalid", "application/pdf", NULL) == TPIPE_ERR_INVALID_HANDLE,
              "variant insertion rejects invalid content handles");
        check(TPipe_Content_release(thread, content) == TPIPE_OK, "release MultimodalContent");
        check(TPipe_Content_getBinaryCount(thread, content) == TPIPE_ERR_INVALID_HANDLE,
              "released content handle is stale");
    }

    int teardown_ok = finish_runtime(thread);
    check(teardown_ok, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && teardown_ok ? 0 : 1;
}
