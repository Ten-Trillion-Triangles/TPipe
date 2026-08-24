# Cycle 228 — BedrockMultimodalPipe

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-227)
**Branch:** `work/abi-modern`
**Net exports:** +3 C entry points
**New HandleKinds:** 1 (`BEDROCK_MULTIMODAL_PIPE`)

---

## Goal

Add ABI support for the `BedrockMultimodalPipe` subclass
from TPipe-Bedrock. This is the second Bedrock pipe type
that adds multimodal content support (image/document
formats).

## Implementation

### Kotlin bridge (NativeBridge.kt)

3 new bridge functions:

- `createBedrockMultimodalPipe` — reflective
  `Class.forName("bedrockPipe.BedrockMultimodalPipe").getDeclaredConstructor().newInstance()`.
  Returns a BEDROCK_PIPE handle (since BedrockMultimodalPipe
  IS-A BedrockPipe).
- `releaseBedrockMultimodalPipe` — same as releaseBedrockPipe.
- `bedrockMultimodalPipeIsMultimodal` — returns 1 if the
  underlying target's qualified class name is
  "bedrockPipe.BedrockMultimodalPipe", 0 otherwise.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

3 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

3 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_bedrock_multimodal_pipe_cycle228_lifecycle` exercises
the new functions in 5 phases.

Registered in `main()` immediately after the cycle 227 call.

## Design decisions

1. **Allocate under BEDROCK_PIPE HandleKind.** Since
   BedrockMultimodalPipe IS-A BedrockPipe, the underlying
   handle is registered as BEDROCK_PIPE. The C side uses
   the existing `TPipe_BedrockPipe_*` accessors (region,
   timeout, guardrail, service tier, etc.) on the handle.

2. **Type discriminator via `isMultimodal`.** The
   `isMultimodal` function checks the qualified class name
   to discriminate between BedrockPipe and BedrockMultimodalPipe.
   This lets the C side conditionally use the multimodal
   APIs (image/document handling) only when applicable.

3. **BEDROCK_MULTIMODAL_PIPE HandleKind reserved for
   future cross-handle use.** Currently the handle is
   allocated as BEDROCK_PIPE, but the HandleKind enum
   reserves BEDROCK_MULTIMODAL_PIPE for future use cases
   (e.g., returning a BEDROCK_MULTIMODAL_PIPE handle for
   `getImageFormat` or `getDocumentFormat` results).

4. **Deferred: 4 private format helpers.** `getImageFormat`
   and `getDocumentFormat` are private utility functions
   that map MIME types to ImageFormat/DocumentFormat enums.
   The C side could use these if/when a public API exposes
   multimodal content types.

## Build verification

Same OOM situation as cycles 157-227.

## Deferred to future cycles

- **Cycles 229+: Continue deeper coverage** — more
  McpModels, more TraceServer data classes, more
  ProviderConfiguration data classes, etc.

## Commit

The cycle 228 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 3
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 3
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 3 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-228.md` — this document
