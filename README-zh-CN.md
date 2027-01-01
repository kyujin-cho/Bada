# Bada

[English](README.md) | [한국어](README-ko.md) | [日本語](README-ja.md) | 简体中文 | [繁體中文](README-zh-TW.md)

Bada 是一款 Android 应用，无需依赖 Google Play Services 实现底层协议，即可与 **Quick Share / Nearby Share** 设备互相收发文件。

Quick Share 包含在 Google Play Services 中，在缺少该服务或服务受限的设备上无法使用。使用 Bada 后，这类设备也可以与附近的 Galaxy、Pixel 和 Windows PC 收发文件。

以下情况需要使用 Bada：

- 使用 vivo、OPPO、Xiaomi、Huawei 国行手机等没有或无法使用 Quick Share 的设备时
- 使用未安装 Google 应用的第三方 ROM 时
- 希望对方无需额外安装应用，直接通过原有的 Quick Share 收发文件时

Bada 主要致力于与 Android Quick Share、macOS 上的 NearDrop 以及 Windows 上的 Quick Share 互通；由于各类设备的支持能力有限，AirDrop、AWDL、iPhone 设备发现以及与 Apple 生态的互通目前暂未纳入考虑。

<table>
  <tr>
    <td><img src="docs/assets/zh-CN/home.png" alt="Bada 主界面"></td>
    <td><img src="docs/assets/zh-CN/send.png" alt="Bada 发送面板"></td>
    <td><img src="docs/assets/zh-CN/accept.png" alt="Bada 接收文件提示"></td>
    <td><img src="docs/assets/zh-CN/settings.png" alt="Bada 设置界面"></td>
  </tr>
</table>

## 功能特性

- 通过同一局域网下的共享 Wi-Fi 或 Wi-Fi Direct 通道，接收来自附近原生 Quick Share 发送端的文件，并保存到系统下载目录或在应用中指定的文件夹。
- 在主界面的 **接收文件** 中提供三种接收模式：**打开时**、**扫描时** 和 **始终**。
- 点击顶部栏的 **扫描二维码** 图标，扫描 Pixel 或 Galaxy 手机显示的 Quick Share 二维码即可接收文件。
- 通过 Android 系统分享面板，经由同一局域网下的共享 Wi-Fi 或 Wi-Fi Direct 通道向原生 Quick Share 设备发送文件。
- 支持发送从其他应用分享的链接和文本：完整的 http(s) 链接会作为接收端可直接打开的 URL 发送，其余内容则作为纯文本发送。
- 通过应用内的 **发送文件夹** 按钮发送整个文件夹，并在接收端保留原有目录结构。
- 提供与 Quick Share 一致的 4 位确认码核对流程。
- 可在 **Quick Share 广播名称** 中自定义向发送端展示的设备名称。
- 提供系统快捷设置磁贴，一键即可开启接收。
- 在 **设置** > **主题** 中提供两套主题：**Bada** 和 **Material 3 Expressive**。在 Android 12 及以上版本中，开启 **壁纸颜色** 可让应用配色跟随壁纸自动适配。
- 支持英语、韩语、日语、简体中文、繁体中文和俄语。

## 安装

Bada 支持 Android 7.0 及以上版本（`minSdk = 24`）。

### 下载预构建 APK

