# Cycle 97 — AuthRegistry list views

## Goal

Expose 2 read-only accessors that return the full contents of
the AuthRegistry's private `tokenMap: ConcurrentHashMap<String,
String>`. The C side can now inspect all stored credentials in
one call without round-tripping per-address probes.

## New symbols (2)

| symbol | purpose |
|--------|---------|
| `TPipe_AuthRegistry_getAllAddressesJson` | JSON array of all registered addresses |
| `TPipe_AuthRegistry_getAllTokensJson` | JSON object mapping address -> token |

## Source mods

### New bridge methods (Kotlin)

2 new methods in `NativeBridge.kt`. Both use Java reflection
on the private `tokenMap: ConcurrentHashMap` field. The
addresses are already lowercased + trimmed (the registry
normalizes them on insert), so the bridge emits them as-is.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`,
following the standard `readOutBuf` + `writeOutResult` helper
pattern with explicit `bufferSize.isNull()` guard.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block.

### C test

`test_asymmetric_getters_cycle95_lifecycle` was extended with
4 checks for the new AuthRegistry list views:

* `getAllAddressesJson` default = `[]`
* `getAllTokensJson` default = `{}`
* `getAllTokensJson` round-trip with registerToken

## Test results

2564 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 98 will likely target the
   Junction workflowState getters (`getCurrentPhase`,
   `getMemoryPolicyJson`) or PumpStation `additionalHarnessAgentSlots`
   item accessors.
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 97: 976 TPipe_* function symbols.
After cycle 97:  978 TPipe_* function symbols (976 + 2 new
exports).
