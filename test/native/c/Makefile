# TPipe GraalVM Native ABI — C test build
#
# Builds the C smoke test against the .so produced by `./gradlew tpipeAbiSharedLibrary`.
# Usage:
#   make            # builds test_tpipe_abi
#   make test       # builds and runs
#   make clean      # removes the build artifact
#
# Assumes the .so is at $(TPIPE_SO) — adjust if the Gradle build puts it elsewhere.

CC      ?= cc
CFLAGS  ?= -O0 -g -Wall -Wextra -std=c11 -fPIC
LDFLAGS ?=

# Path to the .so. Default: the Gradle build's native-image output.
TPIPE_SO ?= ../../../build/native-image/libtpipe-abi.so

# The smoke test binary.
BIN     = test_tpipe_abi
SRC     = test_tpipe_abi.c
HDR     = graalvm_abi.h

.PHONY: all clean test

all: $(BIN)

$(BIN): $(SRC) $(HDR)
	$(CC) $(CFLAGS) -I. $(SRC) -o $(BIN) -L$(dir $(TPIPE_SO)) -ltpipe-abi $(LDFLAGS) \
		-Wl,-rpath,$(abspath $(dir $(TPIPE_SO)))

test: $(BIN)
	LD_LIBRARY_PATH=$(abspath $(dir $(TPIPE_SO))):$$LD_LIBRARY_PATH ./$(BIN)

clean:
	rm -f $(BIN)