普通用户可以从 [GitHub Releases 页面](https://github.com/kyujin-cho/Bada/releases) 安装已签名的正式版 APK。

1. 打开最新版本页面并下载 `.apk` 安装包。
2. 如 Android 弹出提示，请允许浏览器或文件管理器安装未知来源的应用。Google 的 Android 帮助页面 [从其他来源下载应用](https://support.google.com/android/answer/9457058?hl=en) 介绍了系统标准操作步骤。
3. 打开下载的 APK 文件并确认安装。

### 从源码构建

贡献者和开发者可以自行构建并侧载调试版 APK：

```bash
./gradlew :app:assembleGithubDebug
adb install -r app/build/outputs/apk/github/debug/app-github-debug.apk
```

环境要求：

- JDK 17 与 Android SDK。
- 开启 Wi-Fi 和蓝牙以获得最佳互通体验。

调试版包名为 `dev.bluehouse.bada.debug`，正式版包名为 `dev.bluehouse.bada`。

`:app` 包含两个共用同一包名的分发变体：`github`（发布在 GitHub Releases 上的 APK，也是上述命令构建的版本）和 `fdroid`（供 F-Droid 从源码编译的版本）。如需构建 F-Droid 变体，请运行 `./gradlew :app:assembleFdroidDebug`，生成的调试版 APK 路径为 `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`。

## 使用指南

### 接收

1. 打开 Bada 并授予所需权限。
2. 在主界面的 **接收文件** 中选择一种模式：
   - **打开时**：仅在 Bada 处于打开状态时允许附近所有人向你分享。离开 Bada 几秒后将停止接收，但已经开始的传输仍会继续完成。
   - **扫描时**：仅当附近有设备通过蓝牙进行扫描时，Bada 才会对外可见。
   - **始终**：即使附近没有设备正在扫描，手机也会在 Wi-Fi 上保持可见状态。
3. 接收服务运行时，常驻通知会显示 Bada 当前用于接收的 Wi-Fi 网络。
4. 发送端发起传输后，核对确认码并点击 **接受**；点击 **拒绝** 则可拒收。

接收的文件默认保存在系统下载文件夹中。你可以在 **设置** > **接收文件保存位置** 中更改保存目录。

点击顶部栏的电源图标（**关闭 Bada**）可彻底停止接收，点击 **开启 Bada** 即可重新开启。

### 通过二维码接收

1. 在作为发送端的 Pixel 或 Galaxy 手机上，打开 Quick Share 的二维码。
2. 在 Bada 中点击顶部栏的 **扫描二维码** 图标，将摄像头对准该二维码。

### 发送

1. 在任意 Android 应用中分享文件、链接或文本并选择 **通过 Quick Share 发送**，或者直接打开 Bada 并点击 **发送文件**。
2. 等待附近设备出现后点击目标设备，核对确认码，等待对方接受。

在 Bada 中使用 **发送文件夹** 可以发送整个文件夹，并在接收端保留目录结构。发送面板中的 **显示二维码** 会生成一个二维码和链接，接收方可扫码或打开链接进行接收。

## 兼容性

| 对端设备 | 当前支持情况 |
| --- | --- |
| Pixel / GMS 设备上的原生 Android Quick Share | 支持发送与接收，涵盖同一局域网共享 Wi-Fi 模式以及无需连接同一 Wi-Fi 的 Wi-Fi Direct 模式。BLE 辅助发现与引导流程详见原生 Android 互通测试手册。 |
| 三星原生 Quick Share / One UI | 支持发送与接收，涵盖同一局域网共享 Wi-Fi 模式以及无需连接同一 Wi-Fi 的 Wi-Fi Direct 模式。近期测试还验证了向 Galaxy S26 Ultra 和 Z Fold 7 进行 BLE GATT 引导；在解读较为杂乱的 GATT 日志前，请先阅读下文关于三星设备的说明。 |
| macOS 上的 NearDrop | 未测试 |
| Windows 上的 Quick Share | 已确认可在 vivo X300 Ultra 与 Windows 11 台式机（ASRock X870E Nova WiFi 主板）之间正常工作。其他 PC 与网络环境尚未测试。 |

网络说明：

- 同一局域网共享 Wi-Fi 模式要求设备处于同一个 SSID / VLAN，且网络允许 mDNS 组播。
- Wi-Fi Direct 模式用于跨局域网的 Quick Share 传输路径：两台设备无需连接到同一个 Wi-Fi 网络，而是先通过附近发现与引导建立连接，再经由 Wi-Fi 直连完成传输。
- 访客 Wi-Fi、客户端隔离、跨路由 VLAN 或企业级组播过滤可能会导致设备无法相互发现。
- 面向用户的流程中刻意不提供 Bluetooth Classic / RFCOMM 传输方式。

## 权限说明

Bada 仅请求与文件接收、设备发现、传输状态展示以及应用自身更新流程相关的权限：

- **附近 Wi-Fi 设备**：用于在局域网内发现和广播 Quick Share 设备。
- **蓝牙广播与扫描**：用于发送和监听附近 Quick Share 发现流程所需的 BLE 信号。
- **蓝牙连接**：用于建立 BLE 直连，以及读取附近发现所需的蓝牙适配器状态。
- **通知**：用于显示前台接收服务状态、传入传输确认提示和传输进度。
- **旧版 Android 上的位置信息**：Android 11 及更低版本将 BLE 扫描结果及部分 Wi-Fi API 归入位置权限管理。Bada 不会使用你的实际地理位置。
- **忽略电池优化**：可选，但在后台管控较严的厂商系统上有助于防止前台服务被强行中止。
- **相机**：仅用于扫描二维码，可选。
- **全屏通知**（可选）：允许在收到传输请求时，在其他应用上方和锁屏界面直接弹出确认码。未授予时，提示将以普通通知形式送达。
- **安装未知应用**（`REQUEST_INSTALL_PACKAGES`，仅限 GitHub 版本）：允许应用内自更新功能安装从 GitHub Releases 下载的新版 Bada APK；安装时系统仍会弹出确认对话框，且该权限由用户自主选择是否授予。

应用清单中还声明了 NFC、通讯录和电话号码权限，用于仍在开发中且已在应用内隐藏的名片交换功能。Bada 不会请求访问通讯录或电话号码。

GitHub 版本还会在后台每 6 小时轮询一次 GitHub Releases，以便在有新版本时提醒你；你可以在 **设置** 中关闭 **自动检查更新** 开关来停用此功能。F-Droid 版本通过 F-Droid 获取更新：它不会自行下载或安装 APK，不请求 `REQUEST_INSTALL_PACKAGES` 权限，且默认关闭 GitHub 更新检查，除非你手动开启该开关。

## 故障排查

- 如果搜索不到任何设备，请先确保两台设备连接到同一个 Wi-Fi 网络，并关闭访客网络或客户端隔离。
- 如果原生 Android 发送端看不到 Bada，请打开 Bada 并将 **接收文件** 设为 **始终**。
- 如果熄屏后接收中断，请在 **设置** > **后台活动** 中关闭针对 Bada 的电池优化。
- 如果三星设备日志中出现 `No handler registered`，请先确认发送端或接收端界面是否仍在继续推进，不要直接将其判定为失败。
- 如果在 vivo / OriginOS / Funtouch OS 设备上安装卡住，可能是厂商安全弹窗正在等待手动确认。
- 如果找不到已接收的文件，请检查所选的保存文件夹，并确认传输状态是否已变为 **已完成**。

## 项目文档

- [架构文档](docs/architecture.md)：模块结构图与协议代码阅读指南。
- [原生 Android 互通测试手册](docs/testing/interop-stock-quick-share-android.md)
- [二维码接收互通测试手册](docs/testing/interop-qr-receive.md)
- [macOS NearDrop 互通测试手册](docs/testing/interop-neardrop-macos.md)
- [正式版构建说明](docs/release.md)
- [调研笔记](docs/research/)
- [AI 代理与贡献者指南](AGENTS.md)

## 构建与测试

```bash
./gradlew :app:assembleGithubDebug :app:assembleFdroidDebug
./gradlew :app:testGithubDebugUnitTest :app:testFdroidDebugUnitTest
./gradlew :core-protocol:test
./gradlew staticAnalysis
./gradlew check
```

核心协议模块采用纯 Kotlin / JVM 实现，刻意不包含任何 `android.*` 依赖；与 Android 相关的设备发现、后台服务和界面代码位于独立模块中。模块结构图与协议代码阅读指南请参阅 [架构文档](docs/architecture.md)。

## 参考资料

- 协议规范：<https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md>
- NearDrop 源码：<https://github.com/grishka/NearDrop>
- Google UKEY2 握手规范：<https://github.com/google/ukey2>

## 许可证

Bada 是自由软件：你可以依据自由软件基金会发布的 [GNU 通用公共许可证](LICENSE)（第 3 版，或由你选择的任何更高版本，即 `GPL-3.0-or-later`）条款对其进行再分发和修改。本软件不提供任何担保，详情请参阅许可证全文。

部分文件源自其他项目，并保留其原始许可证：位于 `core-protocol/src/main/proto/` 下的 Google Protocol Buffers 定义文件以及 Gradle 包装脚本采用 Apache License 2.0，具体见各文件头部声明。F-Droid 版本内置了 Roboto Flex 字体（位于 `app/src/fdroid/res/font/`，是由 `scripts/generate-roboto-flex-statics.sh` 基于 [googlefonts/roboto-flex](https://github.com/googlefonts/roboto-flex) 3.200 版本生成的静态字重文件），该字体采用 SIL Open Font License 1.1 许可，详见 [`licenses/RobotoFlex-OFL.txt`](licenses/RobotoFlex-OFL.txt)。GitHub 版本不内置字体文件，而是在运行时从 Google Play Services 加载 Google Sans Flex。
