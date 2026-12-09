#!/usr/bin/env python3
"""Stage the pinned GPL Root backend and isolate its CLI library from SFA JNI.
See docs/root-backend.md for corresponding source and license notices.
"""
import hashlib
import os
import pathlib
import subprocess
import tempfile
import urllib.request
import zipfile

TAG = "v1.2.4"
NAME = "AsteriskBOX_1.2.4-691-universal.apk"
SHA256 = "bd02f13f3ac2dd0f141e05127c5743a4dd08be5cbc031148266aaa93681e1667"
URL = f"https://github.com/Asterisk4Magisk/AsteriskBOX/releases/download/{TAG}/{NAME}"
LAUNCHER_REF = "1d8703d0aa29953daefe0620317ca5c3bbddd471"
LAUNCHER_BLOB = "e802fec1ff7a5505349e97cf6c749403a4480df3"
LAUNCHER_URL = f"https://raw.githubusercontent.com/Asterisk4Magisk/AndroidLibBoxLite/{LAUNCHER_REF}/native/cli/launcher.c"
ROOT_LIBRARY = "libsyjrootbox.so"
ROOT_CORE_RECIPE = "clash-api-v2-tun-batch"
ABIS = {
    "arm64-v8a": "aarch64-linux-android",
    "armeabi-v7a": "armv7a-linux-androideabi",
    "x86": "i686-linux-android",
    "x86_64": "x86_64-linux-android",
}
HELPERS = ("libasteriskd.so", "libhev-socks5-tunnel-cli.so", "libbpf2socks.so", "libbpf-matcher.so")
ROOT = pathlib.Path(__file__).resolve().parent.parent
NDK = pathlib.Path(os.environ["ANDROID_NDK_HOME"])
BIN = NDK / "toolchains/llvm/prebuilt/linux-x86_64/bin"

def verify_cli_library(path):
    symbols = subprocess.check_output([str(BIN / "llvm-readelf"), "--dyn-syms", "--wide", str(path)], text=True)
    for line in symbols.splitlines():
        parts = line.split()
        if len(parts) >= 8 and parts[4] in ("GLOBAL", "WEAK") and parts[5] in ("DEFAULT", "PROTECTED") and parts[6] != "UND" and parts[7] == "AndroidBoxCLI_v1":
            return
    raise SystemExit(f"Missing exported AndroidBoxCLI_v1: {path}")

def write_elf(path, data):
    if not data.startswith(b"\x7fELF"):
        raise SystemExit(f"Invalid ELF: {path}")
    path.write_bytes(data)

with tempfile.TemporaryDirectory() as tmp:
    tmp = pathlib.Path(tmp)
    apk = tmp / NAME
    urllib.request.urlretrieve(URL, apk)
    with apk.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    if digest != SHA256:
        raise SystemExit("Upstream AsteriskBOX release digest mismatch")
    source = tmp / "launcher.c"
    urllib.request.urlretrieve(LAUNCHER_URL, source)
    data = source.read_bytes()
    blob = hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()
    if blob != LAUNCHER_BLOB or data.count(b'"libbox.so"') != 2:
        raise SystemExit("Pinned AndroidLibBoxLite launcher source mismatch")
    # The daemon deliberately strips ANDROID_BOX_LIBRARY from the core environment.
    # Resolve the separate Root library next to the executable, not SFA's libbox.so.
    source.write_bytes(data.replace(b'"libbox.so"', f'"{ROOT_LIBRARY}"'.encode()))
    with zipfile.ZipFile(apk) as z, zipfile.ZipFile(ROOT / "root-core-release/root-libbox.aar") as core:
        for abi, target in ABIS.items():
            output = ROOT / "app/src/main/jniLibs" / abi
            output.mkdir(parents=True, exist_ok=True)
            for helper in HELPERS:
                write_elf(output / helper, z.read(f"lib/{abi}/{helper}"))
                print(f"Staged {abi}/{helper}")
            root_library = output / ROOT_LIBRARY
            write_elf(root_library, core.read(f"jni/{abi}/libbox.so"))
            verify_cli_library(root_library)
            launcher = output / "libsing-box.so"
            subprocess.run([
                str(BIN / f"{target}26-clang"), "-O2", "-fPIE", "-pie",
                "-Wl,-z,max-page-size=16384", "-Wl,-z,common-page-size=16384",
                str(source), "-o", str(launcher), "-ldl",
            ], check=True)
            if ROOT_LIBRARY.encode() + b"\0" not in launcher.read_bytes():
                raise SystemExit(f"Root launcher library name missing: {launcher}")
            print(f"Verified {abi}: isolated Root CLI ABI v1")
