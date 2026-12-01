#define _POSIX_C_SOURCE 200809L
#include "graalvm_abi.h"

#include <ctype.h>
#include <dirent.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

typedef int (*handle_string_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*page_string_getter)(graal_isolatethread_t*, tpipe_handle_t, const char*, char*, int*);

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

static char* get_string(handle_string_getter getter, graal_isolatethread_t* thread, tpipe_handle_t handle) {
    int size = 0;
    if (getter(thread, handle, NULL, &size) != TPIPE_OK || size <= 0) return NULL;
    char* value = (char*)calloc((size_t)size, 1);
    if (value == NULL) return NULL;
    if (getter(thread, handle, value, &size) != TPIPE_OK) {
        free(value);
        return NULL;
    }
    value[size - 1] = '\0';
    return value;
}

static char* get_page_string(page_string_getter getter, graal_isolatethread_t* thread,
                             tpipe_handle_t handle, const char* relative_path) {
    int size = 0;
    if (getter(thread, handle, relative_path, NULL, &size) != TPIPE_OK || size <= 0) return NULL;
    char* value = (char*)calloc((size_t)size, 1);
    if (value == NULL) return NULL;
    if (getter(thread, handle, relative_path, value, &size) != TPIPE_OK) {
        free(value);
        return NULL;
    }
    value[size - 1] = '\0';
    return value;
}

static int write_file(const char* path, const char* contents) {
    FILE* file = fopen(path, "wb");
    if (file == NULL) return 0;
    size_t size = strlen(contents);
    int ok = fwrite(contents, 1, size, file) == size;
    if (fclose(file) != 0) ok = 0;
    return ok;
}

static int read_equals(const char* path, const char* expected) {
    FILE* file = fopen(path, "rb");
    if (file == NULL) return 0;
    char contents[512] = {0};
    size_t size = fread(contents, 1, sizeof(contents) - 1, file);
    int ok = fclose(file) == 0 && size == strlen(expected) && memcmp(contents, expected, size) == 0;
    return ok;
}

static int extract_revision(const char* json, char revision[TPIPE_SAVED_PAGE_REVISION_BUFFER_SIZE]) {
    const char* marker = "\"revision\":\"";
    const char* value = strstr(json, marker);
    if (value == NULL) return 0;
    value += strlen(marker);
    if (strlen(value) < 65) return 0;
    for (size_t i = 0; i < 64; ++i) {
        if (!isxdigit((unsigned char)value[i])) return 0;
        revision[i] = value[i];
    }
    if (value[64] != '"') return 0;
    revision[64] = '\0';
    return 1;
}

static void remove_tree(const char* path) {
    DIR* directory = opendir(path);
    if (directory == NULL) {
        (void)unlink(path);
        return;
    }
    struct dirent* entry;
    while ((entry = readdir(directory)) != NULL) {
        if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0) continue;
        char child[4096];
        int length = snprintf(child, sizeof(child), "%s/%s", path, entry->d_name);
        if (length <= 0 || (size_t)length >= sizeof(child)) continue;
        struct stat info;
        if (lstat(child, &info) == 0 && S_ISDIR(info.st_mode)) remove_tree(child);
        else (void)unlink(child);
    }
    (void)closedir(directory);
    (void)rmdir(path);
}

