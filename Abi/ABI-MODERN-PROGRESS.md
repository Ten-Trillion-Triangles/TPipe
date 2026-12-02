# TPipe GraalVM Native ABI — Progress Summary

> **Note:** Full chronological per-cycle logs (`Abi/REVIEW-abi-cycle-*.md`, `Abi/TRIAGE-cycle-prior-20260925.md`, `Abi/AUDIT-deep-dive-cycle-107.md`, and the complete 5,494-line ledger) are archived intact on branch `work/abi-modern` (`.worktrees/abi-modern`) and in git history.

## Architecture on `Abi-Merge`

- **Isolated Gradle subproject:** `:TPipe-Native` (`TPipe-Native/`) encapsulates `com.TTT.Native.*` (`NativeBridge.kt`, `TPipeBootstrap.java`, `TpipeNative.kt`, GraalVM registration features), `META-INF/native-image/*`, GraalVM SDK/Native-Build-Tools dependencies, provider `runtimeOnly` edges, and the `tpipeAbi*` tasks (`:TPipe-Native:tpipeAbiSharedLibrary`, `:TPipe-Native:generateTpipeAbiBootstrap`).
- **Root `TPipe` isolation:** Root `:` remains a pure JVM library with zero circular subproject dependencies, zero GraalVM runtime dependencies in its published Maven POM or shadow JAR, and zero `com.TTT.Native.*` symbols in `api/TPipe.api`.
- **Internal hook access:** `:TPipe-Native` accesses core `internal` ABI hooks via Kotlin `friendPaths` pointing to root `:jar` (`TPipe-1.0.0-thin.jar`).

## Parity Milestones

| Milestone | Scope | Exported Symbols | Verification |
|---|---|---|---|
| Baseline (`0dc8d569`) | Core, Pipe, Containers, Context, P2P, PCP, Initial Providers | `5,932` | C smoke + LLDB + Reduced image |
| Slice A (`8108b982`) | `TodoInjectionPoint`, `replaceTodoListSuspend`, `StateHasher`, `P2PInterface.sendMessage`, `FunctionRegistry.registerAlias*`, `ReasoningStream`, `SerializedFrameEstimator` | `6,004` (`+72`) | C `157/0` + LLDB `12/12` |
| Slice B (`8108b982`) | `PumpStation` Todo, Pre-Memory DITL, Force triggers, Wait policy, `SuperPath`, Gateway | `6,080` (`+76`) | C `73/0` + LLDB `12/12` |
| Slice C (`8108b982`) | `GenericOpenAI` `MantleServiceTier`, `Ollama` OLL-A..I & embeddings, `OpenRouter` OR-A..L & `/responses` & catalog | `6,128` (`+48`) | C `49/0` + LLDB `15/15` |
| Slice D (`8108b982`) | Post-merge parity fixes (`PumpStation.failurePolicy`, `GenericOpenAIPipe.enableStreaming`/`setReasoningConfig`, `ProviderPreferences`) | `6,128` | Broad C `12,354/0` |
| Slice E (`8108b982`) | `MultimodalContent`, `PathRequest`, `PumpStation` wait/observer/interrupt/steering, `SuperPath` bulk/protocol, `TodoListTask`, `Pipe_isStallAbortInFlight`, `GenericOpenAIPipe_enableStreamingWithOptions`, `ContextBank_requireAccessSuspend` | `6,170` (`+42`) | C `52/0` + LLDB `11/11` |
| Staging Remediation (`Abi-Merge`) | Restored `main` security guards (`ContextAccessDeniedException`), LoreBook ranking, MCP K2 exclusions, tests/docs, JVM binary compat, `:TPipe-Native` subproject isolation | `6,170` (full) / `1,702` (reduced) | Full JVM + POM + Native Image + C/LLDB gates |
