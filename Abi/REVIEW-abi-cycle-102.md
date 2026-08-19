# Cycle 102 — PumpStation scalar batch 3

**Branch:** `work/abi-modern` @ `4633567f` (cycle 101 base)
**Date opened:** 2026-08-19
**Goal:** Add more read-only scalar accessors for private PumpStation fields that don't have public Kotlin getters. Most are simple Int / Long / Double / String returns; three are nullable types encoded with the cycle 84 hasValue flag pattern.

## New symbols (10)

### Simple scalars — 7 symbols
| symbol | returns |
|--------|---------|
| `TPipe_PumpStation_getAccumulatedInputTokens` | `int` |
| `TPipe_PumpStation_getAccumulatedOutputTokens` | `int` |
| `TPipe_PumpStation_getLastHealthCheckTurn` | `int` |
| `TPipe_PumpStation_getConsecutivePathCount` | `int` |
| `TPipe_PumpStation_isHarnessIsReady` | `int` (bool 0/1) |
| `TPipe_PumpStation_getLastSelectedPathName` | `int` (string; null = empty) |
| `TPipe_PumpStation_getMaxConcurrentBackgroundAgents` | `int` (was already exposed; verified) |

### Nullable types (hasValue flag) — 3 symbols
| symbol | returns |
|--------|---------|
| `TPipe_PumpStation_getAsyncJobGracePeriodMs` | `int` (Long nullable, `out_value` + `out_has_value`) |
| `TPipe_PumpStation_setAsyncJobGracePeriodMs` | `int` (setter, hasValue=0 to clear) |
| `TPipe_PumpStation_getHealthAgentTurnInterval` | `int` (Int nullable, same flag) |
| `TPipe_PumpStation_getHealthAgentErrorRatioThreshold` | `int` (Double nullable; `out_bits_high` + `out_bits_low` + `out_has_value`) |

**Total cycle-102 exports: 10 symbols.**
**Cumulative after cycle 102: 1018 symbols.**

## Source mods

### New bridge methods (Kotlin)

10 new methods in `NativeBridge.kt`. All use Java reflection on the private fields (the field name is hard-coded in the bridge; we don't expect the PumpStation class to rename these fields without a code change).

The `pumpStationGetIntField` private helper reads any `private var field: Int` field via reflection. The two nullable Int/Long getters use the cycle 84 hasValue flag pattern (two output parameters: the value, and whether the field is set). The nullable Double getter returns the raw 64-bit `doubleToRawLongBits` so the C side can reconstruct the exact value with no floating-point precision loss.

### Field name verification: maxConcurrentAgents

The original cycle 102 plan included `getMaxConcurrentAgents` for the field `maxConcurrentAgents = 3`. The C test caught the mistake — that field is on `PathObject`, not on `PumpStation`. Removed the symbol and substituted a verification test for the already-exposed `getMaxConcurrentBackgroundAgents` (which IS on PumpStation and defaults to 3). This is the right outcome — the test's job is to catch API-mapping errors, and it did.

### New C entry points (Java @CEntryPoint)

10 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The 3 nullable accessors use two or three out-parameter pointers. The Double entry point splits the 64-bit raw pattern into high/low int halves (consistent with the byte-exact-transfer pattern used elsewhere in the C ABI).

### C header

`graalvm_abi.h` gained 10 new function declarations with a doc comment block explaining the hasValue flag pattern for nullable types.

### C test

One new test function: `test_pump_station_scalar_batch3_cycle102_lifecycle` — 22 assertions (7 default values, 3 nullable null defaults, 1 round-trip + back-to-null, 1 invalid handle, plus a few extras). Total test count: 2638 → 2661 (23 new assertions).

## Test results

**2661 PASS / 0 FAIL** in `test_tpipe_abi`.

## Coverage status

After 102 cycles, the abi-modern worktree has covered everything the cycle 101 review listed, plus this cycle's PumpStation scalars. The remaining work is:

1. **PumpStation** — still ~20+ unexposed fields. Many are function-typed setters (Kotlin lambda FFI blocker) and complex objects. The next easy scalars are things like `lastHealthCheckTurn` (done), `consecutivePathCount` (done), but most of the remaining private fields are function-typed or object-typed.
2. **P2P types** — P2PRequest, P2PResponse, P2PHostedRegistry, P2PStdioHost, AgentDescriptor, P2PAgentListing, P2PTrustedRegistrySource, etc.
3. **Memory** — ContextBank, MemoryServer, MemoryClient, MemoryIntrospection
4. **PCP** — PcpContext, PcpThreadPool, PcpRequest, PcpResponse, PcpRegistry
5. **Auth & Config** — TPipeConfig, TokenBudgetSettings, TruncationSettings
6. **Streaming** — StreamingCallbackManager, PipeTracer addEvent, RemoteTraceConfig
7. **Kotlin lambda FFI** — the architectural blocker for function-typed setters
8. **Deep-dive audit** — once 1-7 are done, do a comprehensive symbol-by-symbol scan

## Next step

Cycle 103 will continue the gap audit. Most-impactful next targets are the P2P types (P2PRequest / P2PResponse are widely used; P2PHostedRegistry has 13 already-exposed symbols to build on) and the remaining PumpStation easy scalars.

## ABI symbol count

Before cycle 102: 1008 TPipe_* function symbols.
After cycle 102: 1018 TPipe_* function symbols.
