# Bada

[English](README.md) | [한국어](README-ko.md) | [日本語](README-ja.md) | [简体中文](README-zh-CN.md) | 繁體中文

Bada 是一款 Android 應用程式，無須依賴 Google Play Services 來實作通訊協定，即可與 **Quick Share / Nearby Share** 裝置互相傳送與接收檔案。

Quick Share 包含於 Google Play Services 中，因此在缺少該服務或服務受限的裝置上無法使用。透過 Bada，即使在這類裝置上，也能與附近的 Galaxy、Pixel 及 Windows PC 互傳檔案。

以下情況會需要使用 Bada：

- 使用 vivo、OPPO、Xiaomi、Huawei 中國內銷版智慧型手機等沒有或無法使用 Quick Share 的裝置時
- 使用未安裝 Google 應用程式的自訂 ROM 時
- 希望對方無須另外安裝應用程式，即可直接透過原有的 Quick Share 互傳檔案時

Bada 的主要目標是與 Android Quick Share、macOS 上的 NearDrop 以及 Windows 上的 Quick Share 互通，而由於各種裝置在支援能力上有所限制，目前尚未考慮 AirDrop、AWDL、iPhone 裝置探索與 Apple 端互通。

<table>
  <tr>
    <td><img src="docs/assets/zh-TW/home.png" alt="Bada 主畫面"></td>
    <td><img src="docs/assets/zh-TW/send.png" alt="Bada 傳送介面"></td>
    <td><img src="docs/assets/zh-TW/accept.png" alt="Bada 接收確認提示"></td>
    <td><img src="docs/assets/zh-TW/settings.png" alt="Bada 設定畫面"></td>
  </tr>
</table>

## 主要功能

- 透過同區域網路的共用 Wi-Fi 與 Wi-Fi Direct 路徑，從鄰近的原生 Quick Share 傳送端接收檔案，並儲存至「下載」資料夾或您在應用程式中指定的資料夾。
- 在主畫面的**接收檔案**區塊提供三種接收模式：**開啟時**、**掃描時**與**一律**。
- 透過頂端工具列的**掃描 QR code** 圖示，掃描 Pixel 或 Galaxy 手機顯示的 Quick Share QR code 來接收檔案。
- 透過同區域網路的共用 Wi-Fi 與 Wi-Fi Direct 路徑，從 Android 系統分享選單將檔案傳送給原生 Quick Share 裝置。
- 傳送從其他應用程式分享的連結與文字：完整的 http(s) 連結會以接收端可直接開啟的 URL 形式傳送，其餘內容則以純文字傳送。
- 透過應用程式內的**傳送資料夾**按鈕傳送整個資料夾，並在接收端保留原有的資料夾結構。
- 提供與 Quick Share 相同的 4 位數確認 PIN 碼驗證流程。
- 可在 **Quick Share 顯示名稱**中自訂向傳送端顯示的裝置名稱。
- 內建快速設定圖塊，輕點一下即可開始接收。
- 在**設定** > **主題**中提供兩種主題：**Bada** 與 **Material 3 Expressive**。在 Android 12 以上版本，開啟**桌布顏色**即可讓應用程式配色配合桌布調整。
- 支援英文、韓文、日文、簡體中文、繁體中文與俄文。

## 安裝方式

Bada 支援 Android 7.0 以上版本（`minSdk = 24`）。

### 下載預先建置的 APK

