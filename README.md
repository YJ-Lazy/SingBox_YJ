# SingBox_YJ

Independent Android client fork of the upstream sing-box-for-android project. Not an official SagerNet application.

The upstream configuration, profiles, subscriptions, proxy groups and VPN service remain intact. Experimental Root modes use the AsteriskBOX v1.2.4 native supervisor and helper binaries: TUN, TPROXY, TUN2SOCKS, eBPF and BPF2SOCKS. See [Root backend documentation](docs/root-backend.md) for implementation, source and limitations.

## Debug builds

The Debug workflow restores the verified, versioned `libbox.aar` from this repository's Releases. If no matching core exists, it builds only missing libraries and publishes the merged and per-ABI AARs with SHA256SUMS as a permanent core release. The tag identifies the exact upstream revision, Go/NDK versions and binding recipe. App-only updates reuse the published AAR. Core releases are not app update releases. arm64-v8a and universal Debug APKs are uploaded separately without ZIP wrapping. No upstream signing secrets are required.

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

Under the license, that forks of the app are not allowed to be listed on F-Droid or other app stores
under the original name.
