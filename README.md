# Bada

English | [한국어](README-ko.md) | [日本語](README-ja.md) | [简体中文](README-zh-CN.md) | [繁體中文](README-zh-TW.md)

Bada is an Android app for sending and receiving files with **Quick
Share / Nearby Share** peers without using Google Play Services for the
protocol implementation.

Quick Share is bundled with Google Play Services, so it cannot be used on
devices where the service is missing or restricted. With Bada, you can still
send and receive files with nearby Galaxy, Pixel, and Windows PC peers on
those devices.

You need Bada when:

- You use a device where Quick Share is missing or unavailable, such as a
  Chinese-market smartphone from vivo, OPPO, Xiaomi, or Huawei.
- You use a custom ROM without Google apps installed.
- You want to send and receive files using Quick Share as it is, without the
  other person needing to install a separate app.

It primarily targets interop with Android Quick Share, NearDrop on macOS, and
Quick Share on Windows; because of limits on what a wide range of devices can
support, AirDrop, AWDL, iPhone discovery, and Apple-side interop are not being
considered yet.

<table>
  <tr>
    <td><img src="docs/assets/en/home.png" alt="Bada home screen"></td>
    <td><img src="docs/assets/en/send.png" alt="Bada send sheet"></td>
    <td><img src="docs/assets/en/accept.png" alt="Bada incoming transfer prompt"></td>
    <td><img src="docs/assets/en/settings.png" alt="Bada settings"></td>
  </tr>
</table>

## What It Does

- Receives files from nearby stock Quick Share senders over same-LAN shared
  Wi-Fi and Wi-Fi Direct paths, then saves them to Downloads or to a folder you
  choose in the app.
- Offers three receive modes on the home screen under **Receive files**:
  **While open**, **On scan**, and **Always**.
- Receives files by scanning the Quick Share QR code that a Pixel or Galaxy
  phone shows, using the **Scan QR code** icon in the top bar.
- Sends files from Android's system share sheet to stock Quick Share peers over
  same-LAN shared Wi-Fi and Wi-Fi Direct paths.
- Sends links and text shared from another app: a whole http(s) link is sent as
  a URL the receiver can open, and anything else is sent as plain text.
- Sends folders from the app's **Send folder** button while preserving the
  folder layout on the receiver.
- Shows the same 4-digit confirmation PIN flow users expect from Quick Share.
- Lets you choose the device name shown to senders under **Advertised Quick
  Share name**.
- Includes a Quick Settings tile that starts receiving with one tap.
- Provides two themes under **Settings** > **Theme**: **Bada** and **Material 3
  Expressive**. On Android 12 and later, **Wallpaper colors** matches the app's
  colors to the wallpaper.
- Supports English, Korean, Japanese, Simplified Chinese, Traditional Chinese,
  and Russian.

## Install

Bada supports Android 7.0 or newer (`minSdk = 24`).

### Download a pre-built APK

