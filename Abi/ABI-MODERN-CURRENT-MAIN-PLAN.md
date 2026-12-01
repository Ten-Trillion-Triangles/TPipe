# ABI-Modern parity with committed `main`

**Status:** Active implementation plan, updated 2026-09-25  
**Target:** committed `main` at `0dc8d569db9241baf3cdf87015f0dc048b669f9f`  
**Implementation worktree:** `.worktrees/abi-modern`, branch `work/abi-modern`, starting commit `6af4d9e646323312a83a215fdbead2a130761c2a`

## Goal and success criteria

Bring the ABI-Modern worktree to feature and behavior parity with the product
modules at the selected committed `main` revision. The native C surface must
cover the public TPipe capabilities, fields, operations, providers, callbacks,
and lifecycle behavior available on the JVM. ABI-specific C bridges may
translate or reimplement JVM concepts when Native Image cannot expose them,
but the JVM feature set must not be reduced and JVM behavior must not regress.

Completion requires all of the following, not just matching export counts:

- A generated, reviewable mapping from every selected-main public API/field to
  either a native entrypoint and tested C representation, or a documented
  explicit exclusion approved by the user. No product module is silently
  omitted.
- Equivalent inputs, outputs, defaults, null/error behavior, mutation,
  ownership, callback, concurrency, and provider-wire behavior on JVM and C.
- No JVM API removals relative to ABI-Modern's exact pre-change baseline and
  no behavior or feature removals relative to selected `main`.
- Java entrypoint annotations, C prototypes, generated inventories, and
  platform shared-library exports agree; runtime tests exercise every
  entrypoint and meaningful field/ownership branch.
- Default and selected-feature images work on Linux, Windows, and macOS; host
  reflection, callback registration, and feature selection are verified.
- Full applicable JVM/provider suites, native C/LLDB suites, and a final
  independent regression review pass. Credential-dependent/live tests are
  either safely verified with isolated mocks or explicitly remain open.

## Scope and guardrails

- The source baseline is the committed `main` hash above. Uncommitted
  `PumpStation`/`PumpStationLoop` edits in the main checkout are excluded and
  must remain untouched.
- Product modules include root TPipe and its provider/defaults/trace/MCP
  modules, plus `TPipe-AgentCore` and `TPipe-Codex` because both are included
  product modules at the selected commit. `agentcore-live-smoke` is a gated
  integration harness, not a product library; it is not a C API target, but
  its offline portions may provide integration tests. Its live gate must not
  be enabled without explicit test-scope review.
- Keep the existing ABI worktree changes and user-owned files. Do not reset,
  clean, or replace the dirty worktree, and do not edit/merge the root `main`
  checkout. Use unique build-output directories and never overwrite the
  tracked C test executable.
- Keep Kotlin `deepCopy()` behavior unchanged. The verified contract is
  call-site/declared-root-sensitive: erased `Object` and non-data roots can
  return the original alias, while a supported concrete data-class root is a
  detached copy. The C bridge must preserve aliasing and retain a separately
  releasable handle reference; it must not silently force every root to clone.
- Preserve every pre-existing Kotlin JVM signature and behavior. Add C-side
  wrappers or native helpers where reflection is unavailable; do not remove a
  JVM API to simplify the C port.
- Normative feature behavior comes from selected-main source and tests. The
  external references below are interoperability context, not authority to
  change the selected source contract.

Repository rules consulted: the supplied/root `AGENTS.md`; root `README.md`;
the selected-main `Pipeline/AGENTS.md` and `PipeContextProtocol/AGENTS.md`;
and ABI-worktree `.amazonq` search/format rules. No Indexer service is exposed
in this session, so module/source inventory was done with filesystem traversal,
Gradle API dumps, and `rg`.

## Current status and measured source gap

The same Kotlin 2.4.10 source-dump comparison was refreshed across the ABI
worktree and an isolated checkout of the exact selected commit. The
comparison script excludes nested `.worktrees` directories. `TPipe-AgentCore`
does not apply the ABI-dump plugin in this worktree, so its imported source tree
was compared directly with the exact-main tree and is directory-identical;
its exact-main dump was included as an equal module in the comparison. The
current JVM-source delta is **9 main-only types** and **119 normalized member
signatures** (101 non-synthetic plus 18 non-static synthetic), with **9 static
synthetic signatures**. All current main-only source signatures are in
`TPipe-Defaults` (24 normalized) and `TPipe-GenericOpenAI` (95 normalized / 9
types). This is a source API delta, not a native-entrypoint count or completion
score.

The selected-main AgentCore module now exists in the ABI worktree with **175
public types, 1,410 normalized members (1,357 non-synthetic plus 53
non-static synthetic), and 98 static synthetic members**. Its JVM source is
exact-main-identical, but the C ABI currently exposes only eight memory
operations (six codec and two namespace-expansion routes); this source import
does not close AgentCore's public C surface.
ABI-Modern also retains 48 core-only types and 12,353 normalized core members
beyond selected main, plus 64 normalized members and 9 static synthetic
members across Defaults, GenericOpenAI, OpenRouter, and Tuner. These
ABI-Modern-only APIs and behaviors remain part of the preservation requirement.
No API-overlap percentage is inferred from these counts.

`TPipe-Codex` has an ABI dump and exactly matches the selected-main JVM API dump
(23 types / 208 normalized members). Its C surface includes credential/store
operations, auth-manager state/refresh/logout, model-catalog operations, and
device-login request/display/completion; provider-pipe behavior and broader
successful C-path coverage remain open. `TPipe-AgentCore` is now included in
Gradle/runtime and the independently selectable `agentcore` image group, with
its source copied exactly from selected main. C currently covers its opaque
memory codec and namespace expansion only; runtime, registry, remaining memory
service, gateway, tools, evaluation, identity, policy, payments, AG-UI, and
tracing parity remain open.

Current-main delta clusters include:

- Core context authorization and persistence: JVM scope, metadata,
  persistence-backend, saved-page, and secure-introspection layers are
  implemented. The C ABI now includes scope/metadata and scoped ContextWindow,
  TodoList, BANKED_CONTEXT, and Pipeline slices, including resource-aware
  attenuation. Local saved-page inventory/read/revision and revision-checked
  replace/delete routes have now been added; the fresh native-image/C/LLDB
  verification passes: all **5,718** annotation/header/generated/ELF names
  match, the C fixture passes **26/26** directly and under LLDB, and ten route
  locations all resolve and are hit. The `memory` selection owns these
  symbols; a narrowed generated manifest excludes them when MEMORY is false.
  Remaining ContextBank/cache operations, optional metadata/query/lock
  backend callbacks, the complete selected-main sandbox suite, and
  exhaustive authority/lifecycle coverage remain open.
- Core orchestration and helpers still missing from selected-main parity:
  `PcpRequestResult.nativeOutput` and other remaining members. Implementation-
  plan JVM fields, Manifold/PumpStation DSL promotion, and C routes are now
  present and exercised; PumpStation control/session behavior has focused
  ports but still needs the exhaustive main-to-C field/runtime audit. The
  selected-main rejected-dispatch
  visibility policy is now ported with hidden JVM constructor/copy bridges,
  settings/DSL controls, prompt and recovery-notice behavior, and C JSON
  round-trip coverage. The
  PumpStation session lifecycle/control surface now has a C bridge with
  serialized update polling and explicit close/drain status; its fresh Linux
  image, focused C fixture, and LLDB run passed. The
  four Pipe reasoning helpers now retain committed-main overridability; this
  is an additive JVM API change and does not add C entrypoints. The
  `PromptConfigurationBlock`, history transport, goal-history source, and
  latest-output prompt behavior are now ported with selected-main defaults.
  `LoreBookTokenAccounting` and
  `JunctionDefaults` are now ported through Kotlin and C; focused tests pass,
  but the broader field/reflection/runtime audit remains open. DynamicFunction
  and TraceSink are additive ports with focused gates passed; their exhaustive
  audits also remain open.
