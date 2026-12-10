# Subscription Override Design

Target: SingBox_YJ, sing-box 1.15.0-alpha.17

## Product decision

- Built-in override (A) is enabled by default.
- Custom override (B) is opt-in per profile.
- A and B are mutually exclusive for a single update; never execute both.
- The original downloaded subscription is retained separately from the effective generated configuration.
- A failed parse, script execution, or libbox validation must leave the last known-good effective configuration untouched.
- After a successful replacement of the selected profile, request a service reload using the existing Libbox command client.

## Update pipeline

1. Fetch remote subscription bytes.
2. Preserve the raw source snapshot.
3. Normalize/parse the source into a structured representation.
4. Select exactly one override mode.
5. Apply the built-in 星 v7 template or the user's custom script.
6. Validate the final JSON with `Libbox.checkConfig` (the bundled libbox version must match the app's target core).
7. Atomically write the effective config (temporary file + rename).
8. Update profile metadata and reload the service if the selected profile changed.

## Mode model

```kotlin
enum class SubscriptionOverrideMode {
    BUILT_IN,
    CUSTOM,
}
```

The default must be `BUILT_IN`. Custom mode must not silently fall back to built-in mode after a script error: report the error and preserve the previous valid configuration. The user can explicitly switch back to built-in mode.

## Custom script contract

Do not execute arbitrary scripts inside the app process without an isolated runtime and explicit resource limits. The implementation must define:
- Runtime and supported language/version.
- Input/output contract (raw subscription, parsed nodes, final sing-box JSON).
- Execution timeout and memory/output limits.
- No filesystem, network, reflection, or Android API access by default.
- A script API version so future app updates can migrate scripts safely.
- Import/export and per-profile script storage.

The script must return a complete candidate configuration or a typed transformation result. The app validates the result with libbox before replacing the active configuration.

## Built-in 星 v7 contract

The actual v7 template asset must be checked into the repository and versioned. It must target sing-box 1.15.0-alpha.17 and preserve the approved DNS, TUN, route, rule-set, selector, and URLTest structure. Node and group tags must be validated for uniqueness and reference integrity. Do not synthesize or silently omit template rule sets when the source asset is unavailable.

## Rollout

1. Add mode/settings model and profile-level UI.
2. Add a versioned, tested built-in template transformer.
3. Add isolated custom script runtime and editor/import/export.
4. Integrate the pipeline into manual and scheduled remote-profile updates.
5. Add unit tests for idempotence, duplicate tags, missing group references, script failures, rollback, and selected-profile reload.
6. Build all supported Android flavors and verify with sing-box 1.15.0-alpha.17.

## Current repository observations

The existing remote update paths fetch content, call `Libbox.checkConfig`, and write directly to the profile path. Both scheduled and manual update paths must be routed through one shared pipeline to avoid inconsistent behavior. The current repository does not yet contain the approved 星 v7 template asset or a sandboxed custom-script runtime; those are prerequisites for enabling the corresponding transformations safely.
