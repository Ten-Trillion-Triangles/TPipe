# TPipe GraalVM Native ABI

This directory contains the spec set, plan, and reports for the TPipe GraalVM Native ABI — the C-callable surface that lets native host processes use every TPipe feature when TPipe is compiled to a shared library via `native-image --shared`.

## Quick links

- **Specs:** [specs/](specs/) — 7 documents defining the contract
  - [`graalvm-abi-overview.md`](specs/graalvm-abi-overview.md) — what this is and how it's layered
  - [`graalvm-abi-capability-version.md`](specs/graalvm-abi-capability-version.md) — how hosts detect available features
  - [`graalvm-abi-symbol-export.md`](specs/graalvm-abi-symbol-export.md) — naming, error codes, type marshaling
  - [`graalvm-abi-initialization.md`](specs/graalvm-abi-initialization.md) — init, shutdown, lifecycle
  - [`graalvm-abi-host-requirements.md`](specs/graalvm-abi-host-requirements.md) — what the C host must provide
  - [`graalvm-abi-feature-toggles.md`](specs/graalvm-abi-feature-toggles.md) — the Gradle DSL for compile-time feature selection
  - [`graalvm-abi-callback-bridge.md`](specs/graalvm-abi-callback-bridge.md) — how C function pointers are bridged into the JVM
- **Cycle plan:** [REVIEW-abi-cycle-1.md](REVIEW-abi-cycle-1.md) — what cycle 1 ships, what's deferred, how to verify
- **Source layout:**
  - `src/main/kotlin/com/TTT/Native/` — Kotlin shim layer (TpipeNative, NativeBridge, TpipeAbiFeature, HandleTypes, HandleRegistry, CallbackRegistry)
  - `src/main/java/com/TTT/Native/` — Java bootstrap and hosted Native Image features (TPipeBootstrap with @CEntryPoint, reflection/foreign registration, ErrorCode)
  - `test/native/c/` — C public header, smoke test, Makefile
  - `test/native/lldb/` — LLDB harness
- **Build:** [`../build-abi.sh`](../build-abi.sh) — invokes `native-image --shared`

## Status

**ABI-Modern:** on branch `work/abi-modern`, targeting the pinned committed `main` `0dc8d569db9241baf3cdf87015f0dc048b669f9f` (re-pinning requires explicit user confirmation). The 2026-09-25 `KParameter.getter` compile break is **fixed** — `:compileKotlin :compileJava` are green on the current tree.

The prior-cycle verified gate was the all-feature image `native-image-20261024-trace-auto-exporter` (**5,915** exports, exact 1:1 with the generated bootstrap and the checked-in C header, 0 duplicates), against which the broad C harness reported **12,354 assertions / 0 failures** and the broad LLDB sweep resolved 5,915 symbols (4,850 hit, clean inferior exit 0). The current most-recent gate is the final-source `native-image-20261024-sweep-gap-closure` image (see the sweep-gap paragraph below). The narrowed `core,handle,callbacks,pipe` image (`native-image-feature-core-pipe-20261024-sweepgap`, **1,630** exports, rebuilt from the sweep-gap-closure source after the round-4 feature-group fix) proved the feature-toggles physically prune excluded groups (0 leakage: the 11 secure + 2 ContextAccess memory routes and the 3 P2P trio p2p routes are all excluded, while the pipe-group audit route is included; exact 1:1 with its generated reduced bootstrap; `test_feature_selection` 12/12).

The 2026-10-24 **11-lens deep-dive sweep** re-audited every lens (lens 1 core-containers and 2 context-memory first swept; lenses 4/5 providers+AgentCore verdict "zero genuine gaps" upheld on re-verification). It surfaced **17 residual genuine gaps** — the P2P recursive streaming-callback removal trio, the `Util.auditSemanticCompressionCorpus` audit, the 11-route `SecureMemoryIntrospectionTools` family, and the `ContextAccess` denial-reason enumeration. All 17 are implemented as new C routes into existing JVM implementations (no feature reduced or removed) and are wired end-to-end: 5,932-unique Java `@CEntryPoint` = 5,932 header prototypes = 5,932 generated entrypoints; C fixture `test_sweep_gap_closure.c` (all 17 routes) + `sweep_gap_closure.lldb` (17/17 gate); JVM `SweepGapClosureAbiTest` 7/7. The last residual harness symbol `TPipe_CodexConfig_setModel` is covered by the extended `test_codex_defaults.c` (80/80). The final-source all-feature image `native-image-20261024-sweep-gap-closure` (5,932 exports) is gated: 1:1 parity bootstrap=header=ELF, sweep-gap C fixture 82/82, sweep-gap LLDB 17/17 resolved+hit, broad C 12,354/0, broad LLDB 5,932 resolved/4,850 hit, JVM `com.TTT.Native.*` 535/0, and the full root JVM suite green at the documented `-PtestHeapSize=1g` boundary (2,377/0, 17 skipped). An independent 5-round review loop — rounds 1-4 surfaced 2 P2 findings (stale doc counts; the secure-family feature-group misclassification, fixed via the `symbolGroup()` `memory` rule) and 8 P3 nits, all repaired and re-gated — closed on a clean round 5 (`No findings.`); recorded in the ledger.

No-removals: the current Kotlin ABI dump is a strict **superset** of the 09-23 reference dumps — every removed/changed line is a paired data-class descriptor evolution (component reordering, `copy`/`<init>` evolution, `setReasoning` modality) or the internal `PcpThreadPool` constructor refactor (private ctor + `Companion.create()`, C routes intact), i.e. zero feature reduction. The pinned-main API deltas (Defaults 24 members / GenericOpenAI 9 types + 95 members) are the same data-class evolution shapes, not feature loss.

Reflection: every TPipe `Class.forName` target (389 literal + 91 composed) is covered in [ABI-REFLECTION-MAP.md](ABI-REFLECTION-MAP.md) (14 Java-array prefixes, 953 reflection-metadata entries, 4 proxy interfaces), verified against the native-image reachability metadata.

 The 17 sweep-gap routes are natively gated on the final-source all-feature
 image `native-image-20261024-sweep-gap-closure` (parity, sweep-gap C +
 LLDB, broad C + broad LLDB, and the full JVM suites all green as listed
 above). Core modules and the provider modules (Bedrock, Ollama, OpenRouter,
 GenericOpenAI, MCP, Defaults, TraceServer, Tuner, AgentCore, Codex) are
 covered by entrypoints + C fixtures + reflection metadata; the no-removals
 check confirms zero feature reduction. See [the current ledger](ABI-MODERN-PROGRESS.md) for the full evidence boundaries.


See [ABI-MODERN-PROGRESS.md](ABI-MODERN-PROGRESS.md) for the current ledger and verification boundaries.
