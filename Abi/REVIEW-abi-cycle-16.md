# Cycle 16 — P2P distributed (P2PRegistry, P2PStdioHost, P2PHostedRegistry)

## Scope

Three public surfaces from `com.TTT.P2P`:

1. **`com.TTT.P2P.P2PRegistry`** — the process-wide singleton that holds
   client-side agent listings, request templates, the global auth gate,
   and the trusted-registry import state. Cycle 16 exposes the
   inspectable state, the load/remove/clear mutators, the trusted-source
   counter, and the auth-mechanism clear.
2. **`com.TTT.P2P.P2PStdioHost`** — the stdio host singleton. Exposes
   `runOnce` and `runLoop` so a C host can drive a single P2P RPC
   exchange over stdin/stdout.
3. **`com.TTT.P2P.P2PHostedRegistry`** — the per-instance hosted-registry
   class. Exposes `create` / `release` / `getListingCount` /
   `listListingsJson` for cycle 16. The deeper CRUD (upsert, search,
   audit, P2PHostedRegistryClient) lands in cycle 20.

## Symbols added (16)

### P2PRegistry (10 symbols, no handle — singleton access via thread only)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 1  | `TPipe_P2PRegistry_listClientAgentCount`             | Number of imported client agents              |
| 2  | `TPipe_P2PRegistry_getClientAgentNameAt`             | Name at index (string)                         |
| 3  | `TPipe_P2PRegistry_getClientAgentJson`              | Full P2PDescriptor for one agent (JSON)        |
| 4  | `TPipe_P2PRegistry_loadAgentsJson`                  | Load a JSON array of P2PDescriptor objects     |
| 5  | `TPipe_P2PRegistry_removeClientAgent`               | Remove one client agent by name                |
| 6  | `TPipe_P2PRegistry_clearClientAgents`               | Drop every client agent                       |
| 7  | `TPipe_P2PRegistry_clearGlobalAuthMechanism`        | Clear the global auth gate                    |
| 8  | `TPipe_P2PRegistry_executeP2pRequestJson`           | Run a request; return response as JSON         |
| 9  | `TPipe_P2PRegistry_getTrustedRegistrySourceCount`   | Number of trusted sources                    |
| 10 | `TPipe_P2PRegistry_clearTrustedRegistryImportState` | Reset all trusted-source state                 |

### P2PStdioHost (2 symbols, no handle)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 11 | `TPipe_P2PStdioHost_runOnce`                        | Process one P2P request from stdin            |
| 12 | `TPipe_P2PStdioHost_runLoop`                        | Loop processing P2P requests from stdin       |

### P2PHostedRegistry (4 symbols, per-instance handle)

| #  | C symbol                                            | What it does                                  |
|----|-----------------------------------------------------|-----------------------------------------------|
| 13 | `TPipe_P2PHostedRegistry_create`                    | Construct a new hosted registry                |
| 14 | `TPipe_P2PHostedRegistry_release`                   | Release the handle                            |
| 15 | `TPipe_P2PHostedRegistry_getListingCount`           | Number of listings in the store                |
| 16 | `TPipe_P2PHostedRegistry_listListingsJson`          | List all listings as a JSON array             |

## Design decisions

### JSON-based exchange for complex types

`P2PDescriptor`, `P2PRequest`, `P2PResponse`, and the trusted-registry
sources are all `@Serializable` data classes. The C ABI exchanges them
as JSON via `com.TTT.Util.serialize` / `deserialize`. The host constructs
or parses the JSON in C (using any JSON library) and the bridge handles
the kotlinx-serialization round trip. This avoids wiring every field
through a typed accessor pair — the C side gets full structured access
without us hand-coding 30+ accessors per data type.

### P2P feature flag enabled

`TpipeAbiFeatures.P2P` was set to `false` in cycles 1-15. Cycle 16
flips it to `true` in both `TpipeAbiFeatures.java` and
`TpipeAbiFeature.kt`. The bridge gates each call on this flag and
returns `TPIPE_ERR_FEATURE_DISABLED (-7)` when off.

### P2PRegistry.listClientAgents() bypassed to avoid deepCopy

`P2PRegistry.listClientAgents()` does an `it.deepCopy<P2PDescriptor>()`
which uses `kotlin.reflect` to copy every field. Native-image AOT strips
the reflect-config for `P2PDescriptor` properties, leading to
`KotlinReflectionInternalError` at runtime.

The cycle-16 fix is to read the private `clientAgentList: MutableMap<String, P2PDescriptor>`
field directly via `getDeclaredField` + `isAccessible = true`. The
count, name-at-index, and JSON accessors all use this private-field
read. The C tests confirm the agent names are returned correctly
without triggering the deepCopy.