int main(void) {
    char root[] = "/tmp/tpipe-saved-pages-XXXXXX";
    if (mkdtemp(root) == NULL) {
        perror("mkdtemp");
        return 2;
    }
    char nested[4096];
    char page_path[4096];
    char notes_path[4096];
    (void)snprintf(nested, sizeof(nested), "%s/nested", root);
    (void)snprintf(page_path, sizeof(page_path), "%s/nested/page.bank", root);
    (void)snprintf(notes_path, sizeof(notes_path), "%s/notes.json", root);
    int files_ready = mkdir(nested, 0700) == 0 &&
        write_file(page_path, "{\"contextElements\":[\"before\"]}") && write_file(notes_path, "{}");
    check(files_ready, "prepare an isolated saved-page root with an unrelated JSON file");
    if (!files_ready) {
        remove_tree(root);
        return 2;
    }

    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create Graal isolate");
    if (isolate_status != 0 || thread == NULL) {
        remove_tree(root);
        return 2;
    }
    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    check(TPipe_TPipeConfig_setConfigDir(thread, root) == TPIPE_OK,
          "confine TPipe configuration to the temporary test directory");

    tpipe_handle_t handle = TPipe_LocalContextPersistence_create(thread, root);
    check(handle != 0, "create a persistence handle pinned to the temporary root");

    char* namespace_root = get_string(TPipe_LocalContextPersistence_getNamespaceRoot, thread, handle);
    check(namespace_root != NULL && strcmp(namespace_root, root) == 0, "return the pinned namespace root");
    free(namespace_root);

    char* inventory = get_string(TPipe_LocalContextPersistence_listSavedPagesJson, thread, handle);
    check(inventory != NULL && strstr(inventory, "nested/page.bank") != NULL && strstr(inventory, "notes.json") == NULL,
          "inventory includes only saved .bank documents");
    free(inventory);

    int page_size = 0;
    int page_status = TPipe_LocalContextPersistence_listSavedPagesPageJson(thread, handle, "page", 0, 1, NULL, &page_size);
    char* page_inventory = page_status == TPIPE_OK && page_size > 0 ? (char*)calloc((size_t)page_size, 1) : NULL;
    if (page_inventory != NULL) {
        page_status = TPipe_LocalContextPersistence_listSavedPagesPageJson(thread, handle, "page", 0, 1, page_inventory, &page_size);
        page_inventory[page_size - 1] = '\0';
    }
    check(page_status == TPIPE_OK && page_inventory != NULL && strstr(page_inventory, "\"total\":1") != NULL,
          "return filtered paged inventory using the size-query protocol");
    free(page_inventory);

    char* metadata = get_page_string(TPipe_LocalContextPersistence_metadataForSavedPageJson, thread, handle, "nested/page.bank");
    char revision[TPIPE_SAVED_PAGE_REVISION_BUFFER_SIZE] = {0};
    check(metadata != NULL && extract_revision(metadata, revision), "read metadata and capture its 64-character revision");
    free(metadata);

    char* document = get_page_string(TPipe_LocalContextPersistence_readSavedPageJson, thread, handle, "nested/page.bank");
    check(document != NULL && strstr(document, "\"status\":\"success\"") != NULL &&
              strstr(document, "before") != NULL,
          "read the saved page without loading it into ContextBank");
    free(document);

    char* current_revision_json = get_page_string(TPipe_LocalContextPersistence_revisionForSavedPageJson, thread, handle, "nested/page.bank");
    check(current_revision_json != NULL && strstr(current_revision_json, revision) != NULL,
          "return the same checked filesystem revision through the revision route");
    free(current_revision_json);

    const char* updated = "{\"contextElements\":[\"after\"]}";
    char new_revision[TPIPE_SAVED_PAGE_REVISION_BUFFER_SIZE] = {0};
    check(TPipe_LocalContextPersistence_replaceSavedPage(
              thread, handle, "nested/page.bank", revision, updated, NULL) == TPIPE_ERR_NULL_ARGUMENT &&
              read_equals(page_path, "{\"contextElements\":[\"before\"]}"),
          "reject a missing fixed-width revision output before mutating the page");
    int status = TPipe_LocalContextPersistence_replaceSavedPage(thread, handle, "nested/page.bank", revision, updated, new_revision);
    check(status == TPIPE_SAVED_PAGE_OK && strlen(new_revision) == 64 && strcmp(new_revision, revision) != 0,
          "replace executes once and returns the new revision in a fixed-width output");
    check(read_equals(page_path, updated), "replacement updates the original saved page");
    char updated_revision[TPIPE_SAVED_PAGE_REVISION_BUFFER_SIZE];
    memcpy(updated_revision, new_revision, sizeof(updated_revision));

    status = TPipe_LocalContextPersistence_replaceSavedPage(
        thread, handle, "nested/page.bank", revision, "{\"contextElements\":[\"stale\"]}", new_revision);
    check(status == TPIPE_SAVED_PAGE_REVISION_CONFLICT && read_equals(page_path, updated),
          "stale replacement reports conflict without changing the page");

    status = TPipe_LocalContextPersistence_replaceSavedPage(thread, handle, "nested/page.bank", updated_revision, "{broken", new_revision);
    check(status == TPIPE_SAVED_PAGE_INVALID && read_equals(page_path, updated),
          "invalid JSON is rejected without changing the page");
    const char* last_error = TPipe_getLastError(thread);
    check(last_error != NULL && strstr(last_error, "\"code\":-5") != NULL,
          "invalid mutation retains its diagnostic through the standard last-error route");

    document = get_page_string(TPipe_LocalContextPersistence_readSavedPageJson, thread, handle, "../outside.bank");
    check(document != NULL && strstr(document, "\"status\":\"invalid\"") != NULL,
          "reject traversal outside the pinned root");
    free(document);

    char latest_revision[TPIPE_SAVED_PAGE_REVISION_BUFFER_SIZE] = {0};
    current_revision_json = get_page_string(TPipe_LocalContextPersistence_metadataForSavedPageJson, thread, handle, "nested/page.bank");
    int have_latest_revision = current_revision_json != NULL && extract_revision(current_revision_json, latest_revision);
    free(current_revision_json);
    check(have_latest_revision, "obtain current revision before deletion");
    status = TPipe_LocalContextPersistence_deleteSavedPage(thread, handle, "nested/page.bank", latest_revision);
    check(status == TPIPE_SAVED_PAGE_OK && access(page_path, F_OK) != 0,
          "delete executes once and removes only the requested saved page");
    check(TPipe_LocalContextPersistence_deleteSavedPage(thread, handle, "nested/page.bank", latest_revision) == TPIPE_SAVED_PAGE_MISSING,
          "repeat delete reports missing without side effects");
    check(TPipe_LocalContextPersistence_release(thread, handle) == TPIPE_OK,
          "release persistence handle without deleting other files");
    check(access(notes_path, F_OK) == 0, "leave unrelated files intact after release");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down Graal isolate");
    remove_tree(root);

    printf("\n%d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
