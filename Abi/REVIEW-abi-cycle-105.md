# Cycle 105 — PumpStation scalars batch 4

**Branch:** `work/abi-modern` @ `da3ad667` (cycle 104 base)
**Date opened:** 2026-08-19
**Goal:** Add more read-only accessors for private PumpStation fields. The cycle 102 batch handled simple Int/Long/Double/bool scalars; cycle 105 closes the gap on the remaining object/enum/list fields that the C ABI was missing.

## New symbols (8)

### PumpStation object/enum/list accessors
| symbol | returns |
|--------|---------|
| `TPipe_PumpStation_getDispatcherPipelineHandle` | `tpipe_handle_t` (alias of the dispatcher Pipeline) |
| `TPipe_PumpStation_getHealthAgentConcurrencyMode` | `int` (PumpStationConcurrencyMode ordinal, -1 if unset) |
| `TPipe_PumpStation_setHealthAgentConcurrencyMode` | `int` (-5 on out-of-range ordinal) |
| `TPipe_PumpStation_getPausePhasesJson` | `int` (string, JSON array of `PumpStationPausePhase` names) |
| `TPipe_PumpStation_getAdditionalHarnessAgentSlotsJson` | `int` (string, JSON array of slot objects) |
| `TPipe_PumpStation_getParentInterfaceHandle` | `tpipe_handle_t` (alias of the parent P2PInterface) |
| `TPipe_PumpStation_getInternalAgentHandle` | `tpipe_handle_t` (alias of the internal agent) |
| `TPipe_PumpStation_getParentTokenBudgetSettingsHandle` | `tpipe_handle_t` (alias of the inherited token budget) |

**Total cycle-105 exports: 8 symbols.**
**Cumulative after cycle 105: 1051 symbols.**

## Source mods

### New bridge methods (Kotlin)

8 new methods in `NativeBridge.kt`:

- 4 handle getters (`getDispatcherPipelineHandle`, `getParentInterfaceHandle`, `getInternalAgentHandle`, `getParentTokenBudgetSettingsHandle`) — use Java reflection to read the private field, then `HandleRegistry.findByTarget` for stable identity, otherwise allocate a new handle with a kind determined by the runtime type.
- 1 enum ordinal getter/setter pair for `healthAgentConcurrencyMode: PumpStationConcurrencyMode?` (nullable enum). The setter validates the ordinal against `PumpStationConcurrencyMode.entries` and returns -5 on out-of-range.
- 1 string JSON getter for `pausePhases: Set<PumpStationPausePhase>` (defaults to `[]`).
- 1 string JSON getter for `additionalHarnessAgentSlots: MutableList<HarnessAgentSlot>` (defaults to `[]`).

The 4 handle getters use the cycle 93/94/95 alias-handle pattern: find the existing handle for the underlying object (preserving C-side identity), otherwise allocate a fresh handle under the appropriate `HandleKind`.

### New C entry points (Java @CEntryPoint)

8 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The 2 string-out accessors use `readOutBuf` / `writeOutResult`; the 2 enum accessors return int; the 4 handle accessors return long.

### C header

`graalvm_abi.h` gained 8 new function declarations with a doc comment noting that `PumpStationConcurrencyMode` ordinals are 0=Sync, 1=Async, 2=Concurrent.

### C test

One new test function: `test_pump_station_scalar_batch4_cycle105_lifecycle` — 21 assertions (4 default 0 handle checks + 1 default -1 unset check + 1 round-trip + 1 out-of-range -5 + 2 size queries + 2 default values + 1 invalid handle + 2 release).

Total test count: 2706 → 2727 (21 new assertions).

## Test results

**2727 PASS / 0 FAIL** in `test_tpipe_abi`.

## Coverage status

After 105 cycles, the abi-modern worktree has:

- All 6 P2PRequest/P2PResponse/P2PRequirements/KillSwitch handle types fully exposed (47 P2P symbols)
- 156 PumpStation symbols (was 156 after cycle 100; this cycle adds 8 more for objects/enums/lists)

The remaining PumpStation fields are mostly:
- Function-typed setters (require Kotlin lambda FFI)
- Complex object types not yet in `HandleKind` (e.g. `PipeSettings`, `TruncationSettings` parent reference)

## Next step

Cycle 106 will continue the gap audit. Next impact targets:
1. **TPipeConfig** — the runtime configuration class with 50+ fields. Most are simple scalars.
2. **PcpContext / PcpRequest / PcpResponse / PcpRegistry / PcpThreadPool** — the PCP family.
3. **TokenBudgetSettings per-field accessors** — 30+ fields, most simple scalars.
4. **TruncationSettings per-field accessors** — similar shape.
5. **Memory types** — ContextBank, MemoryServer, MemoryClient, MemoryIntrospection.

## ABI symbol count

Before cycle 105: 1043 TPipe_* function symbols.
After cycle 105: 1051 TPipe_* function symbols.
