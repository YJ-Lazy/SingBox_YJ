# Subscription Override Design

Target: SingBox_YJ, sing-box 1.15.0-alpha.17

## Product decision

Each remote profile has an independent override mode with three choices:

| Mode | Behavior | Default |
| --- | --- | --- |
| Keep original | Use the subscription exactly as returned by the provider. Do not run a rewrite script or normalize/re-serialize the content. | Yes |
| Built-in script A | Run the bundled 星 v7 transformation script. | No |
| Custom script B | Run the script selected/imported/written by the user. | No |

The default is **Keep original / override disabled**. A is a planned built-in script and must never run automatically on a newly imported profile. B is optional and user-selected. A and B are mutually exclusive; there is no chained A-then-B execution unless a future product decision explicitly adds that behavior.

## Required behavior

- Override mode is stored per remote profile, not as a global default that unexpectedly changes every subscription.
- New and existing profiles default to Keep original. Existing subscriptions must not be silently rewritten after upgrading the app.
- In Keep original mode, pass through the provider response unchanged. Do not parse and serialize it merely for formatting, and do not inject 星 v7 rules, DNS, route, groups, or other template content.
- In A mode, run only the bundled 星 v7 script.
- In B mode, run only the selected custom script.
- Preserve the exact latest raw provider response separately from the effective configuration. This is required so switching from A/B back to Keep original restores the provider's unmodified content rather than leaving the previously rewritten file active.
- A failed fetch, parse, script execution, or libbox validation must not replace either the last known-good effective configuration or the last valid raw snapshot.
- Apply changes transactionally: write temporary files, validate the candidate, then atomically replace the relevant files and update metadata.
- After a successful update of the selected profile, request a service reload through the existing Libbox command client. Do not reload after a failed update.

## Update pipeline

1. Fetch the provider response.
2. Save it as a candidate raw snapshot; do not mutate it.
3. Resolve the profile's override mode:
   - Keep original: candidate effective config is the exact raw response.
   - Built-in A: pass the raw response to the bundled 星 v7 script.
   - Custom B: pass the raw response to the user's selected custom script.
4. Validate the candidate effective configuration with the bundled Libbox.checkConfig implementation compatible with sing-box 1.15.0-alpha.17.
5. Only after validation succeeds, atomically commit the raw snapshot and effective configuration, then update timestamps/metadata.
6. Reload the running service only if the selected profile's effective configuration changed.

Manual refresh and scheduled auto-update must use this same pipeline. Do not maintain separate transformation logic in the two update paths.

## Mode model

    enum class SubscriptionOverrideMode {
        NONE,       // Default: preserve provider response
        BUILT_IN,   // Bundled 星 v7 script A
        CUSTOM,     // User-selected script B
    }

For existing database rows, a missing/unset mode must resolve to NONE. Database migration must not opt users into rewriting.

## Custom script contract

Do not execute arbitrary scripts inside the Android app process without an isolated runtime and explicit resource limits. The implementation must define:
- Runtime and supported language/version.
- Input/output contract (raw provider response and complete candidate sing-box JSON, or a typed transformation result).
- Execution timeout and memory/output limits.
- No filesystem, network, reflection, or Android API access by default.
- A script API version so future app updates can migrate scripts safely.
- Per-profile script selection plus script import/export and editing.

A script failure must be visible to the user. Do not silently fall back to A or NONE, because that would conceal a broken custom script and change the user's chosen behavior. Preserve the previous valid effective configuration until the user changes the mode or fixes the script.

## Built-in 星 v7 script A contract

The approved 星 v7 template/script asset must be checked into the repository and versioned. It must target sing-box 1.15.0-alpha.17 and preserve the approved DNS, TUN, route, rule-set, selector, and URLTest structure. Node and group tags must be unique and all references must resolve. Do not synthesize or silently omit template rule sets when the approved source asset is unavailable.

## User interface

The current development branch adds a dedicated Subscription scripts page from each remote profile editor. It follows the existing Material 3 layout, card, list, and navigation patterns rather than replacing the app's existing UI. The page provides the three mode choices, a custom source editor, import/export actions, save feedback, and an execution-status panel.

The mode preference and custom script file path are persisted per profile. Existing serialized profile data remains backward-compatible and resolves to NONE when it does not contain the new fields.

The UI is groundwork only: script execution is not connected yet. Selecting A or B currently stores the preference and custom source but does not rewrite subscription updates; updates continue to use provider content unchanged until the execution pipeline is implemented and tested.

In each remote profile's settings, provide a clear override selector:
- 保留原订阅（默认）
- 内置脚本 A（星 v7）
- 自定义脚本 B

When CUSTOM is selected, show the custom script selector/editor and import/export actions. When NONE is selected, hide or disable script controls. Clearly show the active mode on the profile details screen so users can tell whether a subscription is being rewritten.

## Rollout

1. Add per-profile mode storage with migration/default = NONE.
2. Add profile-level UI for NONE/A/B.
3. Add and test the versioned 星 v7 built-in transformer.
4. Add isolated custom script runtime and editor/import/export.
5. Route manual and scheduled remote-profile updates through one transactional pipeline.
6. Add tests for pass-through byte preservation, no automatic rewrite on import/upgrade, mode switching back to raw, idempotence, duplicate tags, missing group references, script failures, rollback, and selected-profile reload.
7. Build supported Android flavors and verify with sing-box 1.15.0-alpha.17.

## Current repository observations

The existing remote update paths fetch content, call Libbox.checkConfig, and write directly to the profile path. Both scheduled and manual update paths must be routed through one shared pipeline. The current repository does not yet contain the approved 星 v7 script asset or a sandboxed custom-script runtime; these are prerequisites for enabling A and B safely. The current profile model also needs a persisted per-profile override mode and a raw-source snapshot path.

## Implementation checkpoint

The dev branch now includes a bounded JSON Merge Patch v1 interpreter instead of arbitrary JavaScript, the bundled node-free v7 template, the shared manual/scheduled refresh path, provider snapshots, exception rollback, mode switching and execution status. See [script format](subscription-script-v1.md). Native validation, Android builds and on-device tests remain necessary. Multi-file updates are not crash-atomic. Offline BPF import remains supported; provider snapshots are created only from actual provider responses.
