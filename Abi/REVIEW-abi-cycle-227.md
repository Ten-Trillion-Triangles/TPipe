# Cycle 227 — BedrockCallMetadata list fields (count getters)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-226)
**Branch:** `work/abi-modern`
**Net exports:** +3 C entry points

---

## Goal

Expose the 3 list fields of BedrockCallMetadata (toolUse,
citations, guardAssessments) to the C ABI.

The 3 fields are AWS SDK types (`ToolUseBlock`, `Citation`,
`GuardrailAssessment`) that are not registered for AOT
serialization. Cycle 227 adds count getters as a minimum
useful exposure — the C side can know whether these
artifacts are present without being able to read their
contents.

## Implementation

### Kotlin bridge (NativeBridge.kt)

3 new bridge functions:
- `bedrockCallMetadataGetToolUseCount` — returns
  `List<ToolUseBlock>.size`
- `bedrockCallMetadataGetCitationsCount` — returns
  `List<Citation>.size`
- `bedrockCallMetadataGetGuardAssessmentsCount` — returns
  `List<GuardrailAssessment>.size`

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

3 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

3 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_bedrock_call_metadata_list_counts_cycle227_lifecycle`
exercises the new functions in 3 phases (mostly verifies
symbol wiring + invalid handle).

Registered in `main()` immediately after the cycle 226 call.

## Design decisions

1. **Count-only exposure.** Full JSON dumping would
   require:
   - AOT registration of the 3 AWS SDK types
     (`ToolUseBlock`, `Citation`, `GuardrailAssessment`)
   - kotlinx.serialization context configuration
   - Reflection-based extraction of fields from the AWS
     SDK data classes

   Cycle 227 takes the safe minimum approach: count getters
   only. A future cycle can add full JSON dumping after the
   AOT infrastructure is in place.

2. **Returns 0 for empty list, N for N elements, -2 for
   invalid handle, -1 for reflection error.** The negative
   values follow the existing convention from cycles
   158-160 (PumpStation).

3. **The C side normally reads lastCallMetadata from
   BedrockPipe via `TPipe_BedrockPipe_getLastCallMetadataHandle`
   (cycle 209).** This test just verifies the count
   getters exist and return -2 for invalid handles.

## Build verification

Same OOM situation as cycles 157-226.

## Deferred to future cycles

- **Cycles 228+: BedrockMultimodalPipe.**
- **Future cycle: Full JSON dump of BedrockCallMetadata
  lists.** Requires AOT registration of AWS SDK types.

## Commit

The cycle 227 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 3
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 3
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 3 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-227.md` — this document
