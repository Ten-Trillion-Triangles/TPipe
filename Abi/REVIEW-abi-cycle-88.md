# Cycle 88 — DistributionGrid bindings + collection getters

## Goal

Expose 8 more read-only accessors on DistributionGrid that
the C ABI was missing: 2 binding-key strings (router, worker)
and 6 collection views (peer keys, bootstrap IDs, discovery IDs,
active lease IDs) returned as JSON string arrays.

## New symbols (9)

| symbol | purpose |
|--------|---------|
| `TPipe_DistributionGrid_getRouterBindingKey` | nullable string |
| `TPipe_DistributionGrid_getWorkerBindingKey` | nullable string |
| `TPipe_DistributionGrid_getLocalPeerKeysJson` | JSON string array |
| `TPipe_DistributionGrid_getExternalPeerKeysJson` | JSON string array |
| `TPipe_DistributionGrid_getBootstrapRegistryIdsJson` | JSON string array |
| `TPipe_DistributionGrid_getBootstrapCatalogSourceIdsJson` | JSON string array |
| `TPipe_DistributionGrid_getDiscoveredRegistryIdsJson` | JSON string array |
| `TPipe_DistributionGrid_getDiscoveredNodeIdsJson` | JSON string array |
| `TPipe_DistributionGrid_getActiveRegistryLeaseIdsJson` | JSON string array |

## Source mods

### New bridge methods (Kotlin)

8 new methods in `NativeBridge.kt`. The binding-key getters
call the public `getRouterBindingKey()` / `getWorkerBindingKey()`
methods directly. The collection getters call the public
`getLocalPeerKeys()` / `getExternalPeerKeys()` / etc. methods
and serialize the `List<String>` to a JSON array via a
shared private helper `distributionGridListToJson`.

### New C entry points (Java @CEntryPoint)

8 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The
7 string-out params follow the standard
`readOutBuf` + `writeOutResult` helper pattern from cycle 80.

### C header

`graalvm_abi.h` gained 8 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_distribution_grid_collection_getters_cycle88_lifecycle`
covering:

* 2 binding-key default-empty checks (router, worker)
* 7 collection default-empty (`[]`) checks via a table-driven
  loop with `names[]` and `getters[]` arrays
* 2 negative-path tests (invalid handle + NULL bufferSize)

## Test results

2491 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — cycle 89 will likely target the
   remaining DistributionGrid collection views
   (BootstrapCatalogSourceStatuses, PublicListingAutoRenewIds,
   PublicListingAutoRenewStatuses) and the SummaryAgent /
   TrustVerifier / DurableStore getters.
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (see cycle 80 review).

## ABI symbol count

Before cycle 88: 948 TPipe_* function symbols.
After cycle 88:  956 TPipe_* function symbols (948 + 8 new
exports).