- Pipe transport-retry parity is ported as behavior, not a signature-only add:
  nested `IOException` and transport `P2PException` causes share the bounded
  timeout retry counter, restore the saved input, trace retry/failure, and use
  the selected-main `supervisorScope` API-call path. C accepts the original
  Throwable handle during its live callback and returns an independently
  retained content handle. Linux JVM/C/LLDB evidence is recorded in the latest
  continuation below; cross-platform and whole-surface audits remain open.
- Defaults: `CodexConfiguration` plus provider/grid/manifold default fields.
- GenericOpenAI: endpoint profiles, OpenAI Responses wire policy and summary
  output, and Anthropic thinking/output configuration. Preserve omission vs
  explicit-disable serialization and streaming event semantics.
- MCP: remote and stdio client/configuration APIs and HTTP-host configuration.
  Preserve transport-specific framing, authentication, session, timeout, and
  process-lifecycle behavior.
- AgentCore: runtime, registry, memory, gateway, tools, evaluation, identity,
  policy, payments, AG-UI, and tracing APIs. Codex: access profile, OAuth/device
  auth and credential store, model catalog, and provider pipes.

Latest-output prompt gate (2026-09-24): PumpStation's latest-output prompt controls
now match the selected-main JVM contract: injection enabled, suffix placement,
and exact-history duplicate suppression enabled by default, with all four
placements and both toggles configurable. Both single- and multi-path
dispatch use the same content builder. The JVM API remains public, and six C
getter/setter routes expose the same values with a documented ordinal mapping.
The prompt configuration block now exposes latest-output placement,
injection/deduplication switches, history transport, and goal-history source.
History transport defaults to `TextOnly`; goal-history source defaults to
`Curated`, matching the selected-main contract.

Validation: the PumpStation-prefixed JVM test selection passes **257 tests / 0
failures / 0 errors / 0 skipped**. A fresh all-21-group GraalVM CE 24.0.2
Linux image at
`build/native-image-pumpstation-prompt-final-20260924/libtpipe-abi.so` builds
successfully in 16m49s. Java annotations, generated enabled-symbol inventory,
C header, and ELF exports match exactly at **5,729** names each. The focused C
fixture passes **57/57** directly and under LLDB, with inferior exit 0. The
pipeline-disabled generator omits all six new routes. The updated Kotlin 2.4.10
comparison leaves **229 main-only types / 2,252 member signatures** (2,109
normalized plus 143 static synthetic), including **7 core types / 173 core
members**. This closes only this prompt slice; **100% parity remains
unclaimed**.

Prompt/history continuation gate (2026-09-24): ported selected-main
`PromptConfigurationBlock`, history transport, and goal-history selection
while retaining the ABI worktree's prior JVM helper descriptors. JVM defaults
now match committed main (`TextOnly`, `Curated`); text history and structured
context are selected independently according to transport, and goal prompts
use curated or full history as configured. Four C getter/setter routes expose
these settings with explicit enum ordinal mappings and invalid-ordinal
preservation. No `deepCopy()` implementation or behavior was changed.

Validation: the full root JVM suite passes **2,140 tests / 0 failures / 0
errors / 17 skipped across 379 suites**. `:internalDumpKotlinAbi` passes. A
fresh all-21-group GraalVM CE 24.0.2 Linux image at
`build/native-image-prompt-configuration-final-20260924/libtpipe-abi.so`
builds successfully in 15m25s. Java annotations, generated enabled-symbol
inventory, C header, and ELF exports each contain **5,733** names with zero
set differences. The focused PumpStation C fixture passes **63/63** directly
and under LLDB with inferior exit 0; strict C `-Werror` syntax validation
passes. Pipeline-disabled generation omits all four routes. The defaults
intentionally follow committed main, changing the ABI worktree's former JVM
prompt defaults. **100% parity remains unclaimed.**

Rejected-dispatch visibility gate (2026-09-24): ported committed-main's two
independent `PumpStationFailurePolicy` controls. Both default to `true`,
preserving legacy JVM visibility. Turn-history recovery notices omit raw
rejected output only when configured; immediate single- and multi-path repair
prompts have their own independent switch. Programmer-facing dispatch events
and trace results retain the raw output. `setFailurePolicy`, station getters
and setters, DSL properties, and serialized JSON carry both controls. Hidden
constructor/copy compatibility bridges preserve the original six-argument JVM
descriptors; JVM tests invoke the legacy constructor/default constructor and
`copy`/`copy$default`. C uses the existing failure-policy JSON entrypoints, so
no new native symbol was needed. The user-selected goal-validation history
default remains committed-main `Curated`.

Validation: full root JVM suite **2,176 tests / 0 failures / 0 errors / 17
skipped across 388 suites**. Fresh all-21-group GraalVM CE 24.0.2 Linux image
at `build/native-image-rejected-dispatch-output-policy-final-20260924/libtpipe-abi.so`
built successfully in 15m14s. Java annotations, generated enabled-symbol
inventory, C header, and ELF exports each contain **5,754** names with zero
set differences or duplicate ELF exports. The PumpStation C fixture passes
**79/79** directly and under LLDB; all 59 breakpoint locations resolve, the
failure-policy JSON getter/setter are hit 6 and 2 times, respectively, and
the inferior exits 0. Strict C `-Werror` syntax validation and
`:internalDumpKotlinAbi` pass. A scoped independent review returned no
findings. This verifies the Linux policy slice, not all native paths or
platforms; **100% parity remains unclaimed**.

Previous feature gate (2026-09-24): `LoreBookTokenAccounting` preserves the
`ValueOnly` default and supports serialized-entry and full-context accounting
through ContextWindow selection/truncation and Pipe settings. Old JVM
constructor/copy/method descriptors are retained with hidden compatibility
bridges; JVM `deepCopy()` itself is unchanged. Focused JVM tests, including
legacy descriptor invocation and deep-copy semantics, pass. A fresh all-groups
GraalVM CE 24.0.2 Linux image at
`build/native-image-lorebook-token-accounting-final-20260924/libtpipe-abi.so`
has exact 5,708-name equality among Java `@CEntryPoint` annotations, C header
prototypes, and ELF exports. The focused C context-routes fixture passes
52/52 directly and under LLDB; declared-root deep-copy C passes 28/28 directly
and under LLDB. This verifies the feature slice and preserves the distinction
between JVM-alias and concrete-copy roots; it is not whole-product parity.
Full-suite testing passes with `-PtestHeapSize=1g` (2,116 tests, 0 failures,
17 skipped). Still open: 2,288 main-only member signatures across 232 types,
the missing AgentCore/Codex modules, remaining PumpStation/PromptConfiguration
surface, remaining ContextBank/cache/persistence routes, provider/module and
field/callback/reflection/feature audits, non-Linux builds, and final
independent review. Credential-dependent provider tests remain separately
gated. **100% remains unclaimed.**

## Implementation tasks

Tasks are ordered by dependency. The agent implementing each cycle owns its
tests and updates both this plan and `Abi/ABI-MODERN-PROGRESS.md`; no external
release owner/ETA is assigned because deployment is not authorized by this
goal.

### 1. Establish the durable per-API coverage matrix

- [x] Pin committed-main and ABI-Modern baseline commits; generate same-Kotlin
  2.4.10 source API dumps in isolated worktrees.
- [x] Add a repeatable comparison tool that records each declaration
  by module, FQCN, JVM descriptor, property/field, visibility, and synthetic
  status. Record main-only, ABI-only, and changed declarations separately.
