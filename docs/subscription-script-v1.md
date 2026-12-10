# YJ-Network subscription override v1

Default: preserve the original provider response. A and B are mutually exclusive.

A uses the bundled node-free 星 v7 template. It accepts native sing-box JSON with proxy outbounds; empty regional groups are omitted and selectors repaired. It preserves the 21 routes and 25 rule sets and uses the profile name for node prefixes. A provider's authentication data never belongs in the built-in asset.

B is a declarative JSON Merge Patch script, not JavaScript. Example:

```json
{"version":1,"patch":{"log":{"level":"warn"}}}
```

Objects merge, arrays replace, null removes a property. The interpreter cannot execute code or access Android APIs, shell, filesystem, network or reflection. Input/output: 4 MiB; script: 256 KiB; nesting: 64. The resulting sing-box configuration itself can exercise normal sing-box functionality, so only use trusted scripts. All results require native libbox validation.

Manual and scheduled refresh use the same updater. Mode changes apply the last raw snapshot for the current subscription URL or fetch if unavailable. Returning to original mode restores raw data if accepted by libbox. AtomicFile protects individual writes; exceptions restore the prior active file and snapshot. This is not a power-loss-atomic database/filesystem transaction. Unsupported source formats or invalid results preserve the old active configuration.

No Android device test or full runtime validation has been performed at this stage.
