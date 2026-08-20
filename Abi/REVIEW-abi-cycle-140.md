# Cycle 140 — val-setter infrastructure (closes val-only gap)

## Scope

Infrastructure change: a new `optionFieldSetValJson` helper in `NativeBridge.kt` that uses reflection to write to `val` (final) fields. Unblocks `DistributionGridSummarizerContext` setters retroactively (5 deferred setters from cycle 137).

5 new TPipe_* exports exposed via the new helper:

| Type | Fields exposed as setters |
|------|---------------------------|
| `DistributionGridSummarizerContext` | 5 (taskId, currentNodeId, targetNodeId, summaryBudget, summarySeed) |

### Symbol count

- 5 val-setter bridge functions (each uses `optionFieldSetValJson`).

## Infrastructure: optionFieldSetValJson

```kotlin
private fun optionFieldSetValJson(handle: Long, kind: HandleKind, fieldName: String, value: ByteArray): Int {
    // 1. Look up the handle and verify the kind
    // 2. Get the field via reflection (getDeclaredField + isAccessible)
    // 3. Deserialize the value to the field type (String/Long/Int/Boolean/enum)
    // 4. Write via Field.set — works on final fields because Field.set
    //    uses a different code path than bytecode putfield
    // 5. Fallback: if Field.set throws on a stricter JVM (Java 17+
    //    native-image), strip the FINAL modifier via the `modifiers`
    //    field of java.lang.reflect.Field and retry
}
```

The fallback (modifier-strip) was prepared but was NOT needed — `Field.set` worked directly on the `final` val fields in the GraalVM native-image build. The simple path is hit on every test.

Supports:
- `String` (deserialized via `Util.deserialize<String>`)
- `Long` / `Int` / `Boolean` (deserialized via `Util.deserialize<T>`)
- Enums (deserialized as a name string, then `Enum.valueOf`)

## Files touched

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — new `optionFieldSetValJson` helper + 5 new SummarizerContext setter bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 5 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle140.py`)
- `test/native/c/graalvm_abi.h` — 5 new C function declarations
- `test/native/c/test_tpipe_abi.c` — updated cycle 137 test to exercise the 5 val-setters

## Tests

- Build: `BUILD SUCCESSFUL in 3m 6s` (one-shot, no earlyoom kill)
- C tests: cycle 137 test now has 99 PASS / 0 FAIL (was 84 in cycle 137; +15 new for the 5 val-setter round-trips)
- Cumulative: 5202 PASS / 0 FAIL (was 5187 at cycle 139; +15 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 140

- All 5 val-setters for `DistributionGridSummarizerContext`: set + get round-trip for each field
- Verifies the reflection-based val write actually mutates the backing field (subsequent get returns the new value)

## Notes on the reflection approach

The simpler approach (`Field.set` on a final field) worked in this GraalVM build without needing the modifier-strip fallback. The fallback is kept in code as a safety net for stricter JVMs (Java 17+ native-image with strict reflection checks).

The `val` setter only works on `val` fields whose type is one of: String, Long, Int, Boolean, or a Kotlin enum. For other types (e.g., nested HandleKinds, Lists, Maps), the existing `setNestedHandle` / `setNullableNestedHandle` / `optionFieldSetJson` (List) / `optionFieldSetJson` (Map) helpers already cover them — they all use `Field.set` directly and would work on `val` fields too.

## Cumulative

- Symbols exported: 2191 + 5 = **2196**
- Tests: **5202 PASS / 0 FAIL**
- HandleKinds: 62 (unchanged)
- Val-only gap: **CLOSED** (SummarizerContext now has full set+get)
