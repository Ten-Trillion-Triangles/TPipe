# Cycle 66 — LoreBook setters + new fields

## Goal

Complete the LoreBook C ABI. The original cycle-4 API
exposed `addLoreBook`, `getLoreBookValue`,
`getLoreBookWeight`, `getLoreBookKeyCount`,
`getLoreBookKeyAt`, and `removeLoreBook`. But:

1. There were no setters for `value` and `weight` — only
   getters.
2. The 3 fields added to `LoreBook` after cycle 4
   (`linkedKeys`, `aliasKeys`, `requiredKeys`) were never
   exposed via the C ABI.
3. The `combineValue` method (added later) was not
   exposed.

Cycle 66 fills in all these gaps.

## New symbols (9)

| set / get | field |
|-----------|-------|
| `TPipe_Context_setLoreBookValue` | `value` |
| `TPipe_Context_setLoreBookWeight` | `weight` |
| `TPipe_Context_loreBookGetLinkedKeysJson` | `linkedKeys` |
| `TPipe_Context_loreBookSetLinkedKeysJson` | `linkedKeys` |
| `TPipe_Context_loreBookGetAliasKeysJson` | `aliasKeys` |
| `TPipe_Context_loreBookSetAliasKeysJson` | `aliasKeys` |
| `TPipe_Context_loreBookGetRequiredKeysJson` | `requiredKeys` |
| `TPipe_Context_loreBookSetRequiredKeysJson` | `requiredKeys` |
| `TPipe_Context_loreBookCombineValue` | (method) |

## Source mods

### New bridge methods (Kotlin)

All 9 methods in `NativeBridge.kt`. The `get*Json`
methods serialize the field to a JSON array of strings
and copy it to the C buffer; the `set*Json` methods
deserialize the JSON array and overwrite the field. The
`combineValue` method delegates to the existing
`LoreBook.combineValue()` Kotlin method.

### New C entry points (Java @CEntryPoint)

9 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.
The `get*Json` entry points use the standard
`(buffer, bufferSize)` out-param pattern.

**Bug fix during implementation:** the original
`bufferSize.write(sizeHolder[0])` call would segfault if
the C side passed `NULL` for `bufferSize` (e.g. for a
size-only query). Fixed by guarding with
`if (bufferSize.isNonNull()) bufferSize.write(...)`. The
same fix was applied to all 3 `get*Json` entry points.

### C header

`graalvm_abi.h` gained 9 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained `test_lore_book_setters_cycle66_lifecycle`
covering:

- `setLoreBookValue` round-trip
- `setLoreBookWeight` round-trip
- `set/getLoreBookLinkedKeysJson` round-trip
- `set/getLoreBookAliasKeysJson` round-trip
- `set/getLoreBookRequiredKeysJson` round-trip
- `loreBookCombineValue` (verifies the combined value
  contains both originals)
- Negative test: set/get on non-existent key returns -5
- Negative test: set with invalid JSON returns -5

## Test results

```
[lore book setters + new fields cycle 66]
  PASS  TPipe_Context_setLoreBookValue                          round-trip
  PASS  TPipe_Context_setLoreBookWeight                         round-trip
  PASS  TPipe_Context_loreBookSetLinkedKeysJson                 round-trip
  PASS  TPipe_Context_loreBookSetAliasKeysJson                  round-trip
  PASS  TPipe_Context_loreBookSetRequiredKeysJson               round-trip
  PASS  TPipe_Context_loreBookCombineValue                      combined value
  PASS  TPipe_Context_setLoreBookValue (nonexistent)            rc=-5
  PASS  TPipe_Context_loreBookSetLinkedKeysJson (invalid JSON)  rc=-5
```

**Full suite:** 1955 PASS / 0 FAIL (up from 1928 in cycle 65
= +27 new assertions).

## Findings during implementation

1. **NULL `bufferSize` segfault.** The first build of
   cycle 66 had a regression: passing `NULL` for
   `bufferSize` (as a size-only query) caused a segfault
   in `bufferSize.write(sizeHolder[0])`. Fixed with a
   null check.

2. **The full test count was lower than expected (1735
   vs. 1928) on the first build** because the test
   process crashed mid-cycle-66-test, so subsequent tests
   didn't run. After fixing the NULL `bufferSize` issue,
   the test count went back up to 1955 (and the count
   above matches the new total).

3. **JSON deserialization with kotlinx.serialization
   works in native mode.** The `set*Json` methods use
   `com.TTT.Util.deserialize<List<String>>(json)` which
   internally calls kotlinx.serialization. The previous
   AOT metadata fix (cycle 65) covered this path.

## Next step

Remaining work for 1:1 ABI coverage:

1. **ProviderInterface bridge** — a common interface for
   all LLM providers; not yet bridged to the C ABI.
2. **PcpContext handle** — replace JSON wrappers with
   handle API.
3. **PathObject handle** — path object as a handle.
4. **P2PGlobalAuthMechanism + PathDescriptionList.**

## ABI symbol count

Before cycle 66: 785 TPipe_* function symbols.
After cycle 66:  794 TPipe_* function symbols (785 + 9 new
exports).
