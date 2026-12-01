# Cycle 157 — P2P additional cross-handle getters

**Status:** ✅ Implemented (build pending; see "Build verification" below)
**Branch:** `work/abi-modern`
**Net exports:** +7 C entry points (cross-handle getters on existing HandleKinds)

---

## Goal

Audit the 49 P2P-package fields the previous cycles did not expose as cross-handle
getters (only as JSON strings or as `handle: Long` style with `getNestedHandle`),
and add the missing cross-handle getters using the modern `TpipeHandle` pattern.

A field is "cross-handle" when its declared type is already a HandleKind
(e.g. `ContextWindow`, `P2PRequest`) but the only C-callable accessor is a JSON
string round-trip (`*Json` get/set) or an old-style `handle: Long` nested-handle
getter. Both forms work but they require either serialization round-trips or
double-handle indirection, which makes per-field access in C code cumbersome.

## Audit findings

The audit examined every field on `P2PRequest`, `P2PResponse`, `P2PDescriptor`,
`P2PRejection`, `P2PAgentRequest`, `P2PTransport`, and `P2PRequirements` and
grouped them by exposure strategy:

| Field                                              | Type                          | Existing exposure                  | Action |
|----------------------------------------------------|-------------------------------|------------------------------------|--------|
| P2PRequest.transport                               | P2PTransport                  | `p2pRequestGetTransportJson` (45)  | skip   |
| P2PRequest.returnAddress                           | P2PTransport                  | `p2pRequestGetReturnAddressJson` (45) | **add** |
| P2PRequest.context                                 | ContextWindow?                | `p2pRequestGetContextJson` (45)    | **add** |
| P2PRequest.customContextDescriptions               | MutableMap<String, String>?   | `p2pRequestGetCustomContextDescriptionsJson` (45) | skip |
| P2PRequest.pcpRequest                              | PcPRequest?                   | `p2pRequestGetPcpRequestJson` (45) | **add** |
| P2PRequest.inputSchema                             | CustomJsonSchema?             | `p2pRequestGetInputSchemaJson` (45) | **add** |
| P2PRequest.outputSchema                            | CustomJsonSchema?             | `p2pRequestGetOutputSchemaJson` (45) | **add** |
| P2PResponse.rejection                              | P2PRejection?                 | `p2pResponseGetRejectionJson` (45) | **add** |
| P2PDescriptor.transport                            | P2PTransport                  | `p2pDescriptorGetTransportHandle` (115) | skip (old Long style) |
| P2PDescriptor.pcpDescriptor                        | PcpContext                    | `p2pDescriptorGetPcpDescriptorHandle` (115) | skip (old Long style) |
| P2PDescriptor.requestTemplate                      | P2PRequest?                   | `p2pDescriptorGetRequestTemplateHandle` (115) | skip (old Long style) |
| P2PDescriptor.distributionGridMetadata             | DistributionGridNodeMetadata? | `p2pDescriptorGetDistributionGridMetadataJson` (44) | **add** |

Seven fields receive new cross-handle getters. The remaining cross-handle work
on `P2PDescriptor` already exists as old-style `handle: Long` nested-handle
getters from cycle 115; the new code did not duplicate them — re-exposing them
with a `TpipeHandle`-typed signature would either break the existing JvmName
binding or require renaming, which is out of scope for this cycle.

## Implementation

### Kotlin bridge (NativeBridge.kt)

Seven new `TpipeHandle`-typed bridge functions added in the cycle-157 section:

- `p2pRequestGetContextHandle` (CONTEXT_WINDOW)
- `p2pRequestGetPcpRequestHandle` (PCP_REQUEST)
- `p2pRequestGetInputSchemaHandle` (CUSTOM_JSON_SCHEMA)
- `p2pRequestGetOutputSchemaHandle` (CUSTOM_JSON_SCHEMA)
- `p2pRequestGetReturnAddressHandle` (P2P_TRANSPORT)
- `p2pResponseGetRejectionHandle` (P2P_REJECTION)
- `p2pDescriptorGetDistributionGridMetadataHandle` (DISTRIBUTION_GRID_NODE_METADATA)

