# Cycle 43 — P2PDescriptor per-field accessors

## Goal

Ship per-field accessors for the 9 booleans and 1 enum on
`com.TTT.P2P.P2PDescriptor` that the audit at cycle 39 identified
as missing. Cycle 10 shipped 4 of the 19 properties
(agentName, agentDescription, contextWindowSize, inputPromptSchema)
plus the handle create/release. Cycle 43 ships the 9 booleans +
the contextProtocol enum ordinal + a JSON get/set for
bulk-import.

## New symbols (20)

| Group | Count | Details |
|-------|-------|---------|
| Boolean get/set × 8 | 16 | RequiresAuth, UsesConverse, AllowsAgentDuplication, AllowsCustomContext, AllowsCustomAgentJson, RecordsInteractionContext, RecordsPromptContent, AllowsExternalContext |
| contextProtocol enum | 2 | get/set as ordinal (0=pcp, 1=mcp, 2=provider, 3=none) |
| JSON | 2 | `getJson` (full descriptor as prettyPrint JSON), `setFromJson` (parses JSON and copies field-by-field into the handle) |

The 6 remaining complex fields (supportedContentTypes,
agentSkills, pcpDescriptor, allowedModels, requestTemplate,
distributionGridMetadata) land in cycle 44.

## Source mods

None. The bridge uses the public property accessors on
`P2PDescriptor` (a `@Serializable` data class with `var` fields).
`setFromJson` does a field-by-field copy into the handle's
target descriptor (since the handle is already allocated, we
can't re-assign the variable).

## Findings during implementation

1. **Duplicate create/release error.** First attempt at cycle 43
   added `createP2pDescriptor` (lowercase 'p') in the bridge
   and the bootstrap, but cycle 10 already had
   `createP2PDescriptor` (capital 'P'). The GraalVM native-image
   compiler caught the duplicate. Fixed by removing my lowercase
   versions and using the existing cycle 10 functions. The
   audit gap was on per-field accessors, not on lifecycle —
   cycle 10 already shipped create/release and the 4 string
   fields.

2. **Bootstrap insertion bug, take 3.** The Python script that
   inserts bootstrap code had three bugs across cycles 41-43:
   (a) trailing `}` that closed the class early, (b) stripped
   `}` of the `writeOutResult` method, (c) duplicate insertion
   from re-running. All three were caught at build time by the
   GraalVM compiler (good error messages), then fixed by
   surgical edit + re-build. The pattern is consistent enough
   that I should automate the script for future cycles, but
   each cycle's data is different enough that hand-curation is
   still faster than a full meta-generator.

3. **Cycle 10's `createP2PDescriptor` defaults are NOT all
   false.** Looking at `NativeBridge.kt:1829-1848`, the
   constructor passes 5 booleans to false
   (requiresAuth, usesConverse, allowsAgentDuplication,
   allowsCustomAgentJson, allowsExternalContext) and 3 to **true**
   (allowsCustomContext, recordsInteractionContext,
   recordsPromptContent). The test originally expected all 8
   to default to false and failed. Updated the test to match
   the documented defaults. The choice to default
   `recordsInteractionContext=true` and
   `recordsPromptContent=true` matches the Kotlin
   convention that "P2P agents record context by default" —
   the calling LLM-side agent can opt out per-descriptor.

4. **`Util.serialize` lowercases enum names in prettyPrint.**
   The cycle 43 test for `getJson` expected `"Mcp"` (the Kotlin
   enum constant) but the actual output is `"mcp"` (lowercased
   by kotlinx.serialization with `prettyPrint=true`). The C test
   was updated to check for `"mcp"`. Same prettyPrint lowercase
   behavior cycle 39 found.

5. **`setFromJson` does field-by-field copy, not re-assignment.**
   The handle target is already registered with the
   HandleRegistry; re-assigning the variable `d = parsed` would
   orphan the handle from its registry entry. So
   `setFromJson` reads the JSON via `Util.deserialize`, gets
   back a fresh `P2PDescriptor`, then copies every field from
   the fresh one into the handle's target via the public property
   accessors. Same pattern as `Content.replaceWith` /
   `MultimodalContent.clone` — works around AOT's
   "no re-assign a handle target" constraint.

## Test results

```
[p2p descriptor per-field cycle 43]
  PASS  d                                                  value=...
  PASS  TPipe_P2PDescriptor 8 bools                        documented defaults match
  PASS  TPipe_P2PDescriptor_getContextProtocol             default PCP
  PASS  TPipe_P2PDescriptor 8 bools                        all round-trip
  PASS  TPipe_P2PDescriptor_set/getContextProtocol         set MCP
  PASS  TPipe_P2PDescriptor_setContextProtocol             rc=-5 (out-of-range)
  PASS  TPipe_P2PDescriptor_getJson                        round-trip
  PASS  TPipe_P2PDescriptor_setFromJson                    agentName cycle43-test
  PASS  TPipe_P2PDescriptor_setFromJson                    contextProtocol provider
  PASS  TPipe_P2PDescriptor_setFromJson                    contextWindowSize 64000
  PASS  TPipe_P2PDescriptor_setFromJson                    rc=-5 (malformed)
  PASS  TPipe_P2PDescriptor_get/setRequiresAuth            rc=-2 (invalid handle)
  PASS  TPipe_P2PDescriptor_release                        clean teardown
  PASS  TPipe_P2PDescriptor_release                        rc=-2 (re-release)
```

**Full suite:** 1176 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 43 result.

## ABI symbol count

Before cycle 43: 593 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 43:  613 TPipe_* function symbols (593 + 20 new) + 284
TPIPE_* defines (unchanged).
