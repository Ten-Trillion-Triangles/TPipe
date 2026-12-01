# Cycle 31 — Connector / Splitter / MultiConnector read-only bindings

## Goal

Apply the read-only getter pattern from cycles 29-30 to the
Connector / Splitter / MultiConnector trio.

## New symbols (13)

### Connector (5)

| C symbol | Returns | Source |
|----------|---------|--------|
| `TPipe_Connector_getId` | String (UUID) | reflection on `pipelineId` |
| `TPipe_Connector_getBranchCount` | Int | reflection on `branches` |
| `TPipe_Connector_getBranchKeysJson` | JSON `[key, ...]` | reflection on `branches` |
| `TPipe_Connector_getLastConnection` | String / -2 | reflection on `lastConnection` |
| `TPipe_Connector_getTracingEnabled` | 0/1 | reflection on `tracingEnabled` |

### Splitter (5)

| C symbol | Returns | Source |
|----------|---------|--------|
| `TPipe_Splitter_getId` | String (UUID) | reflection on `splitterId` |
| `TPipe_Splitter_getContentCount` | Int | `s.results.contents.size` |
| `TPipe_Splitter_getTracingEnabled` | 0/1 | reflection on `tracingEnabled` |
| `TPipe_Splitter_getChildPipelinesJson` | JSON `[handle, ...]` | `Splitter.getAllChildPipelines()` |
| `TPipe_Splitter_getChildTraceIdsJson` | JSON `{name:id, ...}` | `Splitter.getChildTraceIds()` |

### MultiConnector (3)

| C symbol | Returns | Source |
|----------|---------|--------|
| `TPipe_MultiConnector_getId` | String (UUID) | reflection on `multiConnectorId` |
| `TPipe_MultiConnector_getConnectorCount` | Int | reflection on `connectors` |
| `TPipe_MultiConnector_getConnectorsJson` | JSON `[handle, ...]` | reflection on `connectors` |

## Source mods

None. All access via existing public methods or reflection on private
fields.

## Findings during implementation

1. **`Splitter.contents` is on `MultimodalCollection`, not on `Splitter`
   itself.** The Splitter has `val results = MultimodalCollection()` and
   the data class holds `var contents`. The bridge reaches it through
   `s.results.contents` — the public property getter.

2. **Native-image AOT strips reflective access to data-class backing
   fields.** The first attempt used `results.javaClass.getDeclaredField("contents")`
   which threw `NoSuchFieldException: contents` at runtime — the field
   exists in source but native-image AOT's reflection metadata doesn't
   preserve it. The fix is to use the public property accessor
   (`s.results.contents`) which is the path the compiler itself uses.

3. **MultiConnector's `connectors` is `List<Connector>`.** The bridge
   reflects on it, allocates a `HandleKind.CONNECTOR` handle for each
   entry, and returns a JSON array of handle raw values.

## Test results

**Cycle 31 isolated**: 28 / 28 PASS

**Full suite, with pcp_thread_pool enabled**: 849 / 849 PASS
(was 821 / 821 before cycle 31; +28 from cycle 31)

## Exported-symbol count

- Cycle 30: 428 TPipe_* symbols
- Cycle 31: 441 TPipe_* symbols (+13)

## Cumulative progress since restart at `92248e19`

| Cycle | New symbols | Tests passing |
|-------|-------------|---------------|
| 1-13  | 173         | 367 / 367      |
| 14    | 50          | 447 / 447      |
| 15    | 32          | 506 / 506      |
| 16    | 16          | 539 / 539      |
| 17    | 8           | 559 / 559      |
| 18    | 17          | 590 / 590      |
| 19    | 4           | 603 / 603      |
| 20    | 12          | 608 / 608      |
| 21    | 9           | 624 / 624      |
| 22    | 7           | 643 / 643      |
| 23    | 13 (#defines) | 643 / 643     |
| 24    | 0 (audit)   | 643 / 643      |
| 25    | 18          | 643 / 643      |
| 26    | 16          | 711 / 711      |
| 27    | 0 (fix)     | 711 / 711      |
| 28    | 33          | 764 / 764      |
| 29    | 11          | 786 / 786      |
| 30    | 22          | 821 / 821      |
| 31    | 13          | 849 / 849      |

**Total: 441 TPipe_* symbols, 849 / 849 tests passing.**

## Next (cycle 32)

Cycle 32 covers the remaining Container-runtime surface:

- **Manifold bindings mutate** (addWorker / addParticipant / setRouter /
  setWorker) — first-class handle-producing C calls. ~6 symbols.
- **Pipeline runtime state** — `lastFailedPipe`, `lastError`,
  `pipeMetaData`, `decisionPipeName`. ~8 symbols.
- **P2P_RECURSIVE methods** — `dispatchRecursive`, `registerRecursive`,
  `setupRecursiveCalls`. ~6 symbols.
- **ContextBank full CRUD** — lorebook add/remove/clear at the bank
  level. ~6 symbols.

After cycle 32 ships, the suspend-callback bridge is the only remaining
unblocker. That bridge is the most labor-intensive piece left — it
adds ~30 symbols that let the C side register a C function as a
suspend callback. Unlocks StreamingCallbackBuilder, ProviderInterface,
PcpStdioExecutor, P2PGlobalAuthMechanism, and KillSwitch.onTripped.
