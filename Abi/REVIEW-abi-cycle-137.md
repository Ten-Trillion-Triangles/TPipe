# Cycle 137 — DistributionGrid MemoryEnvelope + SummarizerContext

## Scope

2 new HandleKinds exposed via 35 new TPipe_* exports:

| Type | Fields | Breakdown |
|------|--------|-----------|
| `DistributionGridMemoryEnvelope` | 13 | 10 simple (Strings, Ints, Booleans) + 1 List<DistributionGridMemorySection> + 2 nested (ContextWindow, MiniBank) |
| `DistributionGridSummarizerContext` | 5 | All `val` (get-only — no setters) |

### Symbol count breakdown

- `DistributionGridMemoryEnvelope`: 2 lifecycle + 11 × 2 (str + List) + 2 × 2 (nested) = 28
- `DistributionGridSummarizerContext`: 2 lifecycle + 5 × 1 (get only) = 7
- **Total: 28 + 7 = 35** ✓

### Val-field limitation (SummarizerContext)

`DistributionGridSummarizerContext` has 5 `val`-only fields (`taskId`, `currentNodeId`, `targetNodeId`, `summaryBudget`, `summarySeed`). Kotlin compiles `val` to a final field with only a getter, so the existing `optionFieldSetJson` (which looks for `setX` methods) cannot mutate them. We expose get-only for cycle 137.

A future cycle can add a reflection-based field setter helper (`optionFieldSetValJson`) that writes directly to the final field via `Field.set` after removing the `final` modifier. This is a small infrastructure change (~30 lines) that would unblock all `val`-only types.

### List<MemorySection> hand-build (cycle 137 AOT extension)

Following the cycle 122/123/124/125/127/129/133 pattern, the `sections: MutableList<DistributionGridMemorySection>` field on `MemoryEnvelope` is exposed via:
- **get path**: hand-builds JSON for each `MemorySection` (5 simple fields), avoiding the AOT-stripped `$$serializer` issue
- **set path**: inline static call site `Util.deserialize<MutableList<DistributionGridMemorySection>>(text)` keeps the `$$serializer` reachable

### Reused HandleKinds

- `ContextWindow` (CONTEXT_WINDOW, exported as `TPipe_Context_create`/`_release` from earlier cycles)
- `MiniBank` (MINI_BANK, exported as `TPipe_MiniBank_create`/`_release` from earlier cycles)
- `DistributionGridMemorySection` (cycle 136, used as List element type)

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new enum entries (DISTRIBUTION_GRID_MEMORY_ENVELOPE, DISTRIBUTION_GRID_SUMMARIZER_CONTEXT)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 35 new bridge functions + hand-build for `MemorySection` in `optionFieldGetJson` List branch + set case in `optionFieldSetJsonList` for "sections" on MemoryEnvelope
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 35 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle137.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 2 new reflection entries
- `test/native/c/graalvm_abi.h` — 35 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_distribution_grid_memory_envelope_summarizer_cycle137_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 3m 18s` (one-shot, no earlyoom kill)
- C tests: cycle 137 ran 84 PASS / 0 FAIL
- Cumulative: 5057 PASS / 0 FAIL (was 4973 at cycle 136; +84 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 137

- All 13 fields of `DistributionGridMemoryEnvelope` (defaults + round-trips for 10 simple + List<MemorySection> + 2 nested handle pairs)
- `sections` list set + get with hand-built JSON for 2 MemorySection items (verified both simple fields and items appear)
- Nested handle pairs: default non-zero, set+get+identity, release
- All 5 fields of `DistributionGridSummarizerContext` (defaults only — no setters per val limitation)
- Error paths: 3 invalid-handle + 1 null-argument cases

## Val-only type deferral

For types with `val`-only fields (current: `DistributionGridSummarizerContext` only; future: more TBD), a `optionFieldSetValJson` helper is needed. Approximate implementation:

```kotlin
private fun optionFieldSetValJson(handle: Long, kind: HandleKind, fieldName: String, value: ByteArray): Int {
    // ... lookup target ...
    val field = target.javaClass.getDeclaredField(fieldName)
    field.isAccessible = true
    val modifiersField = Field::class.java.getDeclaredField("modifiers")
    modifiersField.isAccessible = true
    modifiersField.setInt(field, field.modifiers and Modifier.FINAL.inv())
    val arg: Any? = com.TTT.Util.deserialize<Any>(text)
    field.set(target, arg)
    return 0
}
```

~30 lines, infrastructure change. Not blocking — cycle 137 closes 5 fields via get-only.

## Deferred / out-of-scope (unchanged)

- `DistributionGridMemoryPolicy.summarizer` lambda (cycle 127)
- `PumpStation.summaryAgent` P2PInterface (cycle 127)
- `P2PAgentListing.container` interface + `.factory` lambda (cycle 131)
- `P2PTrustedRegistrySource.admissionFilter` lambda (cycle 131)
- `val`-only field setters (~30 lines of infrastructure) — see above
- ~30 other function-typed setters — all need lambda FFI / interface FFI work

## Remaining DistributionGrid value types (2 of 9 left after this cycle)

| Type | Fields | Notes |
|------|--------|-------|
| `DistributionGridEnvelope` | 21 | Largest; uses 3 nested P2PTransport + 1 MultimodalContent + several nested HandleKinds |
| `DistributionGridDurableState` | 8 | Wraps Envelope + 1 NESTED NULLABLE SessionRef |

## Cumulative

- Symbols exported: 2094 + 35 = 2129
- Tests: 5057 PASS / 0 FAIL
- HandleKinds: 60 (was 58)
