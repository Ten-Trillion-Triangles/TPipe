# 11-Lens Deep-Dive Sweep & Independent Critic Protocol

## The 11 Parity Lenses

Every full parity sweep must examine all 11 lenses. Do not skip or merge lenses.

| # | Lens Key | Required Scope |
|---|----------|----------------|
| 1 | `core-containers` | `src/main/kotlin/Pipeline/` (`Pipeline`, `Manifold`, `Junction`, `Connector`, `Splitter`, `MultiConnector`, `DistributionGrid`, `PumpStation`, `PathObject`, `SuperPath`) and `src/main/kotlin/Pipe/`. Check every public type, field, constructor, method, and function-typed property for C header declaration + bridge implementation + ELF export. |
| 2 | `context-memory` | `src/main/kotlin/Context/` (`ContextWindow`, `ContextBank`, `MiniBank`, `LoreBook`, `ConverseHistory`, `ContextAccess`, `ContextLock`), persistence backends, truncation/budgeting, and `deepCopy()` alias-safety contracts. Check native vs JVM divergence. |
| 3 | `p2p-pcp` | `src/main/kotlin/P2P/` (registry, hosted registry, discovery, routing, auth, kill switch, `P2PInterface`) and `src/main/kotlin/PipeContextProtocol/` (`Pcp`, `FunctionRegistry`, `FunctionInvoker`, AST validation, multi-language tool execution, K2 scripting). Highest native-mode risk (classloaders, reflection, script engines). |
| 4 | `providers` | All provider & tool modules: `TPipe-Bedrock/`, `TPipe-Ollama/`, `TPipe-OpenRouter/`, `TPipe-Codex/`, `TPipe-GenericOpenAI/`, `TPipe-MCP/`, `TPipe-Defaults/`, `TPipe-Tuner/`, `TPipe-TraceServer/`. Verify every public surface is bridged and wired. |
| 5 | `agentcore` | `TPipe-AgentCore/` (runtime, registry, gateway, tools, evaluation, identity, policy, payments, AG-UI, tracing, codecs). |
| 6 | `feature-toggles` | `tpipeAbi.include` / `tpipeAbi.exclude` feature-group classification in `TpipeAbiFeature.kt` and bootstrap filtering, plus physical symbol pruning in reduced `.so` builds (0 leaked disabled-group symbols). |
| 7 | `reflection` | Every reflection call site in TPipe (`KClass.memberProperties`, `declaredFields`, `Class.forName`, annotations, serializer graphs, `StateHasher`, `deepCopy`, `cloneInstance`) vs GraalVM `TpipeAbiReflectionRegistrationFeature.java` & `META-INF/native-image/` reachability metadata. |
| 8 | `callbacks` | Callback registration, invocation, reentrancy, exception propagation, timeout, unregister, and final release across `CallbackRegistry` / `NativeCallbackDispatcher` (`DynamicFunction`, `TraceSink`, streaming, DITL hooks, persistence, etc.). |
| 9 | `json-serialization` | `serialize()` / `deserialize()` malformed-JSON repair paths, `@Serializable` annotations, explicit serializer retention in closed-world native images, and DTO state/route coverage. |
| 10 | `harness-coverage` | `test/native/c/` fixtures and `test/native/lldb/` scripts: identify exported symbols with zero C runtime assertions or zero LLDB verification. |
| 11 | `jvm-gap` | Any behavioral divergence between JVM mode and GraalVM Native Image mode (thread teardown, mutexes, stdin/EOF handling, `ProcessName`, `TraceServerRegistry` lazy init, `ContextBank` loopback, etc.). |

## Bounded-Parallel Subagent Fan-Out

- Launch read-only `research` subagents in batches of **3–4 lenses at a time** (never unbounded 11-way fan-out).
- Each subagent prompt must require concrete file/line/symbol evidence for every reported gap and explicitly check both `api/*.api` dumps and live source.
- **Unswept-Hole Rule:**
  1. If a subagent errors, times out, or returns an incomplete scan, mark that lens **`UNSWEPT`** by key in `~/.local/share/tpipe-abi/<worktree-slug>/LENS-STATE.md`—never describe it as clean.
  2. The very next cycle must re-run all `UNSWEPT` lenses first before opening new slices.
- **Verification before implementation:** Confirm each triaged gap against the actual codebase before editing (reject false positives caused by renamed/internal/deprecated symbols).

## Backlog Priority Tiers (`BACKLOG.md`)

- **P0:** Crashes, memory corruption, deadlocks, security bypasses, broken JVM features/regressions, broken builds.
- **P1:** Missing core public surfaces, broken native reflection, missing callback bridges, missing `main` catch-up parity.
- **P2:** Missing provider module surfaces, feature-toggle misclassifications, missing C/LLDB coverage on existing exports.
- **P3:** Minor edge cases, error-message fidelity, diagnostic/doc parity.

## Independent Adversarial Critic Checklist

At every cycle boundary (and before completion), spawn a fresh read-only `research` subagent to audit `git diff main` across the worktree and report P0–P3 findings on:

1. **Silent `main` regressions:** Any changed or removed lines in non-native `src/main` files (prompts, `abortRecursive`, SSE streaming loops, security guards, exception catches, mutexes).
2. **Source & binary compatibility:** Any `.api` removals, or any compat constructor/`copy` overload missing `DeprecationLevel.HIDDEN` or dropping newly added fields.
3. **Dead/unwired public JVM APIs:** Any new public field/setter added outside `TPipe-Native` whose value is never read or wired into runtime behavior.
4. **Native-image soundness:** Missing reflection registration, leaked `org.graalvm.*` imports in core/provider modules, unpruned disabled-group symbols, or unclosed Ktor/executor resources on isolate shutdown.
5. **Harness honesty:** C tests that only check header compilation without calling the exported symbol, or LLDB tests that silently exit early without stdin `< /dev/null`.
6. **Repo hygiene:** No tracked `.so`/`.dll`/`.dylib`/`.a`/`.hprof`/`__pycache__`, no in-repo per-cycle review logs, no mangled KDoc/merge artifacts, and TTT Kotlin formatting adhered to on all touched lines.

Write the critic's verdict to `~/.local/share/tpipe-abi/<worktree-slug>/cycles/REVIEW-cycle-<N>.md`. Do not declare a cycle complete while any confirmed P0–P3 finding remains open.
