# Cycle 69 — PcpContext per-list option accessors

## Goal

The global `PcpContext` contains 3 option lists
(`stdioOptions`, `tpipeOptions`, `httpOptions`). Before
this cycle the C side could only manipulate the lists via
the full `getGlobalContextJson` / `setGlobalContextJson`
round-trip — read the whole context, modify it in JSON,
write the whole context back. Cycle 69 adds per-list add
/ count / get / clear accessors so the C side can build
up a context incrementally.

## New symbols (11)

| category | stdio | tpipe | http |
|----------|-------|-------|------|
| add | `addStdioOptionJson` | `addTPipeOptionJson` | `addHttpOptionJson` |
| count | `getStdioOptionCount` | `getTPipeOptionCount` | `getHttpOptionCount` |
| get | `getStdioOptionJson` | `getTPipeOptionJson` | `getHttpOptionJson` |
| clear | `clearStdioOptions` | `clearTPipeOptions` | `clearHttpOptions` |

## Source mods

### New bridge methods (Kotlin)

11 new methods in `NativeBridge.kt`. Each `add*OptionJson`
method deserializes the option from JSON, looks up the
global context, appends to the appropriate list, and
writes the context back via
`PcpRegistry.updateGlobalContext(ctx)`. Each `get*OptionJson`
method serializes the option at the given index. The
`clear*Options` methods clear the list in place.

The `updateGlobalContext` call is wrapped in
`runBlocking` because it suspends.

### New C entry points (Java @CEntryPoint)

11 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 11 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained `test_pcp_registry_options_cycle69_lifecycle`
covering:

- Start from clean context
- Add stdio option, verify count
- Read stdio option back as JSON (round-trip)
- Add tpipe option
- Add http option
- Add a 2nd stdio option, verify list grows
- Out-of-range index returns -5
- Invalid JSON returns -5
- Clear stdio (only) — tpipe and http unaffected
- Full clear at the end

## Test results

```
[pcp registry options cycle 69]
  PASS  all counts after clear                              = 0/0/0
  PASS  stdio count after add                               = 1
  PASS  stdio JSON                                          round-trip
  PASS  tpipe count after add                               = 1
  PASS  http count after add                                = 1
  PASS  stdio count after 2nd add                           = 2
  PASS  getStdioOptionJson (out-of-range)                   rc=-5
  PASS  addStdioOptionJson (invalid JSON)                   rc=-5
  PASS  clearStdio (tpipe+http unaffected)                  selective
  PASS  all counts after full clear                         = 0/0/0
```

**Full suite:** 2009 PASS / 0 FAIL (up from 1986 in cycle 68
= +23 new assertions). **Crossed the 2000-PASS mark.**

## Findings during implementation

1. **kotlinx-serialization emits JSON with spaces after
   colons** (e.g. `"command": "ls"` instead of
   `"command":"ls"`). The C test had to use `strstr` for
   `"command"` and `"ls"` separately instead of
   `"command":"ls"` (no space). This is a kotlin
   default; future C tests should use looser matching.

2. **`PcpRegistry.globalContext` is publicly accessible**
   as a property. The bridge reads it directly, modifies
   the appropriate list, and writes back via
   `updateGlobalContext` to ensure any other consumers see
   the updated state.

3. **Out-of-range index returns -5 (INVALID_ARGUMENT)**
   rather than crashing. The C test exercises this with
   index 99 on a list of 2.

## Next step

Remaining work for 1:1 ABI coverage:

1. **PathObject as a handle** (currently add/remove only
   via JSON) — per-field accessors would let the C side
   set individual fields without re-serializing the full
   path.
2. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
3. **Other deep-dive findings** — continue auditing
   uncovered areas.

## ABI symbol count

Before cycle 69: 800 TPipe_* function symbols.
After cycle 69:  811 TPipe_* function symbols (800 + 11 new
exports).