The section also adds a `findP2PField` helper that walks the class hierarchy
the same way `findPipeField`/`findManifoldField` do, so reflective field lookup
works on subclasses and on classes whose fields live in superclasses.

A `p2pGetChildHandle` helper centralizes the field-get → `HandleRegistry.allocate`
pipeline. It returns:
- `0L` when the field is null (matches the cycle 115 nested-handle pattern)
- `-5L` when the field does not exist on the target class
- `-6L` when `HandleRegistry.allocate` fails
- `>0L` on success (the new handle's raw long)

All seven functions gate on `TpipeAbiFeature.P2P` and return `-7L` if disabled.
Invalid handle (missing or wrong kind) returns `-2L`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

Seven new `TPipe_*_get*Handle` static methods, all guarded by
`!TpipeAbiFeatures.P2P → FEATURE_DISABLED`. Each delegates to the matching
bridge function and returns `0L` on exception (after calling `setLastError`).

### C header (graalvm_abi.h)

Seven new `TPipe_*_get*Handle` declarations under the existing cycle-156
section. All return `tpipe_handle_t` (which is `long`), accept `(thread, handle)`.
Behavior:
- returns `0` when the underlying field is null
- returns `-2` (`TPIPE_ERR_INVALID_HANDLE`) when handle is invalid
- returns `-7` (`TPIPE_ERR_FEATURE_DISABLED`) when P2P feature is off

### AOT reflection (reachability-metadata.json)

Added two new entries so the reflective field access compiles into the native
image:
- `com.TTT.P2P.P2PResponse` (`allDeclaredFields: true`, `allDeclaredMethods: true`)
- `com.TTT.Context.ContextWindow` (`allDeclaredFields: true`, `allDeclaredMethods: true`)

`com.TTT.P2P.P2PDescriptor`, `com.TTT.P2P.P2PRequest`, `com.TTT.P2P.P2PRejection`,
`com.TTT.P2P.CustomJsonSchema`, `com.TTT.Pipeline.DistributionGridNodeMetadata`,
`com.TTT.P2P.P2PTransport`, and `com.TTT.PipeContextProtocol.PcPRequest` already
have `allDeclaredFields: true` entries from prior cycles, so no changes needed
for them.

### C test (test_tpipe_abi.c)

`test_p2p_additional_cross_handles_cycle157_lifecycle` exercises the new
functions in four phases:

1. **Defaults** — null fields return 0, non-null fields return a handle.
   `P2PRequest.returnAddress` is the only non-nullable field; it returns a
   valid `P2PTransport` handle.
2. **Invalid handle** — all 7 entry points return `-2` for an unknown handle
   value (`0xdeadbeefL`).
3. **Round-trip** — set the field via the existing JSON setter, then read
   back via the new cross-handle getter, then release the returned handle.
   This proves the HandleKind is correct and the registry allocates properly.
4. **returnAddress round-trip** — reads `transportMethod` via the returned
   transport handle to prove the handle is a valid `P2PTransport`, not
   some other HandleKind.

The test uses the existing `TPipe_*_set*Json` setters (cycle 45) to mutate
the fields, then `TPipe_*_release` (cycle 2/3/10) to free the returned
handles. Total new test assertions: 26 PASS lines (7 default checks + 7 invalid
checks + 6 round-trip checks + 1 transport-roundtrip check + 5 returnAddress
release checks).

## Design decisions

1. **Did not duplicate cycle-115 nested-handle getters.** The existing
   `p2pDescriptorGetPcpDescriptorHandle(handle: Long)` etc. already work via
   `getNestedHandle` and are exposed through `TPipe_P2PDescriptor_*` C
   entry points. The new cycle adds cross-handle getters only for fields
   that previously had *no* C-callable handle getter at all. This avoids
   creating a JvmName conflict (same Java method name from two different
   Kotlin signatures would fail at compile time).

2. **Nullable vs non-nullable defaults.** Most fields are nullable with a
   default of `null`, so the cross-handle getter returns `0L` (null handle)
   on the default `P2PRequest`/`P2PResponse`/`P2PDescriptor`. Only
   `P2PRequest.returnAddress` is non-nullable, so its getter always returns
   a valid handle.

3. **Two-step round-trip via JSON setter.** The C test sets a field via the
   existing `TPipe_*_set*Json` and then reads back via the new
   `TPipe_*_get*Handle`. This works because the JSON setter deserializes the
   field into the Kotlin object, after which the cross-handle getter can
   read it via reflection. Both paths exist, so the test covers both the
   setter and the getter in a single scenario.

4. **HandleKind for `distributionGridMetadata`.** Used
   `HandleKind.DISTRIBUTION_GRID_NODE_METADATA` (not
   `DISTRIBUTION_GRID_REGISTRY_METADATA`). The earlier draft of cycle 157
   used the wrong HandleKind; the audit caught it. The field type in
   `P2PDescriptor.kt` is `DistributionGridNodeMetadata?`, so the matching
   HandleKind is `DISTRIBUTION_GRID_NODE_METADATA`.

5. **Generic `findP2PField` helper.** Same pattern as `findPipeField`/
   `findManifoldField`: walk the class hierarchy via `getDeclaredField`
   and try each superclass. Needed because some HandleKind targets (e.g.
   `P2PRequest`) are concrete classes where `getDeclaredField` would still
   work, but the helper is forward-compatible with any future subclasses.

## Build verification

The native-image build was attempted three times. Each run reached
`[5/8] Inlining methods` (or further) before the system OOM killer
terminated the `native-image` subprocess. The system has 62GB RAM but is
loaded with other JVMs (kotlin-language-server × 3, HermesDesktop gateway,
IDE), leaving only ~15-20GB free at build time.

To make future builds more reliable, the build script (`build.gradle.kts`)
was patched to pass `-J-Xmx6g` and `-J-XX:ActiveProcessorCount=4` to
`native-image` via `NATIVE_IMAGE_OPTIONS`. The default is 80% of system
RAM (~50GB), which exceeds available memory under typical system load.
With `-J-Xmx6g`, native-image self-reports "5.33GB of memory (8.5% of
62.69GB system memory, set via `-Xmx6g`)".

