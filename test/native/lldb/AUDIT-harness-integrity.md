# AUDIT: LLDB harness integrity (`test/native/lldb/*.lldb` + `test/native/c/Makefile`)

Scope: the LLDB batch harness of the TPipe GraalVM native C ABI, in the worktree
`.worktrees/abi-modern`. Audit performed statically; see "Verification status" below.

## Headline numbers

| Measure | Count |
|---------|-------|
| `.lldb` scripts present at audit start | 67 |
| `.lldb` scripts present after this audit | 69 (2 authored here) |
| `-lldb` Make targets | 70 |
| LLDB invocations that pass a script file (`-s ../lldb/...`) | 70 |
| DEAD-WIRED scripts before (no Make target invoked them) | 3 |
| DEAD-WIRED scripts after | 0 |
| NO-ASSERTION scripts before (bare `quit`, could not fail) | 7 |
| NO-ASSERTION scripts after | 0 |
| `-lldb` targets that passed no script at all before | 2 |
| `-lldb` targets that pass no script after | 0 |
| Scripts whose own header describes a check the script never performed | 1 before, 0 after |
| VACUOUS-ASSERTION scripts found | 0 |
| Scripts with a coverage gate (location count) after | 22 |
| Scripts that are exit-status-only after | 47 |

The assignment said "~68 scripts"; the directory holds **67** at audit start, and
every Makefile script reference resolves to a real file, before and after this
audit.

Two assertion classes are in use after the fixes:

* **coverage gate + inferior exit status** (22 scripts) - the script computes how
  many breakpoint locations resolved and how many were hit, gates `quit` on that
  count, and also propagates the inferior's exit status. This fails if an export
  disappears even when the fixture happens not to call it.
* **inferior exit status only** (47 scripts) - breakpoints set, auto-continue, and
  `quit <inferior status>`. This **can fail** (a broken ABI that makes the fixture
  return non-zero fails the target); it is weaker, because it does not notice a
  missing export the fixture never calls. These were left untouched; see
  "Findings deliberately not fixed".

## Method

1. Read the scripts to learn the house idiom.
2. Parsed `test/native/c/Makefile` into target -> recipe and built a bidirectional
   map: script file -> `-lldb` targets that pass it via `-s ../lldb/<name>.lldb`,
   and target -> script file.
3. Classified every script as DEAD-WIRED / NO-ASSERTION / VACUOUS-ASSERTION-or-weak,
   judging each assertion by what it would do **if the ABI were broken**.
4. Fixed conservatively: additions plus wiring only. No existing assertion was
   removed or weakened.

The prior recon's suspect list was re-verified rather than trusted, by
re-deriving both sets from the files themselves (`grep -L 'HandleCommand("quit "'`
and `grep -nE '^\s*quit\s*$'` for the ungated set; a script/count comparison for
the dead-wired set). The recon's three dead-wired names and its ungated set were
confirmed exactly.

`p2p-pipeline-handles` and `p2p-interface-objects` in the `.PHONY` line were
checked: they name the *non*-`lldb` targets, so they did not wire the two
`p2p_*_handles.lldb` scripts. Those two scripts really were dead-wired.

The classification of each script as coverage-gated or exit-status-only was
decided by matching the script's own text against three count-comparison shapes
(a named counter compared against a literal; `len(...)` compared against a
literal; `GetNumLocations()` compared against a literal), not by keyword
guessing. An earlier keyword-based pass over-reported the gated set; the numbers
in this file come from the count-comparison pass.

## Full script -> Make target mapping

