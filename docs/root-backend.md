# SingBox_YJ Root backend

SingBox_YJ uses SFA for its Android UI, profiles, groups, subscriptions, VPN and libbox client. Root mode uses the GPL AsteriskBOX native backend and the root sing-box executable, not the VPN interface. LSPosed and AsteriskEnhance are not required. This is an experimental integration; device verification is required for each mode.

## Pinned inputs and corresponding source
- [AsteriskBOX v1.2.4](https://github.com/Asterisk4Magisk/AsteriskBOX/tree/v1.2.4), release universal APK SHA256 bd02f13f3ac2dd0f141e05127c5743a4dd08be5cbc031148266aaa93681e1667. See upstream GPL-3.0 LICENSE and build scripts for the exact packaged binaries.
- [asteriskd](https://github.com/Asterisk4Magisk/asteriskd/tree/c0321f41a2113d3cb4ce0357acbd96ba34106e12), supervisor and owned routing resources.
- [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel/tree/75dbc1e9ace6c70d3d1b94df7c283efe1de7effc), native TUN-to-SOCKS helper (upstream APK includes the AsteriskBOX patches/build recipe).
- [bpf2socks](https://github.com/Asterisk4Magisk/bpf2socks/tree/2515e9af9f122b7953a943acd7cd4f9fbf0eadd3), [bpfmatcher](https://github.com/Asterisk4Magisk/bpfmatcher/tree/7822395eb543f49f0c2360580377b51f3c0205be).
- [reF1nd sing-box release](https://github.com/reF1nd/sing-box-releases/tree/v1.15.0-alpha.17-reF1nd), upstream AsteriskBOX selects the reF1nd native executable. The existing versioned SFA libbox AAR remains unchanged for VPN and the Android API client.

Native binary preparation is reproducible using scripts/prepare-root-backend.py; only the five ELF files per ABI are extracted, not upstream application code or resources. Copyright and license notices of the upstream projects apply; see linked corresponding source, patches and build scripts.

## Run modes
- Automatic / VPN: unchanged SFA runtime.
- Root TUN: native sing-box TUN, auto_route and auto_redirect.
- Root TPROXY: daemon-owned transparent routing to tproxy inbound.
- Root TUN2SOCKS: daemon + hev-socks5-tunnel CLI and loopback SOCKS inbound.
- Root eBPF: native sing-box eBPF inbound (kernel support required).
- Root BPF2SOCKS: daemon + bpf2socks and loopback SOCKS inbound (kernel support required).

Settings > Service > Run mode uses the existing Material 3 cards and radio selection. Switch while stopped. Root runtime transforms only a private copy of the profile, preserving outbound groups, DNS and route structure. The TUN inbound tag is reused when changing capture mode. The authenticated loopback API is distinct from SFA Remote Control and is used by the original command client for groups, status and logs. Reload actions restart Root mode. Asteriskd provides the actual lifecycle and cleanup; the root Binder session checks its own PID and refuses to start over an active Asterisk instance. Never run two Root supervisors at once.

## Scope and limitations
Device and build validation pending. The first integration does not port scheduled/Wi-Fi/lock-screen service controls, boot scripts, hotspot settings, AsteriskEnhance, separate DNS mutations or optional eBPF matcher controls. Incompatible profile-specific TUN capture policy is rejected when switching to a different transport. Keep the original profile. Root session logs are stored in an app-private syj-root/session directory; exported diagnostics must redact credentials. Core config is local and contains private subscription details. Test service startup/stop and route cleanup, Wi-Fi/mobile switches, IPv4/IPv6, private DNS/fake-IP, per-app settings, proxy group selection and URLTest for each mode. Keep eBPF modes explicit; no silent fallback.
