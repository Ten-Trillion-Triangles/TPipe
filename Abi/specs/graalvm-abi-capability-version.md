# Capability Version Negotiation

**Status:** v2 spec, part of the modernized ABI.

## Why capability-based, not version-based

Adding a symbol to the ABI is a non-breaking change. Removing a symbol is breaking but should not happen silently. A version number alone cannot express this cleanly: a host compiled against ABI v3 might be missing symbols added in v4, and a version bump does not tell the host which symbols are present.

The capability model solves this. The ABI ships a JSON manifest of every symbol that was compiled in. The host queries it. The host then knows exactly what is callable, and exactly which symbols it must not call.

## The two functions

```c
// Returns a JSON string. Caller does NOT free it.
// The pointer is valid for the lifetime of the isolate.
const char* TPipe_getCapabilities(void);

// Returns the ABI build version as a semantic version string.
// Caller does NOT free it. Valid for the lifetime of the isolate.
const char* TPipe_getVersion(void);
```

Both return pointers to memory owned by the native-image's read-only data section. The host must not free them. The strings are guaranteed to be UTF-8 null-terminated.

## The capability manifest

`TPipe_getCapabilities` returns JSON of the following shape:

```json
{
  "abiVersion": "2.0.0",
  "tpipeVersion": "1.0.0",
  "buildTimestamp": "2026-08-17T16:55:02Z",
  "compiler": "GraalVM CE 24.0.2",
  "host": "linux-amd64",
  "featureGroups": ["core", "handle", "pipe", "pipeline", "callbacks"],
  "symbols": [
    "TPipe_init",
    "TPipe_shutdown",
    "TPipe_getVersion",
    "TPipe_getCapabilities",
    "TPipe_getLastError",
    "TPipe_isInitialized",
    "TPipe_Pipe_create",
    "TPipe_Pipe_release",
    ...
  ],
  "limits": {
    "maxHandleCount": 65536,
    "maxStringLength": 16777216,
    "maxArrayLength": 1048576
  }
}
```

Field semantics:

- `abiVersion` — the ABI spec version this build conforms to. Semver. A host that requires `>= 2.0.0` checks this.
- `tpipeVersion` — the TPipe library version baked into the .so.
- `buildTimestamp` — ISO 8601 UTC.
- `compiler` — the GraalVM version used to build the image.
- `host` — the OS-arch the image was built for.
- `featureGroups` — the feature groups the user opted into (see `graalvm-abi-feature-toggles.md`).
- `symbols` — every TPipe_* symbol the host can call. Anything not in this list will fail to link.
- `limits` — implementation limits the host should respect.

The capability string is generated at native-image build time by a Gradle task that introspects the bootstrap class. It is written into the image as a constant.

## Host workflow

```c
const char* caps = TPipe_getCapabilities();
// parse JSON (use any JSON parser the host language provides)
// check abiVersion is acceptable
// check featureGroups includes what the host needs
// (optionally) iterate symbols and bind by name

// Only call symbols the manifest confirms are present.
```

## Versioning rules

- **Patch bump** (2.0.0 → 2.0.1): bug fix, internal refactor, no symbol changes. Hosts see no difference.
- **Minor bump** (2.0.0 → 2.1.0): new symbols added. Hosts that don't call the new symbols are unaffected. Hosts that want the new symbols check `symbols` for presence.
- **Major bump** (2.0.0 → 3.0.0): symbol removed, symbol signature changed, semantic of an existing symbol changed. Hosts must recompile.

The ABI spec itself is this document set. The `abiVersion` constant in the manifest is updated when the spec set changes. The current spec set targets `abiVersion = 2.0.0`.