| # | Script | Wired to Make target(s) | Assertion class | Before audit | Change made |
|---|--------|--------------------------|-----------------|--------------|-------------|
| 1 | `agentcore_clients.lldb` | `test-agentcore-clients-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 2 | `agentcore_memory_codec.lldb` | `test-agentcore-memory-codec-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 3 | `bedrock_config_bridge.lldb` | `test-bedrock-config-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 4 | `codex_auth_manager.lldb` | `test-codex-auth-manager-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 5 | `codex_defaults.lldb` | `test-codex-defaults-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 6 | `codex_model_catalog.lldb` | `test-codex-model-catalog-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 7 | `connector_feature_selection.lldb` | `test-connector-feature-selection-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 8 | `container_content_routes.lldb` | `test-container-content-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 9 | `content_deepcopy.lldb` | `test-content-deepcopy-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 10 | `context_access.lldb` | `test-context-access-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 11 | `context_copy_routes.lldb` | `test-context-copy-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 12 | `context_lock_isolated.lldb` | `test-context-lock-isolated-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 13 | `context_memory_selection.lldb` | `test-context-memory-selection-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 14 | `context_persistence_backend.lldb` | `test-context-persistence-backend-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 15 | `context_remaining_routes.lldb` | `test-context-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 16 | `context_remote_routes.lldb` | `test-context-remote-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 17 | `contextbank_error_diagnostic.lldb` | `test-contextbank-error-diagnostic-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 18 | `declared_handle_callback_strict.lldb` | `test-declared-handle-callback-strict-lldb` | coverage gate + inferior exit status | NO-ASSERTION (bare `quit`, always exit 0) | Added: coverage gate resolved==12 and hit==12 + inferior-status propagation (previously bare quit, always exit 0). |
| 19 | `deepcopy_declared_root.lldb` | `test-deep-copy-root-lldb` | coverage gate + inferior exit status | runs and can fail | Added: coverage gate resolved==7 and hit==7 appended after the existing print. Existing print and exit-status quit left untouched; gate overrides the status when coverage is short. |
| 20 | `distribution_grid_defaults_remaining_routes.lldb` | `test-distribution-grid-defaults-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 21 | `distribution_grid_state_remaining_routes.lldb` | `test-distribution-grid-state-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 22 | `dto_remaining_routes.lldb` | `test-dto-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 23 | `dto_state_remaining_routes.lldb` | `test-dto-state-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 24 | `dynamic_function_callback.lldb` | `test-dynamic-function-callback-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 25 | `generic_openai_access_profile.lldb` | `test-generic-openai-access-profile-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 26 | `highbit_handle_cycle.lldb` | `test-highbit-handle-cycle-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 27 | `host_entrypoints.lldb` | `test-host-entrypoints-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 28 | `junction_dto_remaining_routes.lldb` | `test-junction-dto-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 29 | `junction_remaining_routes.lldb` | `test-junction-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 30 | `junction_role_prompts.lldb` | `test-junction-role-prompts-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 31 | `junction_workflow_json.lldb` | `test-junction-workflow-json-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 32 | `local_context_persistence.lldb` | `test-local-context-persistence-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 33 | `manifold_remaining_routes.lldb` | `test-manifold-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 34 | `mcp_client_roles.lldb` | `test-mcp-client-roles-lldb` | coverage gate + inferior exit status | exit-status only; the hit check its own header describes was absent | Added: coverage gate (>=1 location resolved and hit) + a printed coverage reading. The script header has always claimed that "a run that reports no hits means the client surface is not reachable from C", but the script never computed, printed or gated hits, so that condition could not fail the target. Existing breakpoint regex, auto-continue and exit-status propagation left untouched. |
| 35 | `mcp_json_surface.lldb` | `test-mcp-json-surface-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 36 | `mcp_remaining_routes.lldb` | `test-mcp-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 37 | `metadata_bank_memory_group.lldb` | `test-metadata-bank-memory-group-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 38 | `mutex_lock_routes.lldb` | `test-mutex-lock-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 39 | `ollama_endpoints.lldb` | `test-ollama-endpoints-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 40 | `ollama_public_utilities.lldb` | `test-ollama-utilities-custom-deallocator-lldb`, `test-ollama-utilities-lldb` | coverage gate + inferior exit status | NO-ASSERTION (bare `quit`, always exit 0) | Added: coverage gate resolved==1 and hit==1 + inferior-status propagation (previously bare quit, always exit 0). |
| 41 | `ollama_serve_entrypoint.lldb` | `test-ollama-serve-lldb` | coverage gate + inferior exit status | runs and can fail | NEW script authored during this audit; Make target test-ollama-serve-lldb previously invoked lldb with no script, no breakpoints and no status propagation. |
| 42 | `ollama_typical_p.lldb` | `test-ollama-typicalp-lldb` | coverage gate + inferior exit status | NO-ASSERTION (bare `quit`, always exit 0) | Added: coverage gate resolved==1 and hit==1 + inferior-status propagation (previously bare quit, always exit 0). |
| 43 | `output_buffer_staging.lldb` | `test-output-buffer-staging-lldb` | coverage gate + inferior exit status | runs and can fail | NEW script authored during this audit; Make target test-output-buffer-staging-lldb previously invoked lldb with no script, no breakpoints and no status propagation. |
| 44 | `p2p_distribution_dto_remaining_routes.lldb` | `test-p2p-distribution-dto-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 45 | `p2p_hosted_registry_client_tools.lldb` | `test-p2p-hosted-registry-client-tools-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 46 | `p2p_interface_object_handles.lldb` | `test-p2p-interface-objects-lldb` | coverage gate + inferior exit status | DEAD-WIRED (no Make target) | Added: coverage gate (>=1 location resolved and hit) + inferior-status propagation; wired to new Make target. Header comments out the unresolvable platform/file lines. |
| 47 | `p2p_pipeline_handles.lldb` | `test-p2p-pipeline-handles-lldb` | coverage gate + inferior exit status | DEAD-WIRED (no Make target) | Added: coverage gate (>=1 location resolved and hit) + inferior-status propagation; wired to new Make target. Header comments out the unresolvable platform/file lines. |
| 48 | `p2p_query_remaining_routes.lldb` | `test-p2p-query-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 49 | `path_object_remaining_routes.lldb` | `test-path-object-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 50 | `pcp_executor_execute_routes.lldb` | `test-pcp-executor-execute-routes-lldb` | coverage gate + inferior exit status | NO-ASSERTION (bare `quit`, always exit 0) | Added: coverage gate resolved==7 and hit==7 + inferior-status propagation (previously bare quit, always exit 0). |
| 51 | `pipe_field_strings.lldb` | `test-pipe-field-strings-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 52 | `pipe_remaining_routes.lldb` | `test-pipe-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 53 | `pipeline_remaining_routes.lldb` | `test-pipeline-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 54 | `policy_registry_remaining_routes.lldb` | `test-policy-registry-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 55 | `pump_station_remaining_routes.lldb` | `test-pump-station-remaining-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 56 | `pump_station_session.lldb` | `test-pump-station-session-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 57 | `reflection_prefix.lldb` | `test-reflection-prefix-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 58 | `smoke.lldb` | `test-smoke-lldb` | coverage gate + inferior exit status | DEAD-WIRED (no Make target) | Added: coverage gate (>=1 location resolved and hit) + inferior-status propagation; wired to new Make target. Header comments out the repo-root-relative platform/file lines so Make supplies them. |
| 59 | `stdio_buffer_routes.lldb` | `test-stdio-buffer-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 60 | `stdio_session_routes.lldb` | `test-stdio-session-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 61 | `symbol_manifest_parity.lldb` | `test-symbol-manifest-parity-lldb` | inferior exit status only (deliberate) | runs and can fail | none (left alone deliberately - see findings) |
| 62 | `throwable_callback.lldb` | `test-throwable-callback-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 63 | `trace_provider_configs.lldb` | `test-trace-provider-configs-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 64 | `trace_registry_store_lazy.lldb` | `test-trace-registry-store-lazy-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 65 | `trace_server_typed_config.lldb` | `test-trace-typed-config-lldb` | coverage gate + inferior exit status | runs and can fail | Pre-existing assertion, sound |
| 66 | `trace_sink_callback.lldb` | `test-trace-sink-callback-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 67 | `trace_store_file_backed_route.lldb` | `test-trace-store-file-backed-route-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 68 | `util_http_routes.lldb` | `test-util-http-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |
| 69 | `util_type_reflection_routes.lldb` | `test-util-type-reflection-routes-lldb` | inferior exit status only | runs and can fail | Pre-existing assertion, sound |

## Defects found and fixed

| # | Script / target | Category | What changed | Verified? |
|---|--------|----------|--------------|-----------|
| 1 | `declared_handle_callback_strict.lldb` | NO-ASSERTION | Gated `quit` on `resolved==12 and hit==12` plus inferior exit status. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 2 | `pcp_executor_execute_routes.lldb` | NO-ASSERTION | Gated `quit` on `resolved==7 and hit==7` plus inferior exit status. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 3 | `ollama_public_utilities.lldb` | NO-ASSERTION | Gated `quit` on `resolved==1 and hit==1` plus inferior exit status. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 4 | `ollama_typical_p.lldb` | NO-ASSERTION | Gated `quit` on `resolved==1 and hit==1` plus inferior exit status. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 5 | `deepcopy_declared_root.lldb` | NO-ASSERTION (printed-not-gated) | Coverage was computed and printed but never gated. Added a gate `resolved==7 and hit==7`. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 6 | `smoke.lldb` | DEAD-WIRED + NO-ASSERTION | Added Make target `test-smoke-lldb` (+ `.PHONY`). Added a gate (>=1 resolved and >=1 hit) plus status propagation. Commented out the repo-root-relative `platform select host` / `file test/native/c/test_tpipe_abi` lines so the Make target's `-o` selection is not overridden by an unresolvable path. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 7 | `p2p_pipeline_handles.lldb` | DEAD-WIRED + NO-ASSERTION | Added Make target `test-p2p-pipeline-handles-lldb` (+ `.PHONY`), house idiom, `LD_LIBRARY_PATH` from `P2P_PIPELINE_SO`. Added gate + status propagation. Commented out the in-script `file build/...` line. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 8 | `p2p_interface_object_handles.lldb` | DEAD-WIRED + NO-ASSERTION | Added Make target `test-p2p-interface-objects-lldb` (+ `.PHONY`), house idiom, `LD_LIBRARY_PATH` from `P2P_INTERFACE_OBJECT_SO`. Added gate + status propagation. Commented out the in-script `file build/...` line. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 9 | `test-ollama-serve-lldb` (Make target) | NO-ASSERTION (target, no script existed) | Target ran `lldb --batch -o run -- <bin>`: no breakpoints, and lldb's own exit code does not carry the inferior's status. Authored `test/native/lldb/ollama_serve_entrypoint.lldb` (wide `^TPipe_` regex, gate + status propagation) and pointed the target at it in the house idiom. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 10 | `test-output-buffer-staging-lldb` (Make target) | NO-ASSERTION (target, no script existed) | Target ran `lldb --batch -o 'file ...' -o run`: no breakpoints, no status propagation. Authored `test/native/lldb/output_buffer_staging.lldb` and pointed the target at it in the house idiom. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |
| 11 | `mcp_client_roles.lldb` | WEAK / DOCUMENTED-BUT-ABSENT CHECK (outside the three named categories, same family) | The header states that "a run that reports no hits means the client surface is not reachable from C", but the script neither computed, printed nor gated hits: a run in which the whole `TPipe_MCP_*` client surface resolved to nothing still exited 0. Added a printed coverage reading and a gate on `>=1 resolved and >=1 hit`, keeping the existing breakpoint regex, auto-continue and exit-status propagation. | Logic verified against a stubbed LLDB API; LLDB execution not verified here. |

The gate added to `mcp_client_roles.lldb` is deliberately a "at least one
location resolves and is hit" gate rather than a hard-coded count. The breakpoint
regex enumerates 52 possible `TPipe_MCP_*` symbols whose true export count cannot
be read off the staged image (which is stale - see finding 2), so any hard-coded
count would risk being unsatisfiable-false. The weak form still fails the exact
condition the header names, and cannot fail spuriously.

No VACUOUS-ASSERTION instance was found among the scripts that already asserted:
every pre-existing hard-coded location count that could be cross-checked against
the staged symbol table matched the image (see "Cross-checks" below), and every
pre-existing gate is a real conjunction of coverage and inferior status.

## Verification status

**Nothing in this audit was executed against a real LLDB or a real native image.**
There is no `lldb` binary on PATH in this session and `ptrace` is denied by the
sandbox, so no script was run, and no build was run (a `native-image` build owned
the machine throughout). Consequently:

* No change here is claimed to "pass". Each change is claimed only to *contain a
  meaningful assertion or wiring* that would fail if the ABI were wrong.
* Every fix above is **UNVERIFIED BY EXECUTION**.
* What *was* verified statically:
  * all embedded Python in all 69 scripts compiles (`compile()`, 0 syntax errors);
  * the assertion logic of the 9 modified scripts and 2 new scripts was executed
    against a stubbed LLDB API (21 baseline cases for the 8 earlier scripts plus 4
    for `mcp_client_roles.lldb`) with the two `script` blocks sharing one
    namespace, exactly as LLDB's embedded interpreter does. Cases covered: full
    coverage -> `quit 0`; one location unresolved -> `quit 1`; one route never hit
    -> `quit 1`; zero locations resolved (surface unreachable) -> `quit 1`;
    inferior exited non-zero -> that status propagates; inferior never exited ->
    `quit 1`; zero locations resolved with a non-zero inferior status -> `quit 1`
    (coverage failure dominates, as intended);
  * the script <-> Make target map is total in both directions (69 scripts, 70
    targets, no orphan on either side);
  * every added recipe line is tab-indented, matching the file's convention.

## Findings deliberately not fixed

1. **`symbol_manifest_parity.lldb` - left as is, by design.** It prints coverage and
   quits on the inferior's exit status only. Its own header documents why: the
   fixture's exit status carries the verdict, and the script is meant to run both
   against the all-feature image (8/8 resolve and hit) *and* against a
   codex-excluded image (0/0). Gating on a hard-coded count would make the
   codex-excluded case fail by construction. The invariant its header states
   (`resolved == hit`) could be added later if that is wanted; it was not added
   here because the two-image intent is explicit and I could not execute either
   configuration.
2. **`deepcopy_declared_root.lldb` regex has two dead alternatives.** The regex
   lists `TPipe_TokenBudgetSettings_setLoreBookTokenAccounting` and
   `getLoreBookTokenAccounting`, but the staged image
   `build/native-image/libtpipe-abi.so` does not export either name, so against
   that image only 5 of the 7 alternatives can ever resolve. The fixture
   `test_deepcopy_declared_root.c` calls both entry points directly, so a
   correctly-built fresh image must export them and the count of 7 used in the
   new gate is right for that image. Alternatives were **not** deleted: removing
   an alternative would change an existing assertion. Flagged because it shows the
   staged image is stale relative to the C fixtures, which is also why the
   cross-check below is a cross-check and not a verdict.
3. **47 exit-status-only scripts - left untouched.** They can fail, so they are not
   defects under the assignment's definition, but they are weaker than the
   gated ones. Mass-editing 47 files would trade a large, unreviewable diff (and
   47 unexecutable edits) for coverage, so the weakness is documented here
   instead. If the intent is that every feature script must also notice a missing
   export, that is a follow-up worth doing with a build available.
4. **Fixture-internal weakness, out of scope.** `test_ollama_typical_p.c:30`
   returns 0 when `TPipe_finalize` fails, so that one failure mode cannot reach the
   script's gate. Fixture sources are outside the permitted write scope and were
   not touched. (All six fixtures behind the NO-ASSERTION scripts do otherwise end
   in `return failures == 0 ? 0 : 1;` - i.e. the bare `quit` was discarding a real
   verdict.)
5. **66 of the 67 original scripts are not under version control.** Only
   `test/native/lldb/smoke.lldb` is tracked in HEAD; the rest show as untracked.
   Nothing here depends on that, but it means the harness would not survive a clean
   checkout, and it is why the "before" state could not be recovered from git for
   most of the edited scripts.

## Cross-checks performed

The staged image's dynamic symbol table (`nm -D --defined-only
build/native-image/libtpipe-abi.so`, 11435 symbols, 5669 `TPipe_*`) was matched
against each script's own `--func-regex` with `re.match`. Every script whose
pre-existing assertion hard-codes a location count matched exactly:
`connector_feature_selection` 20, `context_lock_isolated` 5,
`context_memory_selection` 26, `highbit_handle_cycle` 14, `host_entrypoints` 13,
`metadata_bank_memory_group` 30, `trace_server_typed_config` 9. Rows that matched
0 or fewer than claimed (`context_access` 0 vs 28, `contextbank_error_diagnostic`
12 vs 15, and the codex/junction/mcp/pump-station/local-persistence/reflection/
parity/lazy-store scripts) are symbols that live in feature-specific images this
worktree does not have staged, not script defects. In particular
`mcp_client_roles.lldb`'s regex matched none of the staged image's symbols, which
is the stale-image finding again, and is why its new gate is count-free.

## Scripts judged sound (no change)

Coverage-gated and sound (location count plus inferior status), 22 scripts:
`connector_feature_selection.lldb`, `context_access.lldb`, `context_lock_isolated.lldb`, `context_memory_selection.lldb`, `contextbank_error_diagnostic.lldb`, `declared_handle_callback_strict.lldb`, `deepcopy_declared_root.lldb`, `highbit_handle_cycle.lldb`, `host_entrypoints.lldb`, `junction_workflow_json.lldb`, `mcp_client_roles.lldb`, `metadata_bank_memory_group.lldb`, `ollama_public_utilities.lldb`, `ollama_serve_entrypoint.lldb`, `ollama_typical_p.lldb`, `output_buffer_staging.lldb`, `p2p_interface_object_handles.lldb`, `p2p_pipeline_handles.lldb`, `pcp_executor_execute_routes.lldb`, `reflection_prefix.lldb`, `smoke.lldb`, `trace_server_typed_config.lldb`

Exit-status-only, runs-and-can-fail, left unchanged (47 scripts):
`agentcore_clients.lldb`, `agentcore_memory_codec.lldb`, `bedrock_config_bridge.lldb`, `codex_auth_manager.lldb`, `codex_defaults.lldb`, `codex_model_catalog.lldb`, `container_content_routes.lldb`, `content_deepcopy.lldb`, `context_copy_routes.lldb`, `context_persistence_backend.lldb`, `context_remaining_routes.lldb`, `context_remote_routes.lldb`, `distribution_grid_defaults_remaining_routes.lldb`, `distribution_grid_state_remaining_routes.lldb`, `dto_remaining_routes.lldb`, `dto_state_remaining_routes.lldb`, `dynamic_function_callback.lldb`, `generic_openai_access_profile.lldb`, `junction_dto_remaining_routes.lldb`, `junction_remaining_routes.lldb`, `junction_role_prompts.lldb`, `local_context_persistence.lldb`, `manifold_remaining_routes.lldb`, `mcp_json_surface.lldb`, `mcp_remaining_routes.lldb`, `mutex_lock_routes.lldb`, `ollama_endpoints.lldb`, `p2p_distribution_dto_remaining_routes.lldb`, `p2p_hosted_registry_client_tools.lldb`, `p2p_query_remaining_routes.lldb`, `path_object_remaining_routes.lldb`, `pipe_field_strings.lldb`, `pipe_remaining_routes.lldb`, `pipeline_remaining_routes.lldb`, `policy_registry_remaining_routes.lldb`, `pump_station_remaining_routes.lldb`, `pump_station_session.lldb`, `stdio_buffer_routes.lldb`, `stdio_session_routes.lldb`, `symbol_manifest_parity.lldb`, `throwable_callback.lldb`, `trace_provider_configs.lldb`, `trace_registry_store_lazy.lldb`, `trace_sink_callback.lldb`, `trace_store_file_backed_route.lldb`, `util_http_routes.lldb`, `util_type_reflection_routes.lldb`

`symbol_manifest_parity.lldb` is the one deliberate exception explained in finding 1.