End users can install the signed release APK from the
[GitHub Releases page](https://github.com/kyujin-cho/Bada/releases).

1. Open the latest release and download the `.apk` asset.
2. If Android prompts for it, allow your browser or file manager to install
   apps from unknown sources. Google's Android help page for
   [downloading apps from other sources](https://support.google.com/android/answer/9457058?hl=en)
   covers the stock flow.
3. Open the downloaded APK and confirm the install prompt.

### Build from source

Contributors and developers can build and sideload the debug APK:

```bash
./gradlew :app:assembleGithubDebug
adb install -r app/build/outputs/apk/github/debug/app-github-debug.apk
```

Requirements:

- JDK 17 and an Android SDK.
- Wi-Fi and Bluetooth enabled for the best interop coverage.

The debug package id is `dev.bluehouse.bada.debug`; release builds use
`dev.bluehouse.bada`.

`:app` has two distribution flavors that share the same package id: `github`
(the APK published on GitHub Releases, and the one the commands above build)
and `fdroid` (the build F-Droid compiles from source). Use
`./gradlew :app:assembleFdroidDebug` for the F-Droid flavor; its debug APK is
`app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`.

## Use It

### Receive

1. Open Bada and grant the requested permissions.
2. Choose a mode under **Receive files** on the home screen:
   - **While open**: everyone nearby can share with you while Bada is open.
     Receiving stops a few seconds after you leave Bada, and a transfer that is
     already running still finishes.
   - **On scan**: Bada becomes visible only while a nearby device is scanning
     over Bluetooth.
   - **Always**: the phone stays visible on Wi-Fi even when no nearby device is
     scanning.
3. While the receiver runs, a persistent notification shows the Wi-Fi network
   Bada is receiving on.
4. When a sender starts a transfer, compare the PIN and tap **Accept**.
   **Reject** declines it.

Received files go to the system Downloads folder by default. Another folder can
be chosen under **Settings** > **Save received files to**.

The power icon in the top bar (**Turn Bada off**) stops receiving entirely.
**Turn Bada on** brings it back.

### Receive with a QR code

1. On the sending Pixel or Galaxy phone, open Quick Share's QR code.
2. In Bada, tap the **Scan QR code** icon in the top bar and point the camera
   at the code.

### Send

1. Share a file, link, or text from any Android app and choose **Send via Quick
   Share**, or open Bada and tap **Send files**.
2. Wait for a nearby device to appear, tap it, compare the PIN, and wait for
   the other side to accept.

**Send folder** in Bada sends a whole folder and keeps its layout on the
receiver. **Show QR** on the send sheet shows a QR code and a link that the
recipient can scan or open.

## Compatibility

| Peer | Current expectation |
| --- | --- |
| Stock Android Quick Share on Pixel / GMS devices | Supported for both sending and receiving in same-LAN shared Wi-Fi mode and Wi-Fi Direct mode, where the devices do not need to be on the same Wi-Fi network. BLE-assisted discovery/bootstrap is covered by the stock Android runbook. |
| Stock Samsung Quick Share / One UI | Supported for both sending and receiving in same-LAN shared Wi-Fi mode and Wi-Fi Direct mode, where the devices do not need to be on the same Wi-Fi network. Recent testing also validated BLE GATT bootstrap into a Galaxy S26 Ultra and Z Fold 7; read the Samsung note below before interpreting noisy GATT logs. |
| NearDrop on macOS | Not tested |
| Quick Share on Windows | Confirmed working between a vivo X300 Ultra and a Windows 11 desktop PC (ASRock X870E Nova WiFi motherboard). Other PCs and network setups are not tested. |

Networking notes:

- Same-LAN shared Wi-Fi mode means the same SSID/VLAN with mDNS multicast
  allowed.
- Wi-Fi Direct mode covers the off-LAN Quick Share path: both devices do not
  have to be connected to the same Wi-Fi network, because they use nearby
  discovery/bootstrap and then transfer over a direct Wi-Fi link.
- Guest Wi-Fi, client isolation, routed VLANs, or enterprise multicast
  filtering can make peers disappear.
- Bluetooth Classic/RFCOMM is intentionally not exposed in user-facing flows.

## Permissions

Bada asks for permissions tied to receiving, discovery, transfer visibility,
and its own update flow:

- **Nearby Wi-Fi devices**: discovers and advertises Quick Share peers on the
  local network.
- **Bluetooth advertise / scan**: sends and listens for BLE pulses used by
  nearby Quick Share discovery.
- **Bluetooth connect**: opens BLE direct links and reads Bluetooth adapter
  state needed by nearby discovery.
- **Notifications**: shows the foreground receiver, incoming consent prompts,
  and transfer progress.
- **Location on older Android versions**: Android 11 and lower route BLE scan
  results and some Wi-Fi APIs through location permissions. Bada does not
  use physical location.
- **Battery optimization exemption**: optional, but useful on OEM builds that
  aggressively stop background foreground services.
- **Camera**: used only by the QR scanner. Optional.
- **Full-screen notifications** (optional): lets an incoming transfer show its
  PIN over other apps and on the lock screen. Without it the prompt arrives as
  a notification.
- **Install unknown apps** (`REQUEST_INSTALL_PACKAGES`, GitHub build only):
  lets the in-app self-update install a newer Bada APK downloaded from GitHub
  releases; the system still shows its own confirm dialog, and the grant is
  opt-in.

The manifest also declares NFC, contacts, and phone number permissions for a
name card exchange that is still in development and hidden in the app. Bada
does not ask for contacts or phone number access.

The GitHub build also polls GitHub releases every 6 hours in the background to
notify you of new versions; this can be turned off with the **Automatic update
check** toggle in **Settings**. The F-Droid build gets its updates through
F-Droid: it never downloads or installs an APK itself, does not request
`REQUEST_INSTALL_PACKAGES`, and keeps the GitHub check off until you turn the
toggle on.

## Troubleshooting

- If no peers appear, first put both devices on the same Wi-Fi network and
  disable guest/client isolation.
- If a stock Android sender cannot see Bada, open Bada and set **Receive
  files** to **Always**.
- If receiving stops when the screen is off, turn off battery optimization for
  Bada under **Settings** > **Background activity**.
- If Samsung logs show `No handler registered`, check whether the sender or
  receiver UI is still progressing before treating it as a failure.
- If installs stall on vivo / OriginOS / Funtouch OS, the vendor security
  prompt may be waiting for manual approval.
- If received files are missing, check the selected save folder and whether the
  transfer reached **Completed**.

## Project Docs

- [Architecture](docs/architecture.md): module map and protocol reading guide.
- [Stock Android interop runbook](docs/testing/interop-stock-quick-share-android.md)
- [QR receive interop runbook](docs/testing/interop-qr-receive.md)
- [NearDrop macOS interop runbook](docs/testing/interop-neardrop-macos.md)
- [Release builds](docs/release.md)
- [Research notes](docs/research/)
- [Agent/contributor guidance](AGENTS.md)

## Build And Test

```bash
./gradlew :app:assembleGithubDebug :app:assembleFdroidDebug
./gradlew :app:testGithubDebugUnitTest :app:testFdroidDebugUnitTest
./gradlew :core-protocol:test
./gradlew staticAnalysis
./gradlew check
```

The core protocol module is pure Kotlin/JVM and intentionally has no
`android.*` imports; Android-specific discovery, services, and UI live in
separate modules. See [Architecture](docs/architecture.md) for the module map
and protocol reading guide.

## Reference Material

- Protocol spec: <https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md>
- NearDrop source: <https://github.com/grishka/NearDrop>
- Google's UKEY2 handshake spec: <https://github.com/google/ukey2>

## License

Bada is free software: you can redistribute it and/or modify it under the
terms of the [GNU General Public License](LICENSE), version 3 or (at your
option) any later version (`GPL-3.0-or-later`). It comes with no warranty;
see the license for details.

Some files come from other projects and keep their original license: the
Google protocol buffer definitions under `core-protocol/src/main/proto/` and
the Gradle wrapper scripts are under the Apache License 2.0, as stated in
their headers. The F-Droid build bundles the Roboto Flex font
(`app/src/fdroid/res/font/`, static instances of the
[googlefonts/roboto-flex](https://github.com/googlefonts/roboto-flex) 3.200
release made by `scripts/generate-roboto-flex-statics.sh`), which is under the
SIL Open Font License 1.1; see
[`licenses/RobotoFlex-OFL.txt`](licenses/RobotoFlex-OFL.txt). The GitHub build
does not ship a font file: it loads Google Sans Flex from Google Play
Services at run time.