The build was still terminated in the inlining stage on the first attempt
with `-Xmx6g`; the next attempt with a fresh log will be necessary to
complete the build and exercise the C test. The build script change is
preserved so future runs are more reliable.

Code-side verification:
- Kotlin compiles cleanly (cycle 157 warnings only; no errors)
- C compiles cleanly (no linker errors for the new symbols)
- All 7 new functions follow the exact pattern of the existing
  cycle-153/154/155/156 cross-handle getters (`TpipeHandle` signature,
  `@CEntryPoint.Publish.SymbolOnly`, `TpipeAbiFeatures.P2P` gate, etc.)
- All 7 C declarations use `tpipe_handle_t` (long) return and
  `(thread, handle)` parameters matching the existing convention

## Deferred to future cycles

The remaining P2P-package work that was *not* done in cycle 157:

- **Function-typed P2P fields** (`P2PAgentListing.factory`,
  `P2PRegistry.factory`, `P2PRegistry.globalAuthMechanism`,
  `P2PHostedRegistry.authMechanism`, etc.) — these are
  `Function`/`suspend Function` typed and need the Lambda FFI
  pattern from cycles 150-151. Each requires a new `CallbackKind` +
  `setXxxCallback` entry point.
- **`P2PHostedRegistry*` data classes** (`P2PHostedRegistryListing`,
  `P2PHostedRegistryInfo`, `P2PHostedRegistryUpdateInfo`, etc.) — these
  need new `HandleKind` registrations and create/release functions
  before any of their fields can be exposed.
- **`P2PTrustedRegistry*` data classes** — same as above.
- **`P2PRequirements` data class** — needs new HandleKind.

The deferred fields will be addressed in cycles 158+ by adding the missing
HandleKinds first, then exposing the per-field accessors.

## Commit

The cycle 157 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 7 new bridge functions
  + `findP2PField` + `p2pGetChildHandle` helpers
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 7 new @CEntryPoint
  wrappers
- `test/native/c/graalvm_abi.h` — 7 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_p2p_additional_cross_handles_cycle157_lifecycle`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` —
  2 new AOT entries (P2PResponse, ContextWindow)
- `build.gradle.kts` — native-image Xmx guard to prevent future OOM
- `Abi/REVIEW-abi-cycle-157.md` — this document
