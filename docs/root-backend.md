# Root backend reference and migration plan

Reference: [Asterisk4Magisk/AsteriskBOX](https://github.com/Asterisk4Magisk/AsteriskBOX/tree/468a8aedbbacbbb4de3b6eb3d93f5c0314a99b19), GPL-3.0.

## Architecture

Keep SFA profile storage, original JSON, selectors, URLTest, command server and VPN service. Privileged traffic capture is independent of LSPosed. Do not require the optional AsteriskEnhance module for basic routing.

| Mode | AsteriskBOX implementation | SingBox_YJ status |
| --- | --- | --- |
| VPN | Android VpnService | Existing |
| Root TUN | Root sing-box executable with auto_route/auto_redirect | Experimental Binder-owned TUN device with libbox, not yet equivalent |
| TPROXY | Root executable, iptables, policy routing | Planned |
| TUN2SOCKS | hev-socks5-tunnel, SOCKS5 | Planned |
| eBPF | sing-box eBPF inbound | Planned; core and kernel capability must be checked |
| BPF2SOCKS | bpf2socks, SOCKS5 | Planned; kernel capability must be checked |

## Reference components

- `engine/root/mode/RootModeCatalog.kt`: explicit mode-to-backend mapping.
- `engine/singbox/config/SingBoxRootInboundConfig.kt`: runtime inbound overrides and own-UID bypass.
- `engine/root/config/RootNetworkPolicy.kt`: application UID policy, interface and private-address handling.
- `engine/root/runtime/RootSupervisorController.kt`: ownership checks and supervisor lifecycle.
- `engine/root/daemon/AsteriskdClient.kt`: status/watch/stop protocol.
- Native submodules pinned by the reference tree: asteriskd c0321f41a2113d3cb4ce0357acbd96ba34106e12, hev-socks5-tunnel 75dbc1e9ace6c70d3d1b94df7c283efe1de7effc, bpf2socks 2515e9af9f122b7953a943acd7cd4f9fbf0eadd3, bpfmatcher 7822395eb543f49f0c2360580377b51f3c0205be.

## Migration gates

First verify the existing libbox-based Root TUN on a real device without LSPosed, including repeated start/stop, loss of root, network changes, IPv4/IPv6, self-bypass and route cleanup. Preserve imported JSON and do not silently enable unsupported options.

AsteriskBOX runs an independent native executable and uses asteriskd to supervise it. Moving to that backend requires a compatible command interface, live group/selection/status synchronization and separate native binaries. Do not assume those binaries are interchangeable with SFA's libbox. Verify ownership isolation before using a daemon alongside an existing AsteriskBOX installation. Keep binary versions and licensing recorded. Retain the existing versioned core release and direct APK output.

If a backend cannot satisfy a mode, leave that mode unavailable rather than exposing a nonfunctional selector.
