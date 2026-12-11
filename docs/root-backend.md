# SingBox_YJ Root backend

SingBox_YJ uses SFA for its Android UI, profiles, groups, subscriptions, VPN and libbox client. Root mode uses the GPL AsteriskBOX native backend and the root sing-box executable, not the VPN interface. LSPosed and AsteriskEnhance are not required. This is an experimental integration; device verification is required for each mode.

## Pinned inputs and corresponding source
- [AsteriskBOX v1.2.4](https://github.com/Asterisk4Magisk/AsteriskBOX/tree/v1.2.4), release universal APK SHA256 bd02f13f3ac2dd0f141e05127c5743a4dd08be5cbc031148266aaa93681e1667. See upstream GPL-3.0 LICENSE and build scripts for the exact packaged binaries.
- [asteriskd](https://github.com/Asterisk4Magisk/asteriskd/tree/c0321f41a2113d3cb4ce0357acbd96ba34106e12), supervisor and owned routing resources.
- [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel/tree/75dbc1e9ace6c70d3d1b94df7c283efe1de7effc), native TUN-to-SOCKS helper (upstream APK includes the AsteriskBOX patches/build recipe).
- [bpf2socks](https://github.com/Asterisk4Magisk/bpf2socks/tree/2515e9af9f122b7953a943acd7cd4f9fbf0eadd3), [bpfmatcher](https://github.com/Asterisk4Magisk/bpfmatcher/tree/7822395eb543f49f0c2360580377b51f3c0205be).
- [reF1nd sing-box release](https://github.com/reF1nd/sing-box-releases/tree/v1.15.0-alpha.17-reF1nd), upstream AsteriskBOX selects the reF1nd native executable. The existing versioned SFA libbox AAR remains unchanged for VPN and the Android API client.

Native binary preparation is reproducible using scripts/prepare-root-backend.py; the pinned supervisor and helper ELF files are extracted; the Root CLI library and launcher are rebuilt from pinned AndroidLibBoxLite source. No upstream application code or resources are extracted. Copyright and license notices of the upstream projects apply; see linked corresponding source, patches and build scripts.

## Root CLI ABI isolation

The AsteriskBOX `libsing-box.so` is a CLI launcher, not a self-contained core. Its matching upstream `libbox.so` exports `AndroidBoxCLI_v1`; the SFA JNI library does not. The original AsteriskBOX library omits Clash HTTP API, which causes profiles containing `experimental.clash_api` to fail at service initialization. The workflow builds AndroidLibBoxLite at the pinned revision with the additional `with_clash_api` tag, publishes a checksummed versioned Root AAR, and stages only its native library as `libsyjrootbox.so`. It recompiles the launcher from [AndroidLibBoxLite source](https://github.com/Asterisk4Magisk/AndroidLibBoxLite/tree/1d8703d0aa29953daefe0620317ca5c3bbddd471) with that sibling filename. The daemon filters `ANDROID_BOX_LIBRARY`, so a fixed sibling path is necessary. Both libraries remain separately packaged; VPN retains its original `libbox.so`. All four Root ABI libraries are checked for a defined, exported CLI symbol before packaging; the feature manifest must include `with_clash_api`. The Root CLI library uses Android API 26 (Android 8) minimum. Subsequent app builds reuse the verified Root AAR. The pinned upstream APK digest and launcher Git blob hash are verified. Device startup and VPN regression tests are still required.

## Run modes
- Automatic / VPN: unchanged SFA runtime.
- Root TUN: native sing-box TUN, auto_route and auto_redirect.
- Root TPROXY: daemon-owned transparent routing to tproxy inbound.
- Root TUN2SOCKS: daemon + hev-socks5-tunnel CLI and loopback SOCKS inbound.
- Root eBPF: native sing-box eBPF inbound (kernel support required).
- Root BPF2SOCKS: daemon + bpf2socks and loopback SOCKS inbound (kernel support required).

Settings > Service > Run mode uses the existing Material 3 cards and radio selection. Switch while stopped. Root runtime transforms only a private copy of the profile, preserving outbound groups, DNS and route structure. The TUN inbound tag is reused when changing capture mode. The authenticated loopback API is distinct from SFA Remote Control and is used by the original command client for groups, status and logs. Reload actions restart Root mode. Asteriskd provides the actual lifecycle and cleanup; the root Binder session checks its own PID and refuses to start over an active Asterisk instance. Never run two Root supervisors at once.

## Scope and limitations
Device and build validation pending. Scheduled Cron control, explicit monitor/standby, hotspot interface selection, optional service.d boot and AsteriskEnhance install/status are integrated. Wi-Fi/lock-screen automation and optional eBPF matcher controls are not ported. Incompatible profile-specific TUN capture policy is rejected when switching to a different transport. Keep the original profile. Root session logs are stored in an app-private syj-root/session directory; exported diagnostics must redact credentials. Core config is local and contains private subscription details. Test service startup/stop and route cleanup, Wi-Fi/mobile switches, IPv4/IPv6, private DNS/fake-IP, per-app settings, proxy group selection and URLTest for each mode. Keep eBPF modes explicit; no silent fallback.

## Root automation and sharing

Settings > Service > Root automation and sharing. All settings default off, and changes apply to the next service cycle. Scheduled control passes five-field Cron expressions to asteriskd; use Enter scheduled standby to start the monitor without capturing traffic. Manual stop terminates the supervisor, including its schedule. The UI labels resident stopped/paused phases as scheduled standby. Cron defaults are 07:00/23:00 local time; edit before enabling. Upstream handles network readiness and the scheduled start/stop transitions.

Hotspot settings accept exact interface names, not wildcards. TUN merges the interfaces into include_interface; eBPF uses the shared packet_rewrite plane; daemon-managed modes pass hotspotInterfaces to asteriskd. An empty list does not opt into shared capture.

Root boot installs only /data/adb/service.d/singbox_yj_start.sh; it waits for Android boot and owner-user unlock, then invokes the non-exported local foreground service with the current selected profile. Unlike the upstream direct daemon boot path, this avoids stale APK executable paths and reconstructs the current local API credentials. The script never resets boot properties. It is opt-in and may depend on root-manager/Android foreground-service behavior. Disable the switch to remove it. Existing SFA Android boot behavior is retained for non-Root modes.

DNS enhancement is SingBox YJ Enhance 1.0.0, a dedicated source-built derivative of AsteriskEnhance v1.0.10, not LSPosed. Corresponding module source: https://github.com/Asterisk4Magisk/AsteriskEnhance/tree/b15d37f7aab4c4f0785a6e2ee407a315c8459cde . The build checks out the pinned upstream source and applies scripts/build-yj-enhance.py, compiles its four ABI libraries only when the versioned module is missing, publishes a permanent component release, and embeds the verified existing ZIP in subsequent APKs. Ordinary Debug builds do not upload another module ZIP. APK outputs remain direct. The user must explicitly install using a supported root manager with Zygisk Next already installed, and reboot manually. TPROXY and TUN2SOCKS require API 26+, BPF2SOCKS requires API 33+; TUN/eBPF retain core-managed DNS. Enabling the feature requests daemon protocol consumerVersion 2 and a SHA-256-derived core DNS generation; daemon startup fails if capability/preparation checks fail. DNS hijack is limited to the managed inbound on port 53. No automatic reboot, module enablement, or LSPosed changes.

Real-device validation is required for all four additions, especially scheduled resume, tethering, root-manager startup scripts and private DNS compatibility.

## Dedicated SingBox YJ Enhance

Module ID `zygisk-next-singbox-yj-enhance`, runtime version `syj-1.0.0`, versionCode 1. The source transformation keeps the upstream GPL license, marks the fork in runtime metadata and log tags, and adds an executable identity check for control requests on top of the original root/PID checks. The module only accepts the installed SingBox_YJ asteriskd executable; INFO remains read-only for root callers. The app checks the running module identity before enabling enhanced DNS. The shared upstream abstract socket and recovery marker are deliberately kept for daemon compatibility; the original AsteriskEnhance module and this module cannot be used together. Installation refuses if the original module remains installed or loaded; remove it manually and reboot before switching. No automatic module removal, permission escalation, or reboot. The module is published independently by version and versionCode. Subsequent builds verify the stored checksums, recipe and module metadata; changes to the source or build recipe require a module version bump. A matching legacy cache may bootstrap the first permanent release. Both app and module require device testing. The module package is a ZIP because root managers require that format; APKs are still unwrapped.

## Root control protocol

The pinned asteriskd source (c0321f41) uses schema 7 and control protocol 2, confirmed in asteriskd.h and runtime/control.c. Reject mismatched protocol, null phase, unexpected exit/result pairs and foreign supervisor ownership. Report failure component/code and exit/signal when available, not raw profile credentials. VPN path is unchanged. TUN2SOCKS supplies the helper IPv6 address when DNS enhancement requires it even for an IPv4-only capture profile.

## Root TUN initial rule setup

The Root-only recipe `clash-api-v2-tun-batch` applies `scripts/patch-root-tun.py` to the pinned reF1nd sing-tun revision [53a891faf494](https://github.com/reF1nd/sing-tun/tree/53a891faf494). It batches the creation and population of unreferenced chains via iptables-restore/ip6tables-restore with --noflush; it dry-runs first and replays the original argv sequence if the device cannot use the batch. Existing hook insertion order, UID/interface policies, dynamic updates and owned-resource cleanup remain unchanged. If the actual restore fails, upstream error handling performs cleanup rather than blindly replaying potentially committed chains. The VPN library and Enhance module are unchanged. On-device timing and routing tests are required.

## Root diagnostics and mode switching

Settings > Service > Root diagnostics can read the four most recent app-owned sessions through the Root Binder service, including the supervisor state, bounded app lifecycle history, classified asteriskd.log and error.log events. The report can be copied or shared after explicit user interaction, and the existing debug export includes logs/root_diagnostics.txt. Raw core messages, configuration files, secrets, URLs, and command arguments are not added to the Root report. Diagnostic categories may omit details; full native logs remain private.

Stopping during core API readiness now interrupts the readiness wait, and a supervisor failure during readiness is reported immediately on the next check. An owned supervisor that has not exited after shutdown/SIGTERM remains registered; another Root start is rejected until the old process has exited. No global firewall flush, forced SIGKILL, or shutdown of a foreign supervisor is performed. The app reports incomplete shutdown instead of silently treating it as successful. Test TUN → TPROXY → TUN and rapid start/stop on a physical device; successful compilation does not prove routing cleanup on Android.
