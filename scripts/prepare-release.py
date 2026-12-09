#!/usr/bin/env python3
"""Prepare a complete official app release. No credentials or uploads here."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys
import zipfile

ROOT = Path(__file__).resolve().parent.parent
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
HELPERS = ("libasteriskd.so", "libsing-box.so", "libhev-socks5-tunnel-cli.so", "libbpf2socks.so", "libbpf-matcher.so", "libsyjrootbox.so")
CORE_FILES = ("libbox.aar", "libbox-arm64.aar", "libbox-arm.aar", "libbox-amd64.aar", "libbox-386.aar")

def properties(path):
    return dict(line.strip().split("=", 1) for line in path.read_text().splitlines()
                if "=" in line and not line.lstrip().startswith("#"))

def require(condition, message):
    if not condition:
        raise RuntimeError(message)

def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

def release_info():
    p = properties(ROOT / "version.properties")
    version = p["VERSION_NAME"]
    require(re.fullmatch(r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)", version),
            "Set a stable application VERSION_NAME (X.Y.Z) before an official release")
    code = int(p["VERSION_CODE"])
    require(0 < code <= 2100000000, "Invalid Android versionCode")
    notes = {key: os.environ.get(key, "").strip() for key in ("APK_NOTES", "MODULE_NOTES", "CORE_NOTES")}
    if os.environ.get("GITHUB_EVENT_NAME") == "push" and os.environ.get("PUBLISH_RELEASE") == "true":
        # An explicit publish commit supplies version-bound notes, never
        # implicitly promotes an ordinary dev push to a formal release.
        request = json.loads((ROOT / "release-notes" / f"v{version}.json").read_text())
        require(request.get("version") == version and request.get("version_code") == code,
                "Release request must match the application version")
        notes = {key: request.get(key, "").strip() for key in notes}
    require(all(notes.values()), "Every APK/module/core release note is required; state unchanged if applicable")
    return version, code, notes

def preflight():
    version, _, _ = release_info()
    with open(os.environ["GITHUB_ENV"], "a") as stream:
        stream.write(f"APP_RELEASE_TAG=v{version}\n")
    print(f"v{version}")

def collect():
    version, code, notes = release_info()
    debug_signing = os.environ.get("SYJ_RELEASE_DEBUG_SIGNING") == "true"
    signing_label = "Release 构建 / 临时 Debug 签名" if debug_signing else "Release 构建 / 正式签名"
    dest = ROOT / "release-assets"
    dest.mkdir(exist_ok=False)
    descriptions = {}
    def copy(src, name, description):
        require(src.is_file() and src.stat().st_size > 0, f"Missing asset: {src}")
        shutil.copyfile(src, dest / name)
        descriptions[name] = description
    apk_dir = ROOT / "app/build/outputs/apk/other/release"
    module = ROOT / "app/src/main/assets/enhance/singbox-yj-enhance.zip"
    with zipfile.ZipFile(module) as archive:
        require(archive.testzip() is None, "Invalid enhancement module")
        prop = dict(line.split("=", 1) for line in archive.read("module.prop").decode().splitlines() if "=" in line)
        require(prop["id"] == "zygisk-next-singbox-yj-enhance", "Unexpected module ID")
        for abi in ABIS:
            for name in ("libasterisk_enhance.so", "libae_resolver29.so"):
                require(archive.read(f"lib/{abi}/{name}").startswith(b"\x7fELF"), f"Invalid module library: {abi}/{name}")
    for abi in ("arm64-v8a", "universal"):
        apks = list(apk_dir.glob(f"*{abi}*.apk"))
        require(len(apks) == 1, f"Expected exactly one signed {abi} APK")
        with zipfile.ZipFile(apks[0]) as apk:
            require(apk.testzip() is None and "AndroidManifest.xml" in apk.namelist(), f"Invalid APK: {abi}")
            require(apk.read("assets/enhance/singbox-yj-enhance.zip") == module.read_bytes(), "APK module differs from release module")
            for arch in (ABIS if abi == "universal" else (abi,)):
                for name in HELPERS:
                    require(f"lib/{arch}/{name}" in apk.namelist(), f"Missing APK Root component: {arch}/{name}")
        copy(apks[0], f"SingBox_YJ-v{version}-{abi}.apk",
             signing_label + ("（ARM64）" if abi == "arm64-v8a" else "（全架构）"))
    copy(module, f"singbox-yj-enhance-{prop['version']}.zip", "Root 管理器安装模块；需要 Zygisk Next，安装后手动重启")
    for name in CORE_FILES:
        src = ROOT / "release-core" / name
        with zipfile.ZipFile(src) as aar:
            require(aar.testzip() is None and "classes.jar" in aar.namelist(), f"Invalid VPN core: {name}")
        copy(src, name, "VPN / Android libbox 内核（开发或构建使用；不是可安装 APK）")
    # Root uses an isolated upstream CLI library and launcher; SFA JNI libbox is unchanged.
    # Read pinned upstream revision from the actual staging script, not an unrelated label.
    source = (ROOT / "scripts/prepare-root-backend.py").read_text()
    tag = re.search(r'^TAG = "([^"]+)"$', source, re.M).group(1)
    upstream_digest = re.search(r'^SHA256 = "([a-f0-9]{64})"$', source, re.M).group(1)
    root_recipe = re.search(r'^ROOT_CORE_RECIPE = "([^"]+)"
    with zipfile.ZipFile(dest / root_name, "w", zipfile.ZIP_DEFLATED) as archive:
        for abi in ABIS:
            for name in HELPERS:
                binary = ROOT / "app/src/main/jniLibs" / abi / name
                require(binary.is_file() and binary.read_bytes().startswith(b"\x7fELF"), f"Missing Root backend {abi}/{name}")
                archive.write(binary, f"{abi}/{name}")
        archive.writestr("SOURCE.txt", f"AsteriskBOX {tag}\nhttps://github.com/Asterisk4Magisk/AsteriskBOX/tree/{tag}\nUpstream APK SHA256: {upstream_digest}\n")
        archive.write(ROOT / "docs/root-backend.md", "root-backend.md")
        archive.write(ROOT / "root-core-release/build-info.json", "ROOT_CORE_BUILD_INFO.json")
    descriptions[root_name] = "五种 Root 模式原生内核和辅助组件（四种 ABI；不是可安装模块）"
    metadata = {"version_code": code, "version_name": version,
                "signing_type": "debug" if debug_signing else "release",
                "module_version": prop["version"], "module_id": prop["id"],
                "vpn_core_version": os.environ["CORE_VERSION"], "vpn_core_revision": os.environ["CORE_REF"],
                "root_backend_version": tag, "root_backend_upstream_apk_sha256": upstream_digest,
                "root_core_release_tag": os.environ["ROOT_CORE_TAG"], "root_core_recipe": root_recipe,
                "source_commit": os.environ["GITHUB_SHA"]}
    metadata_name = "SingBox_YJ-version-metadata.json"
    (dest / metadata_name).write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n")
    descriptions[metadata_name] = "应用及组件版本信息"
    sums = "".join(f"{digest(p)}  {p.name}\n" for p in sorted(dest.iterdir()))
    (dest / "SHA256SUMS").write_text(sums)
    descriptions["SHA256SUMS"] = "全部发布附件的 SHA-256 校验清单"
    lines = [f"# SingBox_YJ v{version}", "", f"- 应用版本：{version}（versionCode {code}）",
             f"- APK 签名：{signing_label}",
             f"- DNS 增强模块：{prop['version']}（{prop['id']}）",
             f"- VPN 内核：{os.environ['CORE_VERSION']}（{os.environ['CORE_REF']}）",
             f"- Root 后端：AsteriskBOX {tag}（含独立 CLI 启动器、支持 Clash API 的 Root 动态库及辅助组件）",
             f"- 源码提交：{os.environ['GITHUB_SHA']}", "",
             "## APK 更新备注", "", notes["APK_NOTES"], "",
             "## 模块更新备注", "", notes["MODULE_NOTES"], "",
             "## 内核更新备注", "", notes["CORE_NOTES"], "",
             "## 下载文件及用途", "", "| 文件 | 用途 |", "| --- | --- |"]
    lines += [f"| `{name}` | {desc} |".replace("\\`", "`") for name, desc in descriptions.items()]
    lines += ["", "普通用户直接安装对应 APK；模块仅在需要 DNS 增强时安装。内核附件用于开发、构建及复用。", "",
              "APK 未套 ZIP；模块 ZIP 和 Root 后端资源包各自独立。", "",
              "本次发布通过构建、签名及文件校验；真机兼容性以实际测试结果为准。", ""]
    if debug_signing:
        lines += ["## 临时 Debug 签名说明", "",
                  "此版本按要求使用 Android Debug 签名，而非长期生产签名；APK 仍为 Release 构建。",
                  "此签名不保证与以往 Debug 构建或未来正式签名一致。若签名不一致，更新前请备份配置并卸载旧版；不建议作为长期生产分发方案。", ""]
    (ROOT / "release-notes.md").write_text("\n".join(lines), encoding="utf-8")
    require(len(descriptions) == 11, "Unexpected number of release assets")

if __name__ == "__main__":
    require(len(sys.argv) == 2 and sys.argv[1] in ("preflight", "collect"), "Specify preflight or collect")
    (preflight if sys.argv[1] == "preflight" else collect)()
, source, re.M).group(1)
    root_name = f"root-backend-AsteriskBOX-{tag}-{root_recipe}.zip"
    with zipfile.ZipFile(dest / root_name, "w", zipfile.ZIP_DEFLATED) as archive:
        for abi in ABIS:
            for name in HELPERS:
                binary = ROOT / "app/src/main/jniLibs" / abi / name
                require(binary.is_file() and binary.read_bytes().startswith(b"\x7fELF"), f"Missing Root backend {abi}/{name}")
                archive.write(binary, f"{abi}/{name}")
        archive.writestr("SOURCE.txt", f"AsteriskBOX {tag}\nhttps://github.com/Asterisk4Magisk/AsteriskBOX/tree/{tag}\nUpstream APK SHA256: {upstream_digest}\n")
        archive.write(ROOT / "docs/root-backend.md", "root-backend.md")
    descriptions[root_name] = "五种 Root 模式原生内核和辅助组件（四种 ABI；不是可安装模块）"
    metadata = {"version_code": code, "version_name": version,
                "signing_type": "debug" if debug_signing else "release",
                "module_version": prop["version"], "module_id": prop["id"],
                "vpn_core_version": os.environ["CORE_VERSION"], "vpn_core_revision": os.environ["CORE_REF"],
                "root_backend_version": tag, "root_backend_upstream_apk_sha256": upstream_digest,
                "source_commit": os.environ["GITHUB_SHA"]}
    metadata_name = "SingBox_YJ-version-metadata.json"
    (dest / metadata_name).write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n")
    descriptions[metadata_name] = "应用及组件版本信息"
    sums = "".join(f"{digest(p)}  {p.name}\n" for p in sorted(dest.iterdir()))
    (dest / "SHA256SUMS").write_text(sums)
    descriptions["SHA256SUMS"] = "全部发布附件的 SHA-256 校验清单"
    lines = [f"# SingBox_YJ v{version}", "", f"- 应用版本：{version}（versionCode {code}）",
             f"- APK 签名：{signing_label}",
             f"- DNS 增强模块：{prop['version']}（{prop['id']}）",
             f"- VPN 内核：{os.environ['CORE_VERSION']}（{os.environ['CORE_REF']}）",
             f"- Root 后端：AsteriskBOX {tag}（含独立 CLI 启动器、Root 动态库及辅助组件）",
             f"- 源码提交：{os.environ['GITHUB_SHA']}", "",
             "## APK 更新备注", "", notes["APK_NOTES"], "",
             "## 模块更新备注", "", notes["MODULE_NOTES"], "",
             "## 内核更新备注", "", notes["CORE_NOTES"], "",
             "## 下载文件及用途", "", "| 文件 | 用途 |", "| --- | --- |"]
    lines += [f"| `{name}` | {desc} |".replace("\\`", "`") for name, desc in descriptions.items()]
    lines += ["", "普通用户直接安装对应 APK；模块仅在需要 DNS 增强时安装。内核附件用于开发、构建及复用。", "",
              "APK 未套 ZIP；模块 ZIP 和 Root 后端资源包各自独立。", "",
              "本次发布通过构建、签名及文件校验；真机兼容性以实际测试结果为准。", ""]
    if debug_signing:
        lines += ["## 临时 Debug 签名说明", "",
                  "此版本按要求使用 Android Debug 签名，而非长期生产签名；APK 仍为 Release 构建。",
                  "此签名不保证与以往 Debug 构建或未来正式签名一致。若签名不一致，更新前请备份配置并卸载旧版；不建议作为长期生产分发方案。", ""]
    (ROOT / "release-notes.md").write_text("\n".join(lines), encoding="utf-8")
    require(len(descriptions) == 11, "Unexpected number of release assets")

if __name__ == "__main__":
    require(len(sys.argv) == 2 and sys.argv[1] in ("preflight", "collect"), "Specify preflight or collect")
    (preflight if sys.argv[1] == "preflight" else collect)()
