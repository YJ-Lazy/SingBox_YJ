# YJ-Network

YJ-Network is an independently maintained Android client built around the sing-box core and based on the upstream sing-box-for-android project. It is not an official SagerNet application.

The upstream configuration, profiles, subscriptions, proxy groups and VPN service remain intact. Experimental Root modes use the AsteriskBOX v1.2.4 native supervisor, isolated Root CLI library, launcher and helper binaries: TUN, TPROXY, TUN2SOCKS, eBPF and BPF2SOCKS. See [Root backend documentation](docs/root-backend.md) for implementation, source and limitations.

## New remote profile rewrite

On the New Profile screen, remote profiles include an explicit **Fetch & rewrite** action. It downloads the provider response, applies the built-in 星 v7 template, validates the result with the bundled libbox core, and caches the exact response for profile creation. If the user creates the profile after a successful rewrite, built-in mode A is stored for future manual and scheduled updates. Without pressing the button, remote subscriptions keep the default no-rewrite behavior. Changing the URL or profile name invalidates the prepared result.

## Debug builds

The Debug workflow restores the verified, versioned `libbox.aar` from this repository's Releases. If no matching core exists, it builds only missing libraries and publishes the merged and per-ABI AARs with SHA256SUMS as a permanent core release. The tag identifies the exact upstream revision, Go/NDK versions and binding recipe. App-only updates reuse the published VPN AAR. The independent Root CLI core is built with Clash API from pinned AndroidLibBoxLite source and also reused via a checksummed versioned component release; it does not replace the VPN AAR. Core releases are not app update releases. arm64-v8a and universal Debug APKs are uploaded separately without ZIP wrapping. No upstream signing secrets are required.

## Independent Enhance module releases

The module version and versionCode are defined in `scripts/build-yj-enhance.py`. CI restores `singbox-yj-enhance.zip` from the permanent `enhance-<version>-<versionCode>` component release and verifies SHA256SUMS, build recipe and module metadata. Only a missing version needs first-time compilation (or recovery of a matching cached ZIP) and publication. Changes to source or build recipe require a version and versionCode bump; published artifacts are never overwritten. Ordinary Debug builds upload only APKs. Official app releases still include the same verified module ZIP and embed it in the APK, without rebuilding it. Component releases are marked prerelease and do not replace the latest app release.

## Official releases / 正式版发布

Official releases are opt-in: run **Build APKs and publish official releases** on dev with `publish_release=true`. Set a stable application version and increment VERSION_CODE in version.properties. Fill all three notes (`apk_notes`, `module_notes`, `core_notes`), explicitly stating unchanged components where appropriate. Ordinary Debug pushes never publish app releases. An explicitly authorized dev commit beginning with `[publish-release] ` can also request the signed release; it must include matching version-bound `release-notes/v<version>.json` and pass the same signing and asset checks.

Configure repository Actions secrets `RELEASE_KEYSTORE_BASE64` (base64 of the persistent release keystore) and `RELEASE_LOCAL_PROPERTIES_BASE64` (base64 of a Java properties file containing KEYSTORE_PASS, ALIAS_NAME, ALIAS_PASS). Do not commit keys or passwords. Reuse the same signing key for subsequent updates. For explicitly authorized temporary testing releases only, dispatch with `debug_signing=true` or use the `[publish-release-debug] ` commit prefix. This builds the Release variant with Android Debug signing, skips production secrets, and labels the signing type in release metadata and notes. A temporary Debug key does not guarantee upgrade compatibility; back up profiles before changing signing certificates.

A release must include both signed standalone APKs, the separately installable DNS enhancement module ZIP, all five libbox AARs, the four-ABI Root backend archive, version metadata and SHA256SUMS. Notes list component versions, changes, and file purposes. The draft remains unpublished if any build, signature check, checksum, or upload fails. The published core-only release remains available for reuse; new core-only releases do not replace the latest application release.

## Subscription script overrides / 订阅脚本覆写

Remote profiles are being prepared for per-profile subscription script overrides. The profile editor keeps the existing existing layout and adds a dedicated **Subscription scripts** page.

Available modes:

- **Keep original (default):** preserve the provider's subscription content without rewriting.
- **Built-in script A — 星 v7:** the built-in rewrite template targeting sing-box `1.15.0-alpha.17`.
- **Custom script B:** edit, import, export, and store a custom script for an individual remote profile.

The selected mode and custom script source are stored per profile. Existing profiles and newly imported subscriptions default to **Keep original**; upgrading the app must not silently enable rewriting.

**Implementation:** remote sing-box JSON refreshes share a validation and rollback pipeline. A applies the bundled node-free 星 v7 template (21 route rules, 25 rule sets), adding provider outbounds and nonempty region groups. B uses a bounded declarative JSON Merge Patch script, not JavaScript: `{"version":1,"patch":{"log":{"level":"warn"}}}`. Objects merge recursively, arrays replace, and null removes a field. Scripts cannot call Android, shell, files, network or reflection APIs. Limits: 256 KiB script, 4 MiB input/output, 64 JSON nesting levels. Script settings apply only after libbox validation succeeds. A provider snapshot is stored separately; selecting Keep original restores it. No automatic rewriting is enabled by default. Input is native sing-box JSON; Clash YAML and node-link feeds are not yet supported by this implementation. Android build and on-device behavior require verification.

## Documentation

https://sing-box.sagernet.org/installation/clients/sfa/

## License

```
Copyright (C) 2022 by nekohasekai <contact-sagernet@sekai.icu>

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program. If not, see <http://www.gnu.org/licenses/>.

In addition, no derivative work may use the name or imply association
with this application without prior consent.
```

The upstream LICENSE is retained in full, including its additional restriction on derivative works using the original application's name or implying association with it. YJ-Network uses its own product name and is not an official SagerNet application.
