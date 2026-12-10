# YJ-Network

**语言 / Language：简体中文 | [English](README_EN.md)**

YJ-Network 是一个基于 sing-box 内核、以官方 sing-box-for-android（SFA）为基础独立维护的 Android 客户端。它不是 SagerNet 官方应用。

YJ-Network 保留 SFA 原有的配置管理、配置文件、订阅、代理组和 Android VPN 服务，在此基础上增加独立 Root 运行后端与订阅覆写引擎。项目的核心目标是扩展原有客户端能力，而不是替换原有 VPN 运行路径，也不改变 sing-box 原生配置格式。

## 1. 整体架构

### 与原版 SFA 的关系

| 功能领域 | 原版 SFA 基础能力 | YJ-Network 扩展 |
| --- | --- | --- |
| Android 客户端 | Material 3 界面、配置管理和服务控制 | YJ 品牌及 Root、订阅覆写等扩展页面 |
| 配置格式 | sing-box 原生 JSON | 保持原生格式，增加经过验证的覆写流程 |
| 配置与订阅 | 本地配置、远程订阅和导入 | 按配置独立设置覆写模式、原始订阅备份及回滚 |
| VPN 运行环境 | Android VpnService 和 SFA 原有 libbox 集成 | 原样保留，仍作为普通 VPN 模式 |
| Root 运行环境 | 不包含本项目所集成的这套 Root 后端 | 独立 Root 服务、AsteriskBOX 守护进程、Root CLI 内核及网络辅助程序 |
| 更新与组件 | 官方发行体系 | YJ 自有应用发行，以及独立版本化的内核和模块组件 |

### 两套独立的运行路径

YJ-Network 将原版 VPN 运行环境与新增 Root 运行环境分开维护：

~~~text
                         YJ-Network
                              |
                 共享 UI / 配置文件 / 配置管理
                       /              \
                      /                \
                 VPN 模式            Root 模式
                    |                   |
            Android VpnService      Root 服务 / 会话
                    |                   |
             原版 SFA libbox        asteriskd 守护进程
                    |              /      |       \
                sing-box VPN    Root CLI  辅助程序  网络路由
                    |              |        |
             Android VPN 接口   sing-box  Linux 网络栈
~~~

- **VPN 模式**：继续使用上游 SFA 的 VpnService 和 VPN libbox 集成。
- **Root 模式**：使用 Root 权限和 AsteriskBOX 原生后端管理系统网络，不通过 Android VPN 虚拟网卡转发流量。
- VPN libbox 与 Root CLI 是两个独立构建组件。Root CLI 不会替换原有 VPN AAR，因此 Root 专用改动不应要求替换 VPN 运行核心。
- 两种模式以原有 sing-box 配置文件、出站、代理组、DNS 和路由配置为基础。Root 模式在需要时会准备独立的运行时配置副本。

这种隔离方式旨在避免 Root 模式故障直接影响原有 VPN 路径。但这不代表每一种 Root 转发模式都支持配置文件中的所有选项；遇到不兼容组合时应明确拒绝，而不是静默删减配置。

## 2. Root 后端

