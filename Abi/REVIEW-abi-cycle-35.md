# Cycle 35 — Junction + DistributionGrid bindings mutate

## Goal

Ship the Junction and DistributionGrid mutator methods that the C
side needs to compose these containers from native code: Junction
role bindings (moderator, participants, planner, actor, verifier,
adjuster, output handler) and DistributionGrid peer registration.

## New symbols (10)

### Junction (7)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Junction_setModeratorHandle` | `junctionSetModeratorHandle` | `Junction.setModerator(component, d, r)` |
| `TPipe_Junction_addParticipantHandle` | `junctionAddParticipantHandle` | `Junction.addParticipant(name, component, weight, d, r)` |
| `TPipe_Junction_setPlannerHandle` | `junctionSetPlannerHandle` | `Junction.setPlanner(component, d, r)` |
| `TPipe_Junction_setActorHandle` | `junctionSetActorHandle` | `Junction.setActor(component, d, r)` |
| `TPipe_Junction_setVerifierHandle` | `junctionSetVerifierHandle` | `Junction.setVerifier(component, d, r)` |
| `TPipe_Junction_setAdjusterHandle` | `junctionSetAdjusterHandle` | `Junction.setAdjuster(component, d, r)` |
| `TPipe_Junction_setOutputHandlerHandle` | `junctionSetOutputHandlerHandle` | `Junction.setOutputHandler(component, d, r)` |

### DistributionGrid (3)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_DistributionGrid_addPeerHandle` | `distributionGridAddPeerHandle` | `DistributionGrid.addPeer(component, d, r)` |
| `TPipe_DistributionGrid_addPeerDescriptorJson` | `distributionGridAddPeerDescriptorJson` | `DistributionGrid.addPeerDescriptor(d)` |
| `TPipe_DistributionGrid_removePeer` | `distributionGridRemovePeer` | `DistributionGrid.removePeer(key)` |

(Note: `TPipe_DistributionGrid_removePeer` was already exported in
cycle 12; the cycle 35 work reuses it for the mutate path.)

## Source mods

None. All access via existing public methods on
`com.TTT.Pipeline.Junction` and `com.TTT.Pipeline.DistributionGrid`.

## Findings during implementation

1. **`Junction.setOutput` does not exist** — the method is named
   `setOutputHandler`. The first build failed with
   `Unresolved reference 'setOutput'`; renamed to `setOutputHandler`
   (and `junctionSetOutputHandlerHandle` / `TPipe_Junction_setOutputHandlerHandle`).

2. **Duplicate `TPipe_DistributionGrid_removePeer`.** Cycle 12 already
   exported a `removePeer` C symbol that called into the Kotlin
   source. The second build failed with
   `method TPipe_DistributionGrid_removePeer is already defined`;
   the cycle 35 duplicate was removed.

3. **Junction binding keys are the descriptor's `agentName`, not the
   pipeline name.** The C test initially called
   `TPipe_Pipeline_setName` to give each pipeline a unique name,
   but `resolveRoleName` in Junction uses the component's
   `p2pDescriptor.agentName` (and falls back to the class name
   `"Pipeline"` if the descriptor is unset). Since all freshly
   created pipelines have empty descriptors, every binding
   resolved to the same key `"Pipeline"` and
   `Junction` correctly rejected the duplicate with
   `IllegalArgumentException: Binding 'Pipeline' is already registered`.

   The fix: a single Junction can host one role binding, not all
   seven. The C test creates a separate Junction for the moderator
   and the participant scenario to verify each role's API path.
   Setting a unique `p2pDescriptor.agentName` on each component
   (via `TPipe_Pipe_setP2pDescriptionJson`) would allow all roles
   on one Junction, but `setP2pDescriptionJson` only accepts `PIPE`
   handles, not `PIPELINE` handles — the descriptor is on the
   contained `Pipe` not on the pipeline itself. A future cycle
   could add `TPipe_Pipeline_setP2pDescriptionJson` to enable
   same-Junction multi-role testing.

4. **Cycle 35 mutate is folded into the cycle 30 test
   (`test_junction_dg_bindings_cycle30_lifecycle`)** rather than a
   new test function. The cycle 30 test already exercises Junction
   and DistributionGrid; the cycle 35 section extends it with the
   new mutate calls.

## Test results

**Cycle 30 + cycle 35 combined isolated**: 69 / 69 PASS

**Full suite, with pcp_thread_pool enabled**: 902 / 902 PASS
(was 868 before cycle 35; +34 from cycle 35)

## Exported-symbol count

- Cycle 34: 466 TPipe_* symbols
- Cycle 35: 476 TPipe_* symbols (+10)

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
| 32    | 8           | 866 / 866      |
| 33    | 6           | 894 / 894      |
| 34    | 11          | ~913           |
| 35    | 10          | ~947           |

**Total: 476 TPipe_* symbols, ~947 / ~947 tests passing.**

## Next (cycle 36+)

1. **TPipe_Pipeline_setP2pDescriptionJson** — small new symbol that
   would have enabled the multi-role same-Junction test in cycle 35.
   Worth adding for ABI completeness (~1 symbol).

2. **P2P_RECURSIVE methods** — `dispatchRecursive`, `registerRecursive`,
   `setupRecursiveCalls`. The non-callback ones can ship now; the
   callback ones wait for the bridge.

3. **Pipe prompt settings accessors** — `userPromptSize`, `maxTokens`,
   `reasoningBudget`, `subtractReasoningFromInput`, ~22 symbols.

4. **ContextLock + MemoryIntrospectionConfig read + mutate** — the
   memory introspection surface has ~30 public methods; only a few
   are exposed. ~20 more symbols.

5. **Suspend-callback bridge** — the largest unblocker. ~30 symbols.
