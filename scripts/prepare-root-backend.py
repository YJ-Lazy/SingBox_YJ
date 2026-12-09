#!/usr/bin/env python3
"""Stage only native executables from the pinned GPL upstream release.
See docs/root-backend.md for corresponding source and license notices.
"""
import hashlib
import pathlib
import tempfile
import urllib.request
import zipfile

TAG = "v1.2.4"
NAME = "AsteriskBOX_1.2.4-691-universal.apk"
SHA256 = "bd02f13f3ac2dd0f141e05127c5743a4dd08be5cbc031148266aaa93681e1667"
URL = f"https://github.com/Asterisk4Magisk/AsteriskBOX/releases/download/{TAG}/{NAME}"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
HELPERS = ("libasteriskd.so", "libsing-box.so", "libhev-socks5-tunnel-cli.so", "libbpf2socks.so", "libbpf-matcher.so")
ROOT = pathlib.Path(__file__).resolve().parent.parent
with tempfile.TemporaryDirectory() as tmp:
    apk = pathlib.Path(tmp) / NAME
    urllib.request.urlretrieve(URL, apk)
    with apk.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    if digest != SHA256:
        raise SystemExit("Upstream AsteriskBOX release digest mismatch")
    with zipfile.ZipFile(apk) as z:
        for abi in ABIS:
            output = ROOT / "app/src/main/jniLibs" / abi
            output.mkdir(parents=True, exist_ok=True)
            for helper in HELPERS:
                data = z.read(f"lib/{abi}/{helper}")
                if not data.startswith(b"\x7fELF"):
                    raise SystemExit(f"Invalid ELF: {abi}/{helper}")
                (output / helper).write_bytes(data)
                print(f"Staged {abi}/{helper}: {len(data)} bytes")