YJ-Network 增加了基于 GPL 许可的 [AsteriskBOX](https://github.com/Asterisk4Magisk/AsteriskBOX) 架构的 Root 运行环境。当前集成以 AsteriskBOX v1.2.4 为基础，使用 asteriskd 守护进程、独立构建的 Root CLI 核心，以及所需的原生网络辅助程序。

Root 模式需要可正常工作的 Root 环境。**Root 后端本身不要求 LSPosed，也不要求安装 AsteriskEnhance。** 独立的 SingBox YJ Enhance DNS 模块属于另一项扩展，具体以模块说明为准。

### Root 运行结构

~~~text
YJ-Network
    |
    v
Root 服务 / Binder 会话
    |
    v
asteriskd 守护进程
    |
    +-- Root sing-box CLI
    |
    +-- hev-socks5-tunnel（TUN2SOCKS）
    |
    +-- bpf2socks（BPF2SOCKS）
    |
    v
Linux 路由、网络接口与数据包处理
~~~

守护进程负责 Root 核心和辅助程序的生命周期、路由资源、就绪状态检查及清理。应用通过本地认证 API 获取服务状态、日志和代理组操作。系统网络资源同一时间只能由一个 Root 守护进程管理，不应同时运行多个 Root supervisor。

### Root 运行模式

| 模式 | 实现方式 | 说明 |
| --- | --- | --- |
| **Root TUN** | sing-box 原生 TUN inbound | 使用核心 TUN 协议栈、auto_route 和 auto_redirect。 |
| **Root TPROXY** | sing-box TPROXY inbound + 守护进程透明路由 | 通过 Linux 透明代理规则接管流量。 |
| **Root TUN2SOCKS** | hev-socks5-tunnel + 本地 SOCKS inbound | 建立 TUN 接口，再将流量转发到本地 SOCKS 监听端口。 |
| **Root eBPF** | sing-box 原生 eBPF inbound | 需要设备内核提供兼容的 eBPF 支持。 |
| **Root BPF2SOCKS** | bpf2socks + 本地 SOCKS inbound | 使用 BPF 辅助程序将接管的流量转发到 SOCKS，需要兼容的内核支持。 |

普通 **VPN 模式**仍然独立保留，不属于上述五种 Root 模式。

### Root 核心与 ABI 隔离

Root 可执行环境与 Android VPN 使用的 libbox 并不是同一个库：

- 原版 SFA VPN AAR 继续负责 VpnService 和 Android API 客户端。
- Root 模式使用独立构建的 CLI 库，该库导出 AsteriskBOX 启动器需要的 AndroidBoxCLI_v1 接口。
- Root CLI 构建时启用 Clash API 支持，以兼容使用 experimental.clash_api 的配置。
- Root CLI AAR 和启动器独立打包，并通过带校验和的版本化组件 Release 复用。

这样可以避免用具有不同原生入口和运行约定的 Root CLI 库替换 VPN 库。

### 配置处理与兼容性

Root 模式会为选中的配置准备独立运行时副本。它会保留出站、代理组、DNS 和路由结构，并按所选转发模式调整接管入口及 Root 专用设置。仅仅启动 Root 模式，不会直接改写用户保存的原始配置文件。

部分配置具有转发模式专属限制：

- Root TUN 可以保留受支持的 TUN 接管策略。
- 如果切换到非 TUN Root 模式时，配置仍包含仅适用于 TUN 的接管字段，程序应拒绝切换并说明原因。
- Android VPN 的应用包名规则不能直接等同于 Root UID 规则；Root 模式应使用对应的应用分流设置。
- 当前集成按一个受管理的 TUN inbound 设计；冲突或不支持的 inbound 布局会被拒绝。
- eBPF 和 BPF2SOCKS 依赖设备内核能力，不会在失败时静默回退到其他模式。

**设备验证情况：**目前已在测试设备上确认 Root TUN 和 Root TPROXY 可用。TUN2SOCKS、eBPF 和 BPF2SOCKS 仍需针对不同设备及内核分别验证。TPROXY 和 TUN2SOCKS 要求 Android API 26 或更高版本；BPF2SOCKS 要求 Android API 33 或更高版本。

更多固定上游版本、构建细节、协议、兼容限制和验证建议见 [Root 后端文档](docs/root-backend.md)。

## 3. 订阅覆写引擎

YJ-Network 为远程 sing-box 订阅增加了明确的配置覆写流程。每个远程配置都可以独立选择覆写模式。默认模式为**保留原订阅**，已有配置和新导入配置都不会在升级后被静默覆写。

### 使用入口

**新建远程配置**

新建配置页面提供独立的 **Fetch & rewrite（获取并覆写）** 操作：

1. 输入配置名称和远程订阅地址。
2. 点击「获取并覆写」，下载服务商返回的订阅内容。
3. 应用内置星 v7 模板。
4. 使用内置 libbox 核心验证覆写结果。
5. 只有覆写和验证成功后，才允许使用该结果创建配置。

如果用户没有点击「获取并覆写」，订阅仍按默认的保留原订阅模式处理。通过该入口成功覆写并创建的配置，会保存为内置模式 A，供后续手动更新和定时更新使用。修改配置名称或订阅 URL 后，之前准备的覆写结果会失效，避免误用旧内容。

**已有远程配置**

每个远程配置的编辑页面提供独立的 **Subscription scripts（订阅脚本）** 页面，包含三种互斥模式：

| 模式 | 行为 |
| --- | --- |
| **保留原订阅** | 使用服务商返回的原始内容，不执行覆写。默认模式。 |
| **内置脚本 A — 星 v7** | 应用内置的无节点数据星 v7 模板。 |
| **自定义脚本 B** | 使用用户提供的声明式 JSON Merge Patch 脚本。 |

覆写模式和自定义脚本内容按配置独立保存。用户可以编辑、导入和导出自定义脚本，并查看最近执行时间及成功/失败状态。切回「保留原订阅」时，如果当前订阅 URL 对应的原始快照可用，就恢复该原始内容。

### 更新与验证流程

手动更新和后台定时更新共用同一套处理流程：

~~~text
获取服务商订阅
      |
      v
保存未修改的原始订阅快照
      |
      v
读取当前配置的覆写模式
      |
      +-- 保留原订阅 --> 原样使用服务商内容
      |
      +-- 内置 A -----> 应用星 v7 模板
      |
      +-- 自定义 B ---> 执行 JSON Merge Patch
      |
      v
使用 Libbox.checkConfig 验证最终配置
      |
      +-- 失败 --> 保留之前的有效配置并报告错误
      |
      v
提交原始快照和最终配置
      |
      v
若当前选中配置确实发生变化 --> 请求重载服务
~~~

关键行为：

- 原始服务商响应与最终生效配置分开保存。下一次覆写始终从原始订阅开始，不会拿上一次的覆写结果再次加工。
- 最终配置必须通过 Libbox.checkConfig 验证，才能替换当前有效配置。
- 下载、解析、脚本执行或验证失败时，不应覆盖之前的有效配置。
- 文件写入发生异常时，会尝试恢复之前的有效配置文件和原始快照。
- 只有当前正在使用的配置发生实际变化时，才请求服务重载。
- 手动更新和定时更新共用同一条流程，避免后台更新绕过用户选择的覆写模式。

需要说明：AtomicFile 保护的是单个文件写入。本流程涉及多个文件和配置元数据，因此**不等同于整个文件系统与数据库之间的断电原子事务**。

### 内置脚本 A — 星 v7

内置星 v7 模板面向 sing-box 1.15.0-alpha.17 配置格式，接收包含代理出站的原生 sing-box JSON，并根据服务商提供的节点生成模板所需的节点组。

主要处理包括：

- 为导入的代理节点增加配置专属前缀，降低节点标签冲突的概率。
- 保留受支持的代理出站配置，并处理受支持的 detour 引用。
- 根据节点名称填充全局和地区选择组、URLTest 自动测速组。
- 对没有匹配节点的地区组进行省略，并修正选择组默认选项。
- 保留模板中已确定的路由与规则集结构（21 条路由规则、25 个规则集）。

内置模板不包含服务商账号、订阅凭据或具体用户的节点数据。

### 自定义脚本 B — JSON Merge Patch v1

自定义 B **不是 JavaScript**，不会执行任意代码，而是使用受限制的声明式 JSON Merge Patch 解释器。

示例：

~~~json
{
  "version": 1,
  "patch": {
    "log": {
      "level": "warn"
    }
  }
}
~~~

处理规则：

- 对象采用递归合并。
- 数组整体替换目标数组。
- null 删除对应字段。
- 其他 JSON 值替换目标值。
- 脚本必须且只能包含受支持的 version 和 patch 字段，版本号为 1。

执行限制：

| 限制 / 能力 | 规则 |
| --- | --- |
| 脚本大小 | 最大 256 KiB |
| 输入及输出配置 | 各最大 4 MiB |
| JSON 嵌套深度 | 最大 64 层 |
| JavaScript / eval | 不支持 |
| Android API / Java Bridge | 不可访问 |
| Shell 执行 | 不可执行 |
| 任意文件系统访问 | 不可访问 |
| 网络访问 | 不可访问 |
| 反射 | 不可访问 |

覆写结果仍然是普通 sing-box 配置，因此它仍可启用 sing-box 本身支持的功能。请只使用可信来源的脚本。所有结果都必须通过原生 libbox 验证后才能生效。

### 测试状态、支持格式与当前限制

**设备测试状态：订阅覆写入口已完成真机测试并确认可用。**

当前覆写引擎接收**原生 sing-box JSON**。Clash YAML 直接转换以及节点分享链接解析不属于当前覆写流程。遇到不支持的输入格式或无效覆写结果时，会保留之前的有效配置并报告错误。

更多实现细节见 [订阅覆写设计](docs/SUBSCRIPTION_OVERRIDE_DESIGN.md) 和 [订阅脚本 v1 格式](docs/subscription-script-v1.md)。

## Debug 构建

Debug 工作流会优先从本仓库 Releases 恢复经过验证且版本匹配的 libbox.aar。如果不存在匹配核心，只构建缺失的库，并将合并版及各 ABI AAR 连同 SHA256SUMS 发布为永久核心组件 Release。标签记录准确的上游版本、Go/NDK 版本和绑定构建方案。仅修改应用时复用已发布的 VPN AAR。

独立 Root CLI 核心基于固定版本的 AndroidLibBoxLite 源码构建，并启用 Clash API；构建产物同样通过带校验和的版本化组件 Release 复用，不会替换 VPN AAR。核心组件 Release 不等同于应用更新 Release。arm64-v8a 和 universal Debug APK 分别上传，不使用 ZIP 再包装。无需上游项目的签名密钥。

## Enhance 模块独立发布

模块版本和 versionCode 定义在 scripts/build-yj-enhance.py。CI 会从永久组件 Release 恢复 singbox-yj-enhance.zip，并验证 SHA256SUMS、构建方案和模块元数据。只有缺少对应版本时才需要首次编译（或恢复匹配的缓存 ZIP）并发布。修改源码或构建方案必须提升模块版本和 versionCode；已发布组件不会被覆盖。

普通 Debug 构建只上传 APK。正式应用 Release 仍会附带同一份已验证模块 ZIP，并将其嵌入 APK，但不会重新构建模块。组件 Release 标记为 prerelease，不会取代最新应用 Release。

## 正式版发布

正式版发布需要明确授权：在 dev 分支运行 **Build APKs and publish official releases** 工作流，并设置 publish_release=true。设置稳定版应用版本号，并递增 version.properties 中的 VERSION_CODE。填写 apk_notes、module_notes、core_notes 三份更新说明；没有变化的组件也应明确标注。普通 Debug 推送不会发布应用正式版。

也可以使用明确授权的 dev 提交触发签名发布：提交信息以 [publish-release] 开头，并包含与版本号匹配的 release-notes/v<version>.json；仍需通过相同的签名与产物检查。

仓库 Actions Secrets 需要配置 RELEASE_KEYSTORE_BASE64（持久签名 keystore 的 Base64）和 RELEASE_LOCAL_PROPERTIES_BASE64（包含 KEYSTORE_PASS、ALIAS_NAME、ALIAS_PASS 的 Java properties 文件的 Base64）。不要将密钥或密码提交到仓库。后续更新应持续使用同一签名密钥。仅用于明确授权的临时测试发布时，可以使用 debug_signing=true 或 [publish-release-debug] 提交前缀。该方式使用 Android Debug 签名构建 Release 变体，跳过生产签名 Secrets，并在发布元数据及说明中标记签名类型。临时 Debug 密钥不保证后续升级兼容；更换签名证书前请备份配置。

正式 Release 必须包含两个独立签名 APK、可单独安装的 DNS 增强模块 ZIP、全部五个 libbox AAR、四 ABI Root 后端压缩包、版本元数据和 SHA256SUMS。发布说明应列出组件版本、改动和文件用途。任何构建、签名、校验或上传失败时，Release 草稿都不会发布。已发布的纯核心组件 Release 会保留供后续复用；新的核心组件 Release 不会取代最新应用 Release。

## 文档

- [Root 后端文档](docs/root-backend.md)
- [订阅覆写设计](docs/SUBSCRIPTION_OVERRIDE_DESIGN.md)
- [订阅脚本 v1 格式](docs/subscription-script-v1.md)
- [sing-box 官方文档](https://sing-box.sagernet.org/installation/clients/sfa/)

## 许可证

上游 LICENSE 文件保持完整保留，包括其关于衍生作品不得未经许可使用原应用名称或暗示与原应用存在关联的附加限制。YJ-Network 使用独立产品名称，并非 SagerNet 官方应用。

~~~text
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
~~~