一般使用者可從 [GitHub Releases 頁面](https://github.com/kyujin-cho/Bada/releases) 安裝已簽署的正式版 APK。

1. 開啟最新版本並下載 `.apk` 檔案。
2. 若 Android 跳出提示，請允許瀏覽器或檔案管理員安裝來自不明來源的應用程式。原生安裝流程可參考 Google 的 Android 說明頁面：[從其他來源下載應用程式](https://support.google.com/android/answer/9457058?hl=en)。
3. 開啟下載完成的 APK 並確認安裝提示。

### 從原始碼建置

貢獻者與開發人員可以自行建置並側載偵錯版 APK：

```bash
./gradlew :app:assembleGithubDebug
adb install -r app/build/outputs/apk/github/debug/app-github-debug.apk
```

環境需求：

- JDK 17 與 Android SDK。
- 開啟 Wi-Fi 與藍牙以獲得最完整的互通支援。

偵錯版的套件 ID 為 `dev.bluehouse.bada.debug`；正式版則使用 `dev.bluehouse.bada`。

`:app` 有兩種共用相同套件 ID 的發行版本：`github`（發布於 GitHub Releases 的 APK，即上述指令所建置的版本）與 `fdroid`（由 F-Droid 從原始碼編譯的版本）。若要建置 F-Droid 版本，請執行 `./gradlew :app:assembleFdroidDebug`，其偵錯版 APK 位於 `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`。

## 使用方式

### 接收

1. 開啟 Bada 並授予所需的權限。
2. 在主畫面的**接收檔案**區塊中選擇模式：
   - **開啟時**：只要 Bada 處於開啟狀態，附近的任何人皆可向您分享檔案。離開 Bada 數秒後即會停止接收，但進行中的傳輸仍會繼續完成。
   - **掃描時**：僅在附近裝置透過藍牙進行掃描時，Bada 才會處於可探索狀態。
   - **一律**：即使附近沒有裝置在掃描，手機在 Wi-Fi 上仍會持續保持可探索狀態。
3. 接收功能運作期間，系統會顯示常駐通知，標示 Bada 目前正在接收檔案的 Wi-Fi 網路。
4. 當傳送端發起傳輸時，請核對 PIN 碼並點選**接受**；點選**拒絕**則可取消此次傳輸。

接收的檔案預設會儲存在系統的「下載」資料夾中，您也可以在**設定** > **接收檔案儲存位置**中指定其他資料夾。

點選頂端工具列的電源圖示（**關閉 Bada**）可完全停止接收；點選**開啟 Bada** 即可恢復。

### 透過 QR code 接收

1. 在傳送端的 Pixel 或 Galaxy 手機上，開啟 Quick Share 的 QR code。
2. 在 Bada 中點選頂端工具列的**掃描 QR code** 圖示，並將相機對準 QR code。

### 傳送

1. 從任何 Android 應用程式分享檔案、連結或文字，並選擇**透過 Quick Share 傳送**；或者開啟 Bada 後點選**傳送檔案**。
2. 等待附近裝置出現後點選該裝置，核對 PIN 碼並等待對方接受。

在 Bada 中使用**傳送資料夾**可傳送整個資料夾，並在接收端保留目錄結構。傳送介面上的**顯示 QR code** 則會顯示 QR code 與連結，供接收方掃描或直接開啟。

## 相容性

| 對象裝置 | 目前支援狀況 |
| --- | --- |
| Pixel / GMS 裝置上的原生 Android Quick Share | 支援同區域網路共用 Wi-Fi 模式與 Wi-Fi Direct 模式的傳送與接收，使用 Wi-Fi Direct 時雙方裝置無須連線至同一個 Wi-Fi 網路。BLE 輔助探索與啟動流程詳見原生 Android 測試手冊。 |
| 原生 Samsung Quick Share / One UI | 支援同區域網路共用 Wi-Fi 模式與 Wi-Fi Direct 模式的傳送與接收，使用 Wi-Fi Direct 時雙方裝置無須連線至同一個 Wi-Fi 網路。近期測試也已驗證與 Galaxy S26 Ultra 及 Z Fold 7 的 BLE GATT 啟動流程；在解讀大量 GATT 記錄檔前，請先閱讀下方關於 Samsung 的說明。 |
| macOS 上的 NearDrop | 尚未測試 |
| Windows 上的 Quick Share | 已確認可在 vivo X300 Ultra 與 Windows 11 桌上型電腦（ASRock X870E Nova WiFi 主機板）之間正常運作。其他電腦與網路環境尚未測試。 |

網路注意事項：

- 同區域網路共用 Wi-Fi 模式指雙方位於同一個 SSID 或 VLAN，且網路允許 mDNS 多點傳送。
- Wi-Fi Direct 模式適用於非同區域網路的 Quick Share 傳輸路徑：兩台裝置無須連線至同一個 Wi-Fi 網路，雙方會先進行鄰近探索與啟動程序，再透過 Wi-Fi 直連進行傳輸。
- 訪客 Wi-Fi、用戶端隔離、跨路由 VLAN 或企業級多點傳送過濾，都可能導致無法找到對方裝置。
- 本應用程式刻意不在使用者介面流程中提供 Bluetooth Classic / RFCOMM 傳輸路徑。

## 權限說明

Bada 要求的權限皆用於檔案接收、裝置探索、傳輸狀態顯示，以及應用程式自身的更新流程：

- **鄰近的 Wi-Fi 裝置**：在區域網路上探索與廣播 Quick Share 裝置。
- **藍牙廣播與掃描**：傳送與監聽鄰近 Quick Share 探索所使用的 BLE 訊號。
- **藍牙連線**：建立 BLE 直連通道，並讀取鄰近探索所需的藍牙介面卡狀態。
- **通知**：顯示前景接收服務狀態、接收確認提示與傳輸進度。
- **舊版 Android 的位置權限**：Android 11 以下版本會將 BLE 掃描結果與部分 Wi-Fi API 歸類在位置權限之下。Bada 不會存取您的實際地理位置。
- **電池最佳化例外**：選用項目，但在會積極終止背景前景服務的手機廠商系統上相當有用。
- **相機**：僅供 QR code 掃描器使用，為選用項目。
- **全螢幕通知**（選用）：讓接收確認的 PIN 碼畫面能顯示在其他應用程式上方及鎖定畫面上。若未授予此權限，接收提示將改以一般通知顯示。
- **安裝未知的應用程式**（`REQUEST_INSTALL_PACKAGES`，僅限 GitHub 版本）：讓應用程式內的自我更新功能可安裝從 GitHub Releases 下載的新版 Bada APK；系統仍會顯示安裝確認對話框，且此權限為使用者自主開啟。

應用程式資訊清單中也宣告了 NFC、聯絡人與電話號碼權限，用於仍在開發中且在應用程式內隱藏的名片交換功能。Bada 不會要求存取聯絡人或電話號碼。

GitHub 版本也會每隔 6 小時在背景輪詢 GitHub Releases，以便在有新版本時通知您；您可以在**設定**中透過**自動檢查更新**開關將其關閉。F-Droid 版本則透過 F-Droid 取得更新：它本身絕不會下載或安裝 APK，不會要求 `REQUEST_INSTALL_PACKAGES` 權限，且在您手動開啟開關前，GitHub 更新檢查會保持關閉狀態。

## 疑難排解

- 如果清單中沒有出現任何裝置，請先將兩台裝置連線至同一個 Wi-Fi 網路，並關閉訪客網路或用戶端隔離功能。
- 如果原生 Android 傳送端找不到 Bada，請開啟 Bada 並將**接收檔案**設為**一律**。
- 如果螢幕關閉後接收功能就停止運作，請前往**設定** > **背景活動**，關閉 Bada 的電池最佳化限制。
- 如果 Samsung 裝置的記錄檔出現 `No handler registered`，請先確認傳送端或接收端介面是否仍在繼續進行傳輸，不要直接將其視為失敗。
- 如果在 vivo / OriginOS / Funtouch OS 上安裝停滯，可能是系統的安全提示正在等待手動確認。
- 如果找不到已接收的檔案，請檢查所選的儲存資料夾，並確認傳輸狀態是否已顯示為**已完成**。

## 專案文件

- [架構說明](docs/architecture.md)：模組配置圖與通訊協定導讀指南。
- [原生 Android 互通測試手冊](docs/testing/interop-stock-quick-share-android.md)
- [QR code 接收互通測試手冊](docs/testing/interop-qr-receive.md)
- [macOS NearDrop 互通測試手冊](docs/testing/interop-neardrop-macos.md)
- [正式版建置說明](docs/release.md)
- [研究筆記](docs/research/)
- [Agent 與貢獻者指引](AGENTS.md)

## 建置與測試

```bash
./gradlew :app:assembleGithubDebug :app:assembleFdroidDebug
./gradlew :app:testGithubDebugUnitTest :app:testFdroidDebugUnitTest
./gradlew :core-protocol:test
./gradlew staticAnalysis
./gradlew check
```

核心通訊協定模組為純 Kotlin / JVM 實作，刻意不包含任何 `android.*` 匯入；與 Android 相關的裝置探索、服務與使用者介面皆分離至獨立模組中。模組配置圖與通訊協定導讀指南請參閱[架構說明](docs/architecture.md)。

## 參考資料

- 通訊協定規格：<https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md>
- NearDrop 原始碼：<https://github.com/grishka/NearDrop>
- Google 的 UKEY2 交握規格：<https://github.com/google/ukey2>

## 授權條款

Bada 為自由軟體：您可以依據 [GNU General Public License](LICENSE) 第 3 版或（由您選擇）任何較新版本（`GPL-3.0-or-later`）的條款重新散佈及／或修改本軟體。本軟體不提供任何擔保；詳細內容請參閱授權條款。

部分檔案取自其他專案，並保留其原有授權條款：位於 `core-protocol/src/main/proto/` 底下的 Google protocol buffer 定義檔以及 Gradle wrapper 指令碼均採用 Apache License 2.0 授權，詳見各檔案標頭說明。F-Droid 版本內嵌了 Roboto Flex 字型（位於 `app/src/fdroid/res/font/`，是由 `scripts/generate-roboto-flex-statics.sh` 自 [googlefonts/roboto-flex](https://github.com/googlefonts/roboto-flex) 3.200 版本產生的靜態字型實例），該字型採用 SIL Open Font License 1.1 授權；詳情請見 [`licenses/RobotoFlex-OFL.txt`](licenses/RobotoFlex-OFL.txt)。GitHub 版本不包含字型檔案，而是在執行階段從 Google Play Services 載入 Google Sans Flex。