This is the same pattern used in cycle 2 for `MultimodalContent.deepCopy`
— the bridge reaches into private state rather than going through a
public API that depends on kotlin-reflect.

### P2PHostedRegistry.listListings() added to the class

`P2PHostedRegistry` did not expose a public `listListings()` method
(it was only on the `P2PHostedRegistryStore` interface). Cycle 16 adds
two methods to the class:

```kotlin
suspend fun listListings(): List<P2PHostedRegistryListing> = store.listListings()
suspend fun getListing(listingId: String): P2PHostedRegistryListing? = store.getListing(listingId)
```

The class delegates to the underlying store. The C ABI calls
`listListings()` via `runBlocking` and serializes the result to JSON.

### `removeClientAgent` returns INVALID_HANDLE for unknown names

The bridge returns `TPIPE_ERR_INVALID_HANDLE (-2)` when the named agent
is not in the registry. The first call returns 0, the second call
returns -2. (The C test was originally written expecting -5
INVALID_ARGUMENT for the second call; this was a test bug — the agent
name is a valid argument, the *agent* simply doesn't exist. The test
is updated to expect -2.)

## Source modifications

- `src/main/kotlin/P2P/P2PRegistry.kt` — added `removeClientAgent` and
  `clearClientAgents` public methods.
- `src/main/kotlin/P2P/P2PHostedRegistry.kt` — added `listListings()`
  and `getListing()` public methods.
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — added
  `P2P_HOSTED_REGISTRY` enum entry.
- `src/main/java/com/TTT/Native/TpipeAbiFeatures.java` — `P2P = true`.
- `src/main/kotlin/com/TTT/Native/TpipeAbiFeature.kt` — `const val P2P = true`.
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 16 new bridge methods
  + `readClientAgentNames` private helper.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 16 matching
  `@CEntryPoint` declarations.
- `test/native/c/graalvm_abi.h` — 16 new function declarations.
- `test/native/c/test_tpipe_abi.c` — new `test_p2p_registry_lifecycle`
  and `test_p2p_hosted_registry_lifecycle` functions; both wired into
  `main()`.

## Test results

539/539 PASS. The cycle 16 tests add 33 new assertions:

- **P2PRegistry (29):** initial-empty count for client agents and
  trusted sources, load two agents via JSON, name-at-index for both
  (alpha, beta) + out-of-range INVALID_ARGUMENT, get-agent-JSON for
  alpha (contains `"agentName"` and `"alpha"`) + unknown-name
  INVALID_HANDLE, remove alpha + count-drops-to-1, remove-again
  INVALID_HANDLE, clear-all + count-0, clearGlobalAuthMechanism
  no-op, executeP2pRequest on a freshly loaded agent + non-empty
  response, clearTrustedRegistryImportState no-op.
- **P2PHostedRegistry (4):** construct + non-zero handle, getListingCount=0,
  listListingsJson returns "[]", release + invalid-handle release.

## Deferred to future cycles

- **`addTrustedRegistrySource` / `removeTrustedRegistrySource` /
  `getTrustedRegistrySourceIds` / `listTrustedImportedAgents` /
  `getTrustedRegistryImportCollisions` / `getTrustedRegistrySourceStatuses` /
  `pullTrustedRegistrySources`** — the trust-state mutation surface.
  All are suspend and need JSON-based argument exchange (one
  `P2PTrustedRegistrySource` per call). Land in cycle 20 alongside
  ContextBank.
- **`P2PHostedRegistry.upsert` / `removeListing` / `getListing` /
  `appendAuditRecord` / `listAuditRecords`** — the hosted-registry
  CRUD + audit. The class now has `getListing` (added this cycle),
  the others land in cycle 20.
- **`P2PHostedRegistryClient`** (singleton with `getRegistryInfo` /
  `searchListings` / `getRegistryStatus` / `getSearchFacets` /
  `searchAgentListings` / `searchGridNodeListings` /
  `searchGridRegistryListings` / `getListing` / `publishListing` /
  `updateListing` / `renewListing` / `removeListing` / `moderateListing` /
  `listAuditRecords` / `pullListingsToLocalRegistry`) — the
  client-side companion to P2PHostedRegistry. All suspend. Defer
  to cycle 20.
- **`P2PHostedRegistryTools`** (singleton, 342 lines) — utility
  methods for hosted-registry integration. Defer to cycle 20.
- **Auth callback registration** — `setGlobalAuthMechanism` takes a
  `(suspend (authBody: String) -> Boolean)` callback. Wiring a C
  function pointer into the suspend slot requires the same JNI shim
  that the streaming-callback bridge needs. Land in the same cycle
  as the rest of the suspend-callback bridge.
- **P2P HttpHost** (per `Abi/specs/graalvm-abi-host-requirements.md`)
  — not yet implemented in TPipe source. Will be exposed when
  upstream lands it.