- [ ] For every selected-main public entry, record C symbol/prototype (or the
  explicit C-facing representation), feature group, handle/ownership rule,
  reflection/callback requirements, and JVM/C regression test.
- [ ] Reconcile current C-header and generated-manifest ownership so an API
  addition cannot be reported complete based on annotations or symbol count
  alone.

### 2. Port common core source and C behavior

- [x] Add the selected-main `ContextAccess.kt` and
  `ContextResourceMetadata.kt` JVM foundations plus the metadata-backend
  capability interface. Focused tests cover API presence, immutable rights,
  attenuation/nested scopes, coroutine scope restoration, and containment
  resolver failure/cancellation.
- [ ] Complete context access/persistence/security end to end: port the
  ContextBank scope gates and metadata lifecycle, remaining
  `Context/Persistence/*`, `SecureMemoryIntrospectionTools.kt`, and related
  ContextWindow/LoreBook integration. Add the remaining C DTOs/entrypoints for
  scope principals/selectors/access outcomes and optional metadata/query/lock
  backend capabilities; base persistence registration/callbacks and local
  saved-page handle, inventory, read, revision, replace, and delete routes are
  implemented. Test allow/deny, scoped/unscoped
  policy, corrupt or missing pages, revisions, deep-copy ownership,
  reflection fallback, and final-release behavior. Keep security checks
  centralized and fail closed.
  Selected main has 21 `requireScopeOrNull` gates in `ContextBank.kt` (357
  total references to the access/metadata symbols), a 1,692-line
  `ContextAccessSandboxingTest`, 180 lines of resource metadata, and 885 lines
  across persistence backends. This port must remain an end-to-end contract
  across Kotlin enforcement, persisted metadata, and C calls; a C-only policy
  switch or DTO layer is not sufficient.

  **Implementation progress (2026-09-24):** the ABI worktree now includes
  selected-main ContextBank scope gates for context-window/todo reads, writes,
  deletes, mutable-reference rejection, filtered enumeration, trusted local
  metadata administration, and ContextLock's internal reference path. Scoped
  cache eviction checks DELETE per item; protected items remain cached.
  The C ABI also has a callback-backed adapter for all eight base
  `ContextPersistenceBackend` methods and registry entrypoints, all assigned
  to the independently selectable `memory` group. Metadata, query, and lock
  interfaces remain individually opt-in, matching JVM interface discovery.
  Typed context-window and todo creation snapshot caller values with the
  existing JVM `deepCopy()` only when a scope is active. Remote metadata
  CRUD/payload-presence routes support scoped remote operations. The selected-
  main persistence backend interfaces, registry, legacy remote adapter, local
  saved-page persistence, query/lock backend routing, and secure introspection
  implementation are now present in the JVM worktree. Missing optional
  security capabilities fail closed; ordinary unscoped JVM `deepCopy()`
  behavior was not changed. Forty-one focused ContextBank, storage-mode,
  persistence, compatibility, saved-page, and RemoteMemory tests pass. The full
  root JVM suite passes **2,119 tests / 0 failures / 0 errors / 17 skipped**
  across 376 suites with `-PtestHeapSize=1g`.

  **C saved-page update (2026-09-24):** local persistence now exposes pinned-
  root lifecycle, inventory/page/metadata/read/revision, and typed
  revision-checked replace/delete routes. Mutation calls execute once; replace
  returns its new revision in a fixed 65-byte output rather than using a
  side-effecting size query. Three focused ABI Kotlin tests pass; a fresh
  all-groups image has exact 5,718-name annotation/header/inventory/ELF equality,
  and the C fixture passes 26/26 directly and under LLDB with exit 0. Strict C
  compilation passes. The narrowed generator omits all ten routes when memory
  is disabled. The feature-selection JVM test now resolves pruned entrypoints
  reflectively after its feature guard, so the complete test source set
  compiles under reduced selection; the memory-disabled surface test passes.
  A focused `junction,p2p` selection passes both applicable Junction tests
  (three unrelated feature-specific tests skip). No memory-disabled Native
  Image is claimed. Default 21-group generated Java/Kotlin classes were
  restored and recompiled. The final full JVM suite passes: **2,119 tests / 0
  failures / 0 errors / 17 skipped** across 376 suites.

  This remains an incomplete JVM/C port, not end-to-end sandbox parity:
  the selected-main 1,692-line `ContextAccessSandboxingTest` has not been
  ported/run as a whole; some remaining persistence/cache operations are
  still absent, and the full
  selected-main sandbox suite remains unrun. Reflection, remaining
  C/LLDB, lifecycle, cross-platform, and runtime parity gates remain open. The
  fresh same-compiler
  API inventory against exact committed main `0dc8d569db9241baf3cdf87015f0dc048b669f9f`
  reports **2,145** main-only normalized member signatures and **232**
  main-only types (zero changed type-declaration lines), including **209**
  members / **10** types in core. These fresh counts were checked after
  regenerating this worktree's Kotlin 2.4.10 dump; the exact-main dump remains
  pinned at the selected commit. This is a Kotlin compiler API delta, not a
  C/native entrypoint count or completion percentage. **100% parity remains
  unclaimed.**

  **Base persistence-backend C adapter (2026-09-24):** a fresh all-21-group
  GraalVM CE 24.0.2 Linux image at
  `build/native-image-context-persistence-backend-20260924/libtpipe-abi.so`
  built successfully in 15m08s. The three new Java annotations, C prototypes,
  generated enabled-symbol inventory, and ELF exports were checked for the
  exact registry routes. The C fixture passed 32/32 directly and under LLDB,
  with exit 0; it exercised all eight backend operations through ContextBank,
  strict JSON result/error distinctions, id output sizing, clear, and shutdown
  cleanup. Focused adapter/registry tests pass, and the full root JVM suite
  passes **2,125 tests / 0 failures / 0 errors / 17 skipped**. Feature
  generation with `core,handle,callbacks,pipe` omits all three routes, then
  default 21-group generation was restored and recompiled. The adapter keeps
  host ownership of the callback token, clears only its own binding at native
  shutdown, and leaves JVM-installed backends intact. JVM `deepCopy()` code
  and behavior were not changed. At this base-interface checkpoint, optional
  metadata/query/lock interfaces were not yet bridged; the following
  continuation records their opt-in adapter. This slice is not complete
  ContextAccess/persistence parity. **100% parity remains unclaimed.**

  **Optional persistence capability C adapter (2026-09-24):** the original
  setter remains base-only; the additive `setBackendCallbackWithCapabilities`
  accepts independent metadata/query/lock bits and rejects unknown bits. This
  is necessary to preserve the JVM registry's optional-interface detection.
  Metadata get/put/delete and tri-state `resourceExists`, both Lorebook query
  methods, and all six remote lock methods now cross the strict JSON callback
  adapter. Focused registry/adapter tests and the full JVM suite pass
  (**2,128 tests / 0 failures / 0 errors / 17 skipped**). A fresh all-groups
  GraalVM CE 24.0.2 Linux image at
  `build/native-image-context-persistence-capabilities-final-20260924/libtpipe-abi.so`
  built in 14m46s. Java annotations, generated enabled-symbol inventory, C
  header prototypes, and ELF exports match exactly (**5,722 each, zero set
  differences**). The expanded C fixture passes **56/56** directly and under
  LLDB (inferior exit 0), covering base-only behavior, explicit capabilities,
  scope-authorized remote metadata/existence, query leash propagation, lock
  routing, and shutdown cleanup. The narrowed `core,handle,callbacks,pipe`
  generation compiles with `MEMORY=false` and omits all four registry routes;
  default 21-group classes were restored and recompiled. `deepCopy()` remains
  unchanged. Remaining full sandbox/API/provider/module/reflection/platform
  audits and independent review remain open. **100% parity remains unclaimed.**
