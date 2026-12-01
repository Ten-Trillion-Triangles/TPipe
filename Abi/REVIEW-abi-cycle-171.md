# Cycle 171 — JunctionMemoryPolicy summarizer Lambda FFI

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-170)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point

---

## Goal

Close the deferred `summarizer` field on
`com.TTT.Pipeline.JunctionMemoryPolicy`. The summarizer is a
function-typed `((String) -> String)?` lambda that summarizes
input text.

`cycle 170` exposed 11 of 12 JunctionMemoryPolicy fields. The
`@Transient var summarizer` field was deferred because it
requires Lambda FFI, not a simple JSON round-trip. This cycle
adds the Lambda FFI setter using the existing
`STRING_STRING_CALLBACK` (kind 11).

## Implementation

### Kotlin bridge (NativeBridge.kt)

One new bridge function added to the cycle-170 section:

- `junctionMemoryPolicySetSummarizerCallback` — binds a token to
  the `summarizer` field on a JunctionMemoryPolicy.

The wrapper lambda:
- Receives the input string
- Calls `fireStringString(token, input)` which dispatches to the
  C function
- Returns the C function's result (or the input unchanged if the
  callback returns null)

`token = 0` clears the field (sets to null).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

One new static method:

- `TPipe_JunctionMemoryPolicy_setSummarizerCallback`

### C header (graalvm_abi.h)

One new declaration.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.JunctionMemoryPolicy` already has
  `allDeclaredFields: true` from cycle 156.

### C test (test_tpipe_abi.c)

`test_junction_memory_policy_summarizer_cycle171_lifecycle`
exercises the new function in 3 phases:

1. **token = 0** — clears the field (idempotent on default).
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.
3. **Register + bind + release** — register a
   `STRING_STRING` callback (kind 11), bind via
   `setSummarizerCallback`, then release.

The C callback is a static no-op function that returns null
(which causes the JVM side to use the input as-is).

## Design decisions

1. **Reused existing `STRING_STRING_CALLBACK` (kind 11).** This
   is the same CallbackKind used by cycle 163's
   `principalResolver` and cycle 147's `DistributionGridMemoryPolicy
   _summarizer`. The C signature
   `const char* fn(uint64_t, const char*, size_t)` matches the
   Kotlin type `(String) -> String?` exactly. No new CallbackKind
   needed.

2. **Wrapper returns the input unchanged if the callback returns
   null.** This provides a graceful fallback — the summarizer can
   choose to return null to indicate "no summarization needed" and
   the JVM side will use the input as-is.

## Build verification

Same OOM situation as cycles 157-170. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **More Manifold private fields** — agentPipeNames,
  truncationMethod, managerTokenBudget, managerContextWindowOverride
- **P2PAgentListing.factory** — `(suspend () -> P2PInterface)?`
- **KillSwitch interface lambdas**
- **MCP + Debug package audit**

## Commit

The cycle 171 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new bridge
  function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_memory_policy_summarizer_cycle171_lifecycle`)
- `Abi/REVIEW-abi-cycle-171.md` — this document
