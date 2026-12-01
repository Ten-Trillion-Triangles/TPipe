# Cycle 73 — P2PDescriptor.contextProtocolSchema

## Goal

Fill a small gap in the P2PDescriptor per-field accessors.
The cycle-43 P2PDescriptor coverage shipped accessors for
most fields but missed `contextProtocolSchema` (the
schema-of-schema field). Cycle 73 adds the missing 2
symbols.

## New symbols (2)

| field | set | get |
|-------|-----|-----|
| `contextProtocolSchema` (String) | `p2pDescriptorSetContextProtocolSchema` | `p2pDescriptorGetContextProtocolSchema` |

## Source mods

### New bridge methods (Kotlin)

2 new methods in `NativeBridge.kt`. Both follow the
standard P2PDescriptor per-field pattern: resolve the
descriptor handle, get the underlying object, and read /
write the field.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_p2p_descriptor_context_protocol_schema_cycle73_lifecycle`
covering:

- Default value (empty string)
- Round-trip set → get
- Negative: invalid handle returns -2

## Test results

```
[p2p descriptor context protocol schema cycle 73]
  PASS  getContextProtocolSchema                            default empty
  PASS  set/getContextProtocolSchema                        round-trip
  PASS  getContextProtocolSchema (invalid handle)           rc=-2
  PASS  setContextProtocolSchema (invalid handle)           rc=-2
```

**Full suite:** 2094 PASS / 0 FAIL (up from 2083 in cycle 72
= +11 new assertions).

## Findings during implementation

1. **This was a small gap from a previous cycle.** The
   cycle-43 P2PDescriptor per-field accessors covered 17+
   fields but missed `contextProtocolSchema`. This cycle
   completes the per-field coverage.

2. **The deep audit found this gap.** P2PDescriptor has 22
   fields, and the C ABI now has accessors for all 22.
   The cycle-73 gap was the only one left.

## Next step

Remaining work for 1:1 ABI coverage:

1. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
2. **Other deep-dive findings** — continue auditing
   uncovered areas. The remaining work is in obscure
   edge cases (per-field accessors on private fields,
   complex nested objects, etc.) or in features that
   require FFI for Kotlin lambdas.

The main user-facing features of P2PDescriptor are now
fully covered.

## ABI symbol count

Before cycle 73: 834 TPipe_* function symbols.
After cycle 73:  836 TPipe_* function symbols (834 + 2 new
exports).
