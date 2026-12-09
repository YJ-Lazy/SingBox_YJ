#!/usr/bin/env python3
"""Build the dedicated SingBox YJ Enhance module from pinned GPL source.

Run after checking out AsteriskEnhance at UPSTREAM_COMMIT. Only a disposable
source checkout is modified. The upstream wire protocol and resolver algorithms
are preserved; the root control owner is additionally scoped to SingBox_YJ.
"""
import argparse
import os
import pathlib
import shutil
import subprocess
import tempfile
import zipfile

UPSTREAM_COMMIT = "b15d37f7aab4c4f0785a6e2ee407a315c8459cde"
VERSION = "syj-1.0.0"
VERSION_CODE = "1"
MODULE_ID = "zygisk-next-singbox-yj-enhance"
ORIGINAL_ID = "zygisk-next-asterisk-enhance"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

def replace(path, old, new):
    data = path.read_text()
    if data.count(old) != 1:
        raise RuntimeError(f"Upstream patch anchor mismatch: {path}")
    path.write_text(data.replace(old, new, 1), newline="\n")

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", required=True, type=pathlib.Path)
    parser.add_argument("--ndk", required=True, type=pathlib.Path)
    parser.add_argument("--sdk", required=True, type=pathlib.Path)
    parser.add_argument("--output", required=True, type=pathlib.Path)
    args = parser.parse_args()
    source = args.source.resolve()
    head = subprocess.check_output(["git", "-C", str(source), "rev-parse", "HEAD"], text=True).strip()
    if head != UPSTREAM_COMMIT:
        raise RuntimeError(f"Wrong upstream revision: {head}")
    if subprocess.check_output(["git", "-C", str(source), "status", "--porcelain", "--untracked-files=no"], text=True).strip():
        raise RuntimeError("Upstream checkout has local modifications")
    output = args.output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="syj-enhance-") as tmp:
        tree = pathlib.Path(tmp) / "source"
        shutil.copytree(source, tree, ignore=shutil.ignore_patterns(".git", "build", "dist"))
        module = tree / "module"
        (module / "module.prop").write_text(
            f"id={MODULE_ID}\nname=SingBox YJ Enhance\nversion={VERSION}\nversionCode={VERSION_CODE}\n"
            "author=YJ-Lazy; based on Asterisk4Magisk\n"
            "description=SingBox_YJ DNS enhancement. Requires Zygisk Next; conflicts with AsteriskEnhance.\n",
            newline="\n",
        )
        # Keep both versions mutually exclusive. Never disable or remove another
        # module automatically. The user must remove the original and reboot.
        replace(module / "customize.sh", 'SKIPUNZIP=1', '''SKIPUNZIP=1
for old in /data/adb/modules/zygisk-next-asterisk-enhance /data/adb/modules_update/zygisk-next-asterisk-enhance; do
    [ ! -e "$old" ] || abort "Remove AsteriskEnhance and reboot before installing SingBox YJ Enhance"
done
if grep -q ' @asterisk.enhance.dns$' /proc/net/unix 2>/dev/null; then
    # A live original may persist after its files were removed. The app checks
    # the running identity too; direct installs require a clean reboot first.
    [ -d /data/adb/modules/zygisk-next-singbox-yj-enhance ] || abort "DNS module still loaded; reboot first"
fi''')
        # Deliberately keep original library basenames and abstract DNS socket
        # for the unchanged daemon protocol. Add a product-specific, fail-closed
        # executable identity check ON TOP OF the existing kernel peer checks.
        auth = tree / "native/broker/peer_auth.cpp"
        replace(auth, "#include <poll.h>", "#include <poll.h>\n#include <cstdio>\n#include <climits>\n#include <string>")
        replace(auth, "bool ae_authorize_control_owner(int connection) {", '''namespace {
bool syj_is_backend(pid_t pid) {
    char proc[64];
    const int n = std::snprintf(proc, sizeof(proc), "/proc/%d/exe", static_cast<int>(pid));
    if (n <= 0 || static_cast<size_t>(n) >= sizeof(proc)) return false;
    char path[PATH_MAX];
    const ssize_t length = readlink(proc, path, sizeof(path) - 1);
    if (length <= 0 || static_cast<size_t>(length) >= sizeof(path) - 1) return false;
    path[length] = 0;
    const std::string exe(path);
    // Only the app's installed native executable, not a file in writable
    // shared storage or another app's asteriskd binary, may set DNS policy.
    if (exe.compare(0, 10, "/data/app/") != 0 &&
        exe.compare(0, 12, "/mnt/expand/") != 0) return false;
    constexpr char package[] = "/com.yjlazy.singbox-";
    const auto package_pos = exe.find(package);
    if (package_pos == std::string::npos) return false;
    const auto lib_pos = exe.find("/lib/", package_pos + sizeof(package) - 1);
    if (lib_pos == std::string::npos) return false;
    const std::string tail = exe.substr(lib_pos);
    return tail == "/lib/arm64/libasteriskd.so" ||
           tail == "/lib/arm/libasteriskd.so" ||
           tail == "/lib/x86/libasteriskd.so" ||
           tail == "/lib/x86_64/libasteriskd.so";
}
}
bool ae_authorize_control_owner(int connection) {''')
        replace(auth, "    return ae_peer_is_authority(&caller_identity, &authority_identity) != 0;",
                "    return ae_peer_is_authority(&caller_identity, &authority_identity) != 0 && syj_is_backend(caller.pid);")
        # Log branding only; preserve wire and marker identifiers.
        for path in (tree / "native").rglob("*.cpp"):
            data = path.read_text()
            if '"AsteriskEnhance"' in data:
                path.write_text(data.replace('"AsteriskEnhance"', '"SingBoxYJEnhance"'), newline="\n")
        recovery = module / "post-fs-data.sh"
        data = recovery.read_text().replace("-t AsteriskEnhance ", "-t SingBoxYJEnhance ")
        # Preserve the shared recovery lock so only one early-boot recovery
        # can run, even if a conflicting module was installed outside the app.
        data = data.replace("ae_enabled() {\n", '''ae_enabled() {
    [ ! -e /data/adb/modules/zygisk-next-asterisk-enhance ] || return 1
''', 1)
        recovery.write_text(data, newline="\n")
        native_out = pathlib.Path(tmp) / "native"
        subprocess.run([
            "python3", str(tree / "tools/build.py"), "--ndk", str(args.ndk.resolve()),
            "--sdk", str(args.sdk.resolve()), "--min-sdk", "26",
            "--abis", *ABIS, "--work-directory", str(pathlib.Path(tmp) / "work"),
            "--output-directory", str(native_out), "--skip-package",
        ], check=True)
        # Source and GPL license remain available in the pinned repo; include
        # the original license in every redistributable module.
        with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as z:
            for path in sorted(module.rglob("*")):
                if path.is_file():
                    z.write(path, path.relative_to(module).as_posix())
            z.write(tree / "LICENSE", "LICENSE")
            z.writestr("SOURCE.txt", "Based on https://github.com/Asterisk4Magisk/AsteriskEnhance/tree/"
                       + UPSTREAM_COMMIT + "\nSingBox_YJ source and build patch: https://github.com/YJ-Lazy/SingBox_YJ\n")
            for abi in ABIS:
                for name in ("libasterisk_enhance.so", "libae_resolver29.so", "runtime-identity.prop"):
                    path = native_out / abi / name
                    if name.endswith(".so") and not path.read_bytes().startswith(b"\x7fELF"):
                        raise RuntimeError(f"Not an ELF library: {path}")
                    z.write(path, f"lib/{abi}/{name}")
        with zipfile.ZipFile(output) as z:
            if z.testzip() is not None:
                raise RuntimeError("Generated module ZIP is invalid")
        print(f"Built {output} ({VERSION})")

if __name__ == "__main__":
    main()
