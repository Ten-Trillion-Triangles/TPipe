#define _XOPEN_SOURCE 700

#include "graalvm_abi.h"

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

static void finish_probe(int status, const char* fake_bin, const char* fake_ollama, const char* marker) {
    if (marker != NULL) {
        unlink(marker);
    }
    if (fake_ollama != NULL) {
        unlink(fake_ollama);
    }
    if (fake_bin != NULL) {
        rmdir(fake_bin);
    }
    fflush(stdout);
    fflush(stderr);
    _exit(status);
}

int main(void) {
    char temporary_directory[] = "/tmp/tpipe-abi-ollama-serve-XXXXXX";
    char* fake_bin = mkdtemp(temporary_directory);
    if (fake_bin == NULL) {
        fprintf(stderr, "FAIL: mkdtemp failed: %s\n", strerror(errno));
        return 1;
    }

    char fake_ollama[512];
    char marker[512];
    if (snprintf(fake_ollama, sizeof(fake_ollama), "%s/ollama", fake_bin) >= (int)sizeof(fake_ollama) ||
        snprintf(marker, sizeof(marker), "%s/serve-invoked", fake_bin) >= (int)sizeof(marker)) {
        fprintf(stderr, "FAIL: temporary test paths were too long\n");
        rmdir(fake_bin);
        return 1;
    }

    FILE* fake_executable = fopen(fake_ollama, "w");
    int stub_setup_failed = fake_executable == NULL;
    if (!stub_setup_failed &&
        fputs("#!/bin/sh\n: > \"$TPIPE_OLLAMA_SERVE_MARKER\"\nexit 0\n", fake_executable) == EOF) {
        stub_setup_failed = 1;
    }
    if (fake_executable != NULL) {
        if (fclose(fake_executable) != 0) {
            stub_setup_failed = 1;
        }
        fake_executable = NULL;
    }
    if (!stub_setup_failed && chmod(fake_ollama, S_IRUSR | S_IWUSR | S_IXUSR) != 0) {
        stub_setup_failed = 1;
    }
    if (stub_setup_failed) {
        fprintf(stderr, "FAIL: could not prepare safe ollama stub: %s\n", strerror(errno));
        unlink(fake_ollama);
        rmdir(fake_bin);
        return 1;
    }

    /* This probe owns its process. Keep PATH restricted for the full lifetime
     * so an untracked serve coroutine can never fall through to real Ollama. */
    if (setenv("PATH", fake_bin, 1) != 0 || setenv("TPIPE_OLLAMA_SERVE_MARKER", marker, 1) != 0) {
        fprintf(stderr, "FAIL: could not isolate child process environment: %s\n", strerror(errno));
        finish_probe(1, fake_bin, fake_ollama, marker);
    }

    int failed = 0;
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    if (isolate_status != 0 || thread == NULL) {
        fprintf(stderr, "FAIL: graal_create_isolate returned %d\n", isolate_status);
        failed = 1;
    }

    tpipe_handle_t pipe = 0;
    if (!failed) {
        int status = TPipe_init(thread, NULL);
        if (status != TPIPE_OK) {
            fprintf(stderr, "FAIL: TPipe_init returned %d\n", status);
            failed = 1;
        }
    }

    if (!failed) {
        pipe = TPipe_OllamaPipe_create(thread);
        if (pipe == 0) {
            fprintf(stderr, "FAIL: TPipe_OllamaPipe_create returned null\n");
            failed = 1;
        }
    }

    if (!failed) {
        int status = TPipe_OllamaPipe_serve(thread, pipe);
        if (status != TPIPE_OK) {
            fprintf(stderr, "FAIL: valid TPipe_OllamaPipe_serve returned %d\n", status);
            failed = 1;
        }
    }

    int marker_seen = 0;
    if (pipe != 0) {
        const struct timespec interval = {.tv_sec = 0, .tv_nsec = 10000000};
        for (int attempt = 0; attempt < 500; ++attempt) {
            if (access(marker, F_OK) == 0) {
                marker_seen = 1;
                break;
            }
            nanosleep(&interval, NULL);
        }
    }
    if (marker_seen) {
        puts("PASS: valid C ABI serve call launched only the isolated ollama stub");
    } else {
        fprintf(stderr, "FAIL: isolated ollama stub was not invoked\n");
        failed = 1;
    }

    if (!failed) {
        puts("PASS: Ollama serve ABI entrypoint reflective dispatch");
    }
    /* OllamaPipe.serve() intentionally launches an untracked Dispatchers.IO
     * job and returns before that job completes. Terminate this disposable
     * probe process instead of shutting down shared dispatchers prematurely. */
    finish_probe(failed ? 1 : 0, fake_bin, fake_ollama, marker);
}