- [ ] Pipeline/PumpStation/Junction: port all selected-main fields, defaults,
  history transport/source modes, session/control models and event updates,
  latest-content settings, `PromptConfigurationBlock`, and `JunctionDefaults`.
  Add handle/string/JSON mappings and C tests for builder defaults, optional
  fields, event order, session ownership, and failure policy.
- [x] `TraceSink`: additive selected-main JVM behavior and C callback bridge,
  including event JSON plus a callback-scoped Throwable handle for
  `TraceEvent.error`; focused JVM tests, exact-image C callbacks, and LLDB
  replays pass. No JVM `deepCopy()` implementation change.
- [x] Port selected-main `DynamicFunction` callback semantics through the
  C-backed function adapter and registry/context/path/pipe bindings; focused
  JVM/C/LLDB lifecycle and argument/result tests pass. The exhaustive callback
  and final-release audit remains open under task 5.
- [x] Port `LoreBookTokenAccounting` and its ContextWindow/PipeSettings call
  paths without changing existing defaults or token-counting behavior. The
  default remains `ValueOnly`; serialized-entry and full-context policies are
  available through JVM and C routes. Compatibility bridges retain previous
  JVM descriptors, and JVM `deepCopy()` behavior is unchanged. Focused JVM,
  C, and LLDB tests pass; whole-worktree parity remains open.
- [ ] For each ported Kotlin public declaration, retain its JVM signature and
  verify native reflection works. Reimplement only ABI-side operations that
  Graal reflection cannot faithfully support.

### 3. Port provider/default/MCP additions

- [ ] Defaults: add `CodexConfiguration` and all changed provider/grid/
  manifold defaults to the C mapping, including getter/setter/default and
  serialization behavior.
- [ ] GenericOpenAI: port endpoint profiles, request/response policy fields,
  Responses summary-text output, and Anthropic thinking/output settings.
  Verify wire bodies with mock transports, including unset vs explicit
  disablement, streaming order, error parsing, and profile recovery.
- [ ] MCP: port remote and stdio client/configuration APIs and HTTP-host
  settings. Keep `stdio` subprocess framing and Streamable HTTP/session
  behavior distinct; cover credentials, headers, lifecycle/close, timeouts,
  retries, and callbacks with local fake servers/processes only.
- [ ] Re-run provider ABI/API gates. Do not run live AWS/OpenAI/Anthropic/
  Ollama calls as part of offline validation; first audit each test source for
  credentials/network side effects.

### 4. Integrate the selected-main AgentCore and Codex product modules

- [x] Add `TPipe-Codex` to `settings.gradle.kts`, Gradle runtime/test
  dependencies, ABI all-group build dependencies, the independently
  selectable `codex` feature group, selected-project classpath filters, and
  reflection registration. Compiled JVM API dump matches selected main. The
  separate gated `agentcore-live-smoke` harness remains outside the product
  ABI.
- [ ] Add `TPipe-AgentCore` to module settings/dependencies, ABI build
  dependencies, feature ownership, selected-project classpath filters, and
  reflection registration.
- [ ] Port all public AgentCore runtime/session, identity, registry, memory,
  gateway, tools, payments, evaluations, policy, AG-UI, and observability
  models and operations; preserve client/session boundaries and SDK errors.
- [ ] Port all Codex access-profile, credential-store, device/OAuth auth,
  model-catalog, and pipe behavior. Treat local credentials as secrets; tests
  must use fake stores/tokens and must not read or modify the developer's
  Codex credential files. Verify restrictive file permissions on POSIX and
  owner-only ACL behavior on Windows; the current file store only attempts
  best-effort POSIX permissions, so Windows protection is not yet established.
- [ ] Define stable C object handles and ownership for non-C SDK clients,
  Kotlin callbacks/suspend operations, serialized models, streaming events,
  and close/cancel behavior. Add reflection/JNI registration or ABI-side
  bridges with parity tests.
- [ ] Exercise lifecycle and serialization offline; reserve cloud/provider
  live gates for an explicitly authorized, isolated environment.

### 5. Close semantic, field, and feature-selection coverage

- [ ] Audit every public property/field and constructor/default overload from
  the source matrix; test set/get/copy/JSON behavior, nullability, enum mapping,
  errors, and compatibility aliases.
- [ ] Audit callbacks and function binding: registration, invocation,
  reentrancy, exception conversion, timeout/cancellation, unregister, and final
  release. Preserve JVM collection/reference semantics at the C boundary.
- [ ] Audit reflective behavior (`KFunction`, type converters, generic roots,
  serialization, user-defined classes). Add Native Image registrations or C
  fallbacks; demonstrate both configured and unavailable-class behavior.
- [ ] Build and run the declared feature combinations, verify excluded project
  jars/classes are physically absent, and ensure no unselected symbols or
  metadata leak into a reduced image.

### 6. Final validation and release boundary

- [ ] Run Kotlin ABI removal checks against ABI-Modern's exact pre-change
  baseline and compare selected-main source dumps against the coverage matrix.
- [ ] Run full root JVM suite and safe provider suites; separately document
  intentionally skipped live/external tests.
- [ ] Build an all-group Linux image from the final source. Recompute
  annotation/prototype/manifest/ELF sets, compile the broad and focused C
  fixtures in a unique build directory, and run all through LLDB with hit
  counts and inferior exit status.
- [ ] Build/replay Windows `.dll` and macOS `.dylib` artifacts on native host
  runners; re-run naming/header, callback, ownership, and selected-feature
  checks on each.
- [ ] Run memory/sanitizer or equivalent lifecycle attribution where supported;
  review all diffs independently for removed APIs, behavior reductions,
  security bypasses, stale docs, or test gaps.
- [ ] Only then update the progress ledger to 100%; until every required gate
  above is evidenced, status remains in progress.

## Dependencies and risks

- Native Image currently takes about 16 minutes for the all-group Linux build
  and peaked at 9.2 GB RSS. Serialize large builds and avoid competing
  root-main Gradle jobs; preserve enough memory for the desktop session.
- The selected AgentCore module depends on AWS SDK Kotlin clients, and the
  selected Codex module owns an authentication/credential workflow. Their
  external behavior is not safely proven by a compile or a symbol export.
- Provider test modules include unguarded live tests; full default suites may
  make external calls. Inspect and isolate tests before running them.
- The branch has extensive existing dirty changes and an earlier ABI baseline.
  Integration must preserve both existing JVM behavior and ABI-specific code;
  do not bulk-copy root-main `PumpStation` files or perform a blanket reset.
- Kotlin reflection and JVM erased generic roots are not interchangeable in
  Native Image. The ABI bridge must model call-site declared types and object
  ownership explicitly rather than infer that every `deepCopy()` is detached.
- Linux evidence does not establish Windows/macOS image generation, linkage,
  calling conventions, or runtime behavior. Host-native runners are required.

## External interoperability references

These are current upstream context only; selected-main code/tests remain the
parity oracle:

- AWS SDK for Kotlin AgentCore operation surface and session lifecycle:
  [SDK operations](https://docs.aws.amazon.com/sdk-for-kotlin/api/latest/bedrockagentcore/index.html),
  [AgentCore sessions](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/runtime-sessions.html).
- Codex's client-facing app-server protocol and credential handling:
  [OpenAI Codex App Server](https://openai.com/index/unlocking-the-codex-harness/).
- Provider request contracts:
  [OpenAI Responses API](https://platform.openai.com/docs/api-reference/responses),
  [Anthropic Messages API](https://docs.anthropic.com/en/api/messages).
- MCP's transport/session distinction:
  [MCP transport specification](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports).

## Rollout and monitoring

No deployment, publication, commit, or push is authorized by this plan. Keep
all generated libraries and C test executables in unique `build/` directories.
For any later release, publish headers and platform binaries as a matched
versioned set, publish the API/feature manifest, and require consumers to run
the C smoke suite against the exact packaged binaries. Record the selected
feature flags and Native Image/JDK versions for each artifact.

## Communication and revision log

Update this plan and `Abi/ABI-MODERN-PROGRESS.md` after each material API
cluster or validation cycle. Report implemented, verified, unverified, and
missing separately; never infer a completion percentage from symbol or API
counts.

- 2026-09-23: initial plan after user selected committed `main`; current
  compiler/API inventory and fresh Kotlin 2.4.10 Linux/C/LLDB evidence
  recorded. `deepCopy()` JVM behavior remains unchanged. All parity work is
  still open.
- 2026-09-23: added and tested `Abi/scripts/compare_kotlin_api.py` plus its
  unittest suite. The fresh dump comparison reports 2,540 main-only normalized
  member signatures across common modules and AgentCore/Codex; the C-entrypoint
  mapping remains outstanding.
- 2026-09-23: ported the selected-main `TraceSink` JVM contract and added three
  tracing-group C exports for named register/remove/clear. The C callback uses
  existing kind 34 so it receives both the event JSON and a callback-scoped
  Throwable handle, preserving the JVM event's transient `error` value. The
  fresh source API diff closes four declarations and reduces main-only API
  count to 2,536. The final root suite passes **2,045 / 0 failures / 0 errors /
  17 skipped**. Exact-image Java/C/ELF exports match **5,672**; broad C is
  **12,325/0**, TraceSink C is **31/0**, native failure/Throwable/TraceSink C is
  **33/0**, and declared-root deep copy is **22/0** direct and under LLDB.
- 2026-09-23: re-ran the selected-main API comparison against committed
  `main` `0dc8d569db9241baf3cdf87015f0dc048b669f9f` after the DynamicFunction
  callback port. Main-only normalized declarations are **2,529**: **911** in
  common modules and **1,618** in AgentCore/Codex; **83** common-module types
  remain absent. The root JVM suite passes **2,054 / 0 failures / 0 errors /
  17 skipped**. On the latest exact all-feature Linux image, Java entrypoints,
  unique C prototypes, and ELF exports match at **5,674**; broad C and
  DynamicFunction C fixtures pass **12,325/0** and **63/0**, with direct and
  LLDB evidence. `deepCopy()` remains unchanged. ContextAccess/persistence is
  still a cross-layer gap; no C-only policy shortcut is counted as parity.
- 2026-09-23: decomposed the ContextAccess/persistence gap before porting.
  Selected main has **21** centralized scope gates in `ContextBank.kt`, a
  **1,692-line** sandboxing suite, **180** lines of resource metadata, and
  **885** lines of persistence backends. The ABI bridge/bootstrap/header have
  no ContextAccess or SavedPage symbols yet. The next implementation must
  preserve unscoped legacy behavior, enforce scoped denial before payload or
  callback access, retain sidecar/persistence failure semantics, and expose
  equivalent C authority without relying on a C-only policy shim. No production
  code changed during this gap decomposition.
- 2026-09-23: added the exact selected-main JVM `ContextAccess.kt`,
  `ContextResourceMetadata.kt`, and metadata-backend capability interface,
  with a five-test focused suite. The pinned-main comparator now reports
  **2,399** main-only declarations (core **39 types / 463 members**), down
  **130** from the preceding snapshot. This is foundation-only: ContextBank
  still has no scope gates here, and no ContextAccess C ABI or persistence
  backend implementation has been added. Local `checkKotlinAbi` differences
  were checked against the pinned-main dump: the two reported old signatures
  are absent from committed main as well, so they are stale-baseline
  differences, not selected-main removals. **100% remains unclaimed.**
- 2026-09-24: completed the Junction role-prompt bridge for the seven selected-
  main roles without removing or changing JVM `deepCopy()` behavior. Focused
  Kotlin tests pass **5/5** and Junction suites pass **34/34**. A fresh
  GraalVM CE 24.0.2 all-groups Linux image at
  `build/native-image-junction-role-prompts-utf8/libtpipe-abi.so` has exact
  **5,676/5,676/5,676/5,676** membership across Java annotations, generated
  symbol inventory, C header, and ELF exports; the role-prompt C fixture is
  **77/0** direct and under LLDB (inferior exit 0). Review identified and
  repaired default-charset UTF-8 decoding and missing null-size validation;
  the scoped follow-up found no further Junction findings, but was not a full
  worktree review. Fresh API dumps against the pinned commit show **235**
  missing types and **2,337** missing public member signatures (2,184
  normalized plus 153 static synthetic); exact set overlap is 88.60% of types
  and 89.05% of member signatures, not an overall parity score. The branch
  also has 41 types and 12,129 public member signatures beyond selected main;
  preserve that branch-owned surface. ContextAccess C behavior, provider and
  newly added product modules, and the remaining semantic/cross-platform
  gates stay open. **100% remains unclaimed.**
- 2026-09-24: added a tested 19-entrypoint ContextAccess C vertical slice for
  scope lifecycle, policy, metadata, and scoped ContextWindow/TodoList CRUD and
  enumeration. The fresh all-groups image's annotation/generated-inventory/
  header/ELF symbol sets match at 5,695; the C fixture passes 36/36 and LLDB
  hits all 19/19 new exports. JVM authorization and data semantics remain the
  implementation source through `withCoroutineScope` and original suspend
  APIs. Resource-containment callback binding, BANKED_CONTEXT/scoped cache and
  remaining ContextBank operations, the complete selected-main security suite,
  full regression suites, feature variants, platform builds, and independent
  review remain open. **100% remains unclaimed.**
- 2026-09-24: added resource-aware attenuation through the existing kind-28
  two-string Boolean callback. On a fresh GraalVM CE 24.0.2 all-groups Linux
  image, the C fixture passes **44/44** directly and under LLDB; all **20/20**
  ContextAccess/scoped-memory exports resolve and are hit. Java annotations,
  generated inventory, header prototypes, and ELF exports match exactly at
  **5,696** names. The callback is synchronous, host-owned, not retained, and
  uses JVM `ContextAccess.attenuateForResources`; invalid callback signatures
  fail closed. Independent read-only review identified inconsistent legacy
  denial status, missing scoped BANKED_CONTEXT routes, and no scope-bound C
  pipeline execution. Those, remaining ContextBank/cache operations, the full
  selected-main security suite, complete regression suites, feature variants,
  cross-platform builds, and review of this callback addition remain open.
  **100% remains unclaimed.**
- 2026-09-24: implemented fixes for those three reviewed findings in this
  slice. Legacy
  ContextBank adapters now preserve `TPIPE_ERR_ACCESS_DENIED` (`-105`) for
  typed denials without changing generic fallback behavior; scoped
  BANKED_CONTEXT read/update/swap routes call the original JVM suspend APIs;
  and five scope-bound Pipeline entrypoints propagate the immutable scope into
  coroutine children. The focused ContextAccess tests pass **5/5**, the
  ContextAccess/ContextBank/interop set **25/25**, and the full JVM suite
  **2,098 / 0 failures / 0 errors / 17 skipped**. The fresh all-groups image
  `build/native-image-context-access-20260924/libtpipe-abi.so` passes exact
  **5,704**-name annotation/inventory/header/ELF set equality. The C fixture
  passes **77/77** directly and under LLDB (all **28/28** scoped exports hit,
  inferior exit 0); the broad C ABI harness passes **12,325/0** directly on
  that image. A fresh selected-main API comparison still has **235** missing
  types, **2,184** normalized member signatures, and **153** static synthetic
  signatures; preserve the branch's **41** extra types and **12,129** extra
  public signatures. Remaining scoped ContextBank operations, full source and
  field/callback/reflection/feature coverage, providers and product modules,
  cross-platform builds, lifecycle attribution, and final deep review remain
  open. **100% remains unclaimed.**
- 2026-09-24: ported `LoreBookTokenAccounting` from selected main through
  ContextWindow selection/truncation and Pipe token-budget settings, with C
  getter/setter entrypoints and `ValueOnly` as the unchanged default. Added
  serialized-entry and full-context accounting tests across sync/suspend and
  fill-selection paths. Hidden compatibility constructors/copy/method bridges
  preserve prior JVM descriptors; the JVM `deepCopy()` implementation and
  behavior remain untouched, and C tests verify alias-versus-concrete-copy
  semantics plus policy retention. Focused JVM tests pass; a fresh final
  GraalVM CE 24.0.2 image exposes exactly **5,708** matching Java annotation,
  C-header, and ELF export names. Context-routes C passes **52/52** directly
  and under LLDB; declared-root deep-copy C passes **28/28** directly and under
  LLDB. The full test suite first hit the stdio heap guard at 90-91% of its
  default test heap; the two affected stdio classes pass **28/28** in
  isolation, and the complete JVM suite passes with `-PtestHeapSize=1g`.
  A fresh pinned-main API diff (with nested worktrees excluded) reports **233**
  main-only types and **2,299** missing member signatures (2,156 normalized
  plus 143 static synthetic). AgentCore/Codex modules, PumpStation and
  PromptConfiguration, residual context/provider/module semantics,
  feature/reflection/field audits, non-Linux targets, and independent final
  review remain open. **100% parity remains unclaimed.**
- 2026-09-24: ported PumpStation foreground control routing: JVM
  steering/interrupt target modes, synchronous nested-child tracking, route
  resolution/snapshots, and corresponding C getter/setter/JSON routes.
  Background async paths do not replace the foreground interactive target.
  The C route snapshot now uses a typed `JsonObject`; the initial C run caught
  that generic serialization of a heterogeneous map returned an empty string,
  and the corrected image fixes it. The fresh all-groups GraalVM CE 24.0.2
  image at
  `build/native-image-pumpstation-control-routing-jsonfix-20260924/libtpipe-abi.so`
  has matching **5,738**-name sets across source annotations, generated
  bootstrap annotations, header prototypes, and ELF exports. The focused
  routing JVM test passes, the full root suite passes **2,145 / 0 failures / 0
  errors / 17 skipped across 380 suites**, and the PumpStation C fixture passes
  **71/71** directly and under LLDB (55 breakpoint locations, inferior exit
  0). Recursive abort still lacks selected-main cancellation/path-owned/active
  child traversal; DSL target-mode fields, immediate controls and next-boundary
  queueing, and the session event/callback/channel lifecycle remain open.
  **100% parity remains unclaimed.**
- 2026-09-24: brought recursive PumpStation abort to selected-main behavior:
  execution now tracks/cancels its active coroutine job; traversal includes
  normal/reserve path-owned agents and the active foreground child, guarded by
  PumpStation identity to stop cycles. Added JVM regressions for suspended-run
  cancellation and path-owned/active-child traversal, and a C fixture path that
  invokes the existing `P2PInterface_abortRecursive` entrypoint on a station
  with a PumpStation-owned path. Fresh image
  `build/native-image-pumpstation-recursive-abort-20260924/libtpipe-abi.so`
  builds successfully; the PumpStation C fixture passes **74/74** directly and
  under LLDB (57 breakpoint locations, inferior exit 0), and the broad C ABI
  harness passes **12,325/0**. Source annotations, generated bootstrap,
  prototypes, and ELF exports are exactly equal at **5,738** names. The
  focused PumpStation JVM suite passes **8/8**; the full suite passed
  **2,147/0 failures** with the two abort regressions before the additional
  active-child test was added. The latest 2,148-test full run had one failure
  in the timing threshold of existing `CountBinaryTokensTest`; that 14-test
  class passes in isolation. Treat the overall full-suite gate as unresolved,
  not clean. The pinned-main API delta remains **227 types / 2,227 members**.
  Session models/update channel and remaining control APIs are still open, as
  are provider/module ports, exhaustive field/reflection/callback/feature
  coverage, non-Linux images, and independent final review. **100% parity
  remains unclaimed.**
- 2026-09-24: ported committed-main PumpStation rejected-output visibility
  with independent durable-history and immediate-repair controls, true
  legacy defaults, DSL and setter/getter exposure, and event/trace preservation.
  Hidden secondary constructor and copy overloads retain the prior six-field
  JVM descriptors. The existing C failure-policy JSON routes serialize and
  round-trip the new values, including omitted-field default behavior. Full
  JVM suite: **2,176 / 0 failures / 0 errors / 17 skipped across 388 suites**.
  Fresh all-group Linux image
  `build/native-image-rejected-dispatch-output-policy-final-20260924/libtpipe-abi.so`;
  annotation/generated-inventory/header/ELF sets match at **5,754**. C and LLDB
  PumpStation fixture: **79/79**, inferior exit 0; both failure-policy JSON
  symbols are hit under LLDB. Current API delta: **222 types / 1,961 normalized
  members / 135 static synthetic signatures**. The user-confirmed goal-history
  default remains `Curated`. Scoped review found no issues; final cross-surface,
  provider, feature, reflection, and non-Linux gates remain open.
- 2026-09-24: re-audited JVM/C `deepCopy()` safety without changing the
  implementation. Focused JVM copy/fallback tests pass **34/34**; against the
  current fresh Linux image, the declared-root C ownership probe passes
  **22/22** directly and under LLDB, with clean finalize/teardown. The C bridge
  retains JVM declared-root alias-vs-copy behavior and independent alias
  ownership. User-defined constructor/getter effects and arbitrary application
  reflection reachability remain explicit limits; no whole-product parity
  claim follows from this focused audit.

## Continuation gate (2026-09-24, Pipe transport exception handling)

Ported the committed-main transport-failure path through `Pipe.execute`: child
provider failures are caught under `supervisorScope`; nested `IOException` and
transport `P2PException` causes use the shared bounded retry counter, restore
the pre-call snapshot, trace retry/failure, and invoke the existing exception
callback. The successful-execution retry-counter clear—present on selected main
but missing in the ABI worktree—was restored after the added per-execution
budget test exposed the gap. No `deepCopy()` implementation was changed.

The native surface adds
`TPipe_PipeTimeoutManager_handleExceptionSignal(pipe, content, throwable)`.
It consumes the original Throwable handle synchronously (normally while inside
the C exception callback) and returns an independently retained content
handle. C coverage verifies both same-object/no-snapshot termination and a
detached saved snapshot with restored text and `repeatPipe`; releasing the
returned handle leaves the original caller-owned handle valid.

Validation: the full root JVM suite passes **2,179 tests / 0 failures / 0
errors / 17 skipped across 388 suites**. A fresh all-21-group GraalVM CE
24.0.2 Linux image at
`build/native-image-transport-exception-retry-reset-20260924/libtpipe-abi.so`
builds successfully. Java entrypoint annotations, generated enabled-symbol
manifest, C header declarations, and ELF exports each contain **5,755** names
with exact set equality. The focused Throwable C fixture passes **45/45**
directly and under LLDB (15 breakpoint locations; inferior exit 0). Excluding
the `pipe` feature group omits the new symbol. Strict C `-Werror` syntax and
`git diff --check` pass; an independent read-only review found no actionable
issues.

The same-compiler dump comparison against isolated selected-main commit
`0dc8d569db9241baf3cdf87015f0dc048b669f9f` now reports **222 main-only types /
1,948 normalized member signatures** (1,852 non-synthetic plus 96 non-static
synthetic) and **135 static synthetic signatures**, including **12 remaining
core-only signatures**. AgentCore/Codex, provider modules, PumpStation and
ContextBank residuals, complete C coverage mapping, exhaustive field/reflection/
callback/feature audits, and Windows/macOS shared libraries remain open.
**Overall parity remains in progress; 100% is not claimed.**

## Continuation gate (2026-09-25, implementation-plan scope and C string limits)

Restored `ContextAccess.withCurrentScope` around the Manifold lifecycle guard,
preserving JVM caller authority across coroutine dispatcher changes. On the C
side, Manifold and PumpStation plan setters now reject inputs whose UTF-8 byte
length exceeds `maxStringLength` with `TPIPE_ERR_INVALID_ARGUMENT` before
mutating plan state. This prevents a successful set from creating a plan that
the matching getter cannot return. The JVM setters and `deepCopy()` contract
remain unchanged. User-selected defaults stay aligned with committed main:
latest content uses the suffix and suppresses exact-history duplicates,
history transport is `TextOnly`, and goal history is `Curated`.

Validation: focused plan/ContextAccess/ABI bridge tests pass, and the
offline-capable full Gradle matrix passes **2,527 tests / 0 failures / 0 errors /
29 skipped**. Bedrock, GenericOpenAI, and Ollama module test tasks remain
excluded due unavailable external provider/local-service prerequisites. A fresh
all-21-group Linux library was built at
`build/native-image-review-fixes-20260925/libtpipe-abi.so` in **14m48s**.
Entrypoint annotations, enabled-symbol inventory, checked-in C prototypes, and
ELF exports match exactly at **5,759** names with no duplicate exports. The
Manifold/PumpStation C fixtures pass **28/28** and **86/86** directly and under
LLDB; the broad C ABI harness passes **12,338/0** using an untracked output
binary, including configured-size rejection, previous-value readback, and
UTF-8 byte-count cases. Two scoped independent reviews returned **`No
findings.`**; they do not replace the final whole-goal audit.

The exact-pinned-main API delta is now **222 types / 1,948 normalized members /
135 static synthetic**, including **12 core signatures**; all still-missing
AgentCore/Codex/provider APIs and the remaining public fields, reflection,
callbacks, feature combinations, cross-platform binaries, and complete C/LLDB
coverage remain open. **100% parity is not claimed.**

## Continuation gate (2026-09-25, structured PCP return parity)

The C callback bridge now supports an owned `MultimodalContent` callback
result and `PathObject` preserves that structured object through PCP execution,
including its binary payload, metadata, control flags, and output capture.
Configured callback failures propagate; only an unconfigured standalone path
retains inherited pass-through. The JVM's `deepCopy()` implementation and
pre-existing `PathObject` pass-through behavior are unchanged.

The full root suite passes **2,196 / 0 failures / 0 errors / 17 skipped**. A
fresh all-21-group GraalVM CE 24.0.2 Linux image at
`build/native-image-pcp-native-output-20260925-v5/libtpipe-abi.so` builds
successfully. Annotation, enabled-inventory, checked-in C header, and ELF
symbol sets match at **5,759** names. The focused C fixture passes **104/104**
directly and under LLDB; strict C syntax, platform naming, and `git diff
--check` pass. Independent follow-up review: **No findings.**

User-confirmed PumpStation defaults now include suffix latest-content
placement, exact-history duplicate suppression, `TextOnly` history transport,
and `Curated` goal-history source. The refreshed same-compiler API comparison
against committed main `0dc8d569db9241baf3cdf87015f0dc048b669f9f` reports
**216 main-only types / 1,860 normalized members / 130 static synthetic
members** (1,990 missing member signatures total), with no remaining core
main-only signatures; ABI-Modern retains 48 extra core types / 12,243 member
signatures. The 2026-09-25 all-feature Linux image exports **5,762** unique
symbols with exact annotation/header/ELF set equality. Its focused C fixture
passes **19/19** directly and under LLDB, and the broad C harness passes
**12,354/0**. AgentCore/Codex, provider and remaining C behavior parity,
reflection/field/feature audits, non-Linux builds, and the final whole-goal
review remain open; **100% is not claimed.**

## Continuation gate (2026-09-25, Codex AuthManager C ABI)

Added the selected-main Codex auth-manager lifecycle to the C surface: create
from `CodexConfiguration`, current-account and secret-bearing authorization
JSON, typed credential-store access, refresh-if-needed, logout, and release.
The bridge delegates to the existing JVM manager/factory and retains the
manager's HTTP client until ABI shutdown to preserve shared Defaults-pipe
ownership. A dedicated offline C fixture passes **39/39** directly and under
LLDB, with all **21** configured entrypoint breakpoints hit; the focused JVM
ABI class passes **7/7**.

A fresh `core,handle,callbacks,codex` Linux Native Image built with a 6 GB heap
and four workers. Its generated manifest, selected Java annotations, and ELF
exports are exact at **56 symbols**, and the checked-in C header contains the
selected declarations. This is not an all-feature artifact. Several all-feature
build attempts and one 8 GB Codex-only attempt ended with unexplained SIGTERM
(143), without source diagnostics or cgroup OOM kills. The prior all-feature
image predates the seven manager symbols; fresh all-feature build/C/LLDB proof,
device login, catalog/provider operations, AgentCore, remaining API/behavior
mapping, exhaustive reflection/field/callback/feature audits, cross-platform
images, full-suite validation, and whole-goal review remain open. The selected
committed-main defaults remain suffix placement, duplicate suppression,
`TextOnly`, and `Curated`; no JVM `deepCopy()` implementation changed.
**Overall parity remains active; 100% is not claimed.**

## Continuation gate (2026-09-25, Codex model-catalog C ABI)

Five C routes now expose the existing Codex model catalog: create from an
auth-manager handle, refresh, normalized models JSON, last full-catalog JSON,
and release. The adapter shares the manager-owned HTTP client, preserves the
JVM public contract, serializes every model/service-tier field and nullable
value, and prevents output-buffer size queries from refreshing the catalog.

The offline C fixture passes **53/53** directly and under LLDB, and all **19
unique entrypoint breakpoints** resolve and are hit. A fresh Codex-selected
Linux image matches the generated symbol manifest, Java annotations, and ELF
exports exactly at **61**, with all selected declarations in the full C
header. Codex-disabled generation emits 27 symbols and zero Codex symbols;
default all-group generated sources/classes were restored and compiled.
Focused catalog JVM test, Codex JVM ABI check, root compilation, ABI platform
naming, strict C compilation, and diff whitespace checks pass. This does not
replace a fresh all-feature image or all-feature regression run.

Catalog access is closed for this focused slice. Device auth, provider pipes,
AgentCore, remaining API/behavior parity, field/reflection/callback/feature
audits, fresh all-feature image and broad C/LLDB regression, cross-platform
images, full JVM suite, and whole-goal independent review remain open. The
required `review-agent` skill/tool is not installed and the available agent
thread limit prevented a reviewer, so no clean independent review is claimed.
Selected-main defaults remain suffix placement, exact duplicate suppression,
`TextOnly`, and `Curated`; JVM `deepCopy()` was not changed. **The parity goal
remains active; 100% is not claimed.**

## Continuation gate (2026-09-25, Codex device-login C ABI)

Four C entrypoints now request a Codex device challenge into a typed handle,
read display-safe JSON, complete the existing JVM poll/exchange flow, and
release the challenge. The opaque session identifier and polling interval
stay inside the handle; display JSON exposes only the JVM-public verification
URL and user code. The ABI delegates to `CodexAuthManager` suspend methods and
does not modify Codex JVM behavior or public signatures.

The two focused root tests pass, including an offline local HTTP-server flow
that verifies the challenge request, polling payload, form token exchange,
non-secret account JSON, and saved credentials. The native C auth fixture is
**43/43** directly and under LLDB; all four new C entrypoints resolve and are
hit, with invalid-handle behavior covered from C. The successful device-login
network flow is tested through the Kotlin bridge, not yet through C against a
local endpoint.

A fresh `core,handle,callbacks,codex` GraalVM CE 24.0.2 Linux image built in
**5m22s**. Its selected Java entrypoints and ELF exports match exactly at **65**
unique symbols with no duplicates; the full C header contains all selected
declarations. Codex JVM ABI, ABI platform naming, strict C syntax, metadata
JSON, and scoped diff checks pass. This focused image does not close the fresh
all-feature image/broad harness, full successful C login, AgentCore,
provider-pipe, remaining API/behavior, reflection/field/callback/feature,
Windows/macOS, full-suite, or independent-review gates. The last recorded
source-dump gap remains 193 main-only types and 1,652 normalized members plus
114 static synthetic signatures; these are not a percentage. Selected-main
defaults remain suffix placement, exact duplicate suppression, `TextOnly`,
and `Curated`, and JVM `deepCopy()` is unchanged. **Overall parity remains
active; 100% is not claimed.**

## Continuation gate (2026-09-25, AgentCore memory-codec C ABI)

Added six independently selectable `agentcore` C entrypoints for the selected-
main `AgentCoreMemoryCodec`: max payload constant, encode, decode, checksum,
chunk count, and indexed chunk reads. The bridge invokes the same Kotlin
singleton and methods reflectively; gzip/Base64, UTF-8 payload fidelity,
SHA-256 formatting, 12,000-character chunk boundaries, and invalid-index
semantics remain owned by the JVM implementation. Added precise reachability
metadata for the codec singleton's declared fields and methods. No AgentCore
JVM implementation or `deepCopy()` behavior changed.

The focused JVM ABI tests pass **2/2**. A fresh Linux Native Image selecting
`core,handle,callbacks,agentcore` built successfully in **5m29s** at
`build/native-image-agentcore-codec-metadata-20260925/`, using 5 GB / two
workers and the existing diagnostic option
`-PtpipeAbi.reflectionRegistration=false`. The metadata keeps the codec's
specific reflective lookups reachable in this image; this does **not** verify
the default broad feature-aware reflection scanner. The C fixture passes
**31/31** directly and under LLDB; all nine lifecycle/codec breakpoint
locations resolve and are hit, including all six new routes. The generated
enabled-symbol manifest, selected Java annotations, and ELF exports are exact
at **33 symbols**; all 33 have declarations in the checked-in full C header.
Strict `-Werror` C compilation, reachability-metadata JSON parsing, and scoped
`git diff --check` pass.

Default reflection-enabled AgentCore image attempts remain an open gate: 5 GB
/ two workers and 6 GB / four workers ended in explicit Java heap OOM; a 6 GB
/ one-worker run ended with unexplained exit 143. The owning user cgroup has
unlimited memory and zero OOM/OOM-kill events, so the SIGTERM sender is
unknown. Do not treat the diagnostic image as full AgentCore reflection proof.

The refreshed same-compiler JVM comparison now has **9 main-only types / 119
normalized members / 9 static synthetic members** (24 normalized in Defaults;
95 normalized plus 9 types in GenericOpenAI). AgentCore's selected-main source
is now exact-main-identical at **175 public types / 1,410 normalized members / 98
static synthetic members**, while its C coverage remains six codec routes.
ABI-Modern-only APIs still include 48 core types / 12,353 normalized members
and 64 normalized plus 9 static synthetic members across Defaults,
GenericOpenAI, OpenRouter, and Tuner; they must be preserved.

The target remains committed main
`0dc8d569db9241baf3cdf87015f0dc048b669f9f`; PumpStation prompt/history
defaults are suffix placement, exact duplicate suppression, `TextOnly`, and
`Curated`. Remaining gates include the rest of AgentCore's public C API and
field/behavior mapping, default reflection-enabled and fresh all-feature
images, broad C/LLDB regression, full JVM/provider suites, callback/feature
and ownership audits, cross-platform builds, and final independent review.
**The parity goal remains active; 100% is not claimed.**

## Continuation gate (2026-09-25, AgentCore memory namespace C ABI)

Added the two AgentCore namespace expansion entrypoints to the `agentcore`
feature group: template expansion and named-strategy configuration expansion.
The Kotlin bridge invokes the selected-main public
`AgentCoreMemoryNamespaceTemplate` and
`AgentCoreMemoryNamespaceConfiguration` constructors and `expand` methods;
it preserves JVM override precedence and validation, while the JSON adapter
rejects non-string values rather than coercing them. Exact reflection metadata
keeps both public types reachable. No AgentCore JVM source, JVM API, or
`deepCopy()` implementation changed.

The focused ABI JVM tests pass **4/4**, the full AgentCore module suite passes
**85/85**, and the AgentCore source tree is directory-identical to the pinned
committed-main tree. Strict C compilation passes. A fresh Linux image selecting
`core,handle,callbacks,agentcore` built in **5m14s** at
`build/native-image-agentcore-namespace-20260925-retry1/`, with 5 GB / two
workers and `-PtpipeAbi.reflectionRegistration=false`. The foreground attempt
was terminated with exit 143; the detached retry completed. No kernel OOM
record was observed, but the current environment exposes no cgroup memory
controller, so the original signal source is not proven. The diagnostic image
uses explicit per-type metadata and does **not** verify the default broad
reflection scanner.

Against that image, the C fixture passes **43/43** directly and under LLDB.
All **11** expected lifecycle, codec, and namespace entrypoints resolve and
are hit (28 total breakpoint hits). The generated selected manifest, Java
`@CEntryPoint` names, and ELF exports match exactly at **35 unique symbols**;
all selected names are declared in the full checked-in C header, with no
duplicate ELF exports. Reachability JSON parsing and scoped diff checks pass.

The refreshed JVM source-dump comparison is unchanged: **9 main-only types / 119
normalized members / 9 static synthetic members** (Defaults: 24 normalized;
GenericOpenAI: 95 normalized / 9 types). AgentCore's exact-main API inventory
remains 175 public types / 1,410 normalized members / 98 static synthetic
members; only eight AgentCore C operations are covered so far. ABI-Modern-only
APIs remain in scope for preservation: 48 core types / 12,353 normalized
members, plus 64 normalized and 9 static synthetic members across Defaults,
GenericOpenAI, OpenRouter, and Tuner.

Selected-main defaults remain suffix prompt placement, exact-history duplicate
suppression, `historyTransport=TextOnly`, and `goalHistorySource=Curated`.
Still open: the rest of AgentCore's public symbols and behavior, the default
reflection-enabled and fresh all-feature images, broad C/LLDB regression, full
JVM/provider validation, callback/feature/ownership/reflection audits,
cross-platform images, and final independent review. **Overall parity remains
active; 100% is not claimed.**

---

## 2026-12-01 Addendum — Target Advanced to `main` `8108b982`

- Committed `main` target progressed from `0dc8d569` to `8108b982` (66 commits).
- Merged cleanly into `work/abi-modern` (`eec61e58`, `7681cfb1`) and bridged across Slices A (`5c69ceff`), B (`2fc80e2a`), C (`4ffe8e64`), D (`233e1518`), and E (`cd26cfa8`+) to reach **6,170** exported `@CEntryPoint` symbols (`1:1` Java/header/ELF parity), **1,702** reduced `core,handle,callbacks,pipe` exports (`0` leakage), **12,354/0** broad C + **6,170**-resolved LLDB smoke, and all Slice A/B/C/E C+LLDB and full root `:test` (`2,868/0`) gates passing.
