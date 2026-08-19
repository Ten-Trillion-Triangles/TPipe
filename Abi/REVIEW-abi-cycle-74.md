# Cycle 74 — AuthRegistry direct access

## Goal

Expose `com.TTT.Config.AuthRegistry` directly on the C
ABI. Before this cycle the C side could only register
auth tokens via `TPipe_TPipeConfig_addRemoteAuth` (which
is a thin wrapper). The C side had no way to:
- Read a token back
- Remove a specific token
- Count the registered tokens
- Clear the registry

Cycle 74 adds 5 new symbols that give the C side full
access to the AuthRegistry backing store.

## New symbols (5)

| symbol | purpose |
|--------|---------|
| `TPipe_AuthRegistry_registerToken` | register a (address, token) pair |
| `TPipe_AuthRegistry_getToken` | look up a token by address |
| `TPipe_AuthRegistry_removeToken` | remove a specific token |
| `TPipe_AuthRegistry_clear` | clear all tokens |
| `TPipe_AuthRegistry_size` | count registered tokens |

## Source mods

### TPipe source modification

Added a `size` property to `AuthRegistry.kt`:

```kotlin
val size: Int get() = tokenMap.size
```

The other AuthRegistry functions (registerToken,
getToken, removeToken, clear) were already public, so
the bridge just delegates to them.

### New bridge methods (Kotlin)

5 new methods in `NativeBridge.kt`, all thin delegates
to `AuthRegistry`.

### New C entry points (Java @CEntryPoint)

5 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 5 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained `test_auth_registry_cycle74_lifecycle`
covering:

- Start with clean registry (size = 0)
- Register 2 tokens
- Verify size = 2
- Get both tokens back (round-trip)
- Get non-existent returns empty string
- Remove one token, verify size = 1
- Clear all, verify size = 0

## Test results

```
[auth registry cycle 74]
  PASS  authRegistrySize (after clear)                     = 0
  PASS  authRegistrySize (after 2 registers)               = 2
  PASS  getToken(1)                                        round-trip
  PASS  getToken(2)                                        round-trip
  PASS  getToken(nonexistent)                              empty for unknown
  PASS  authRegistrySize                                   = 1 after remove
  PASS  authRegistrySize                                   = 0 after clear
```

**Full suite:** 2111 PASS / 0 FAIL (up from 2094 in cycle 73
= +17 new assertions).

## Findings during implementation

1. **AuthRegistry had no public `size` property.** The
   bridge adds a `val size: Int get() = tokenMap.size`
   property (1 line) so the C side can enumerate the
   token map.

2. **No feature gate change.** AuthRegistry is part of
   `com.TTT.Config`, which is in the CORE feature group.
   No new feature toggle was needed.

3. **The pre-existing `TPipe_TPipeConfig_addRemoteAuth`
   remains a valid alternative.** It's a thin wrapper
   that delegates to AuthRegistry.registerToken. The C
   side can use either entry point; the new ones are
   strictly more powerful (they can also read, remove,
   count, and clear).

## Next step

Remaining work for 1:1 ABI coverage:

1. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change. Now that AuthRegistry is
   directly exposed, the C side can pre-populate tokens
   before activating a global auth mechanism from
   Kotlin, which may mitigate the practical need for this
   feature.
2. **Other deep-dive findings** — continue auditing
   uncovered areas. The remaining work is in obscure
   edge cases (per-field accessors on private fields,
   complex nested objects, etc.) or in features that
   require FFI for Kotlin lambdas.

## ABI symbol count

Before cycle 74: 836 TPipe_* function symbols.
After cycle 74:  841 TPipe_* function symbols (836 + 5 new
exports).
