# Bada

[English](README.md) | [한국어](README-ko.md) | 日本語 | [简体中文](README-zh-CN.md) | [繁體中文](README-zh-TW.md)

Bada は、プロトコル実装に Google Play Services を使用せず、**Quick Share / Nearby Share** 対応端末とファイルを送受信するための Android アプリです。

Quick Share は Google Play Services に含まれているため、同サービスがない端末や制限されている端末では使用できません。Bada を使用すると、こうした端末でも周囲の Galaxy、Pixel、Windows PC とファイルを送受信できます。

次のような場合に必要です。

- vivo、OPPO、Xiaomi、Huawei の中国国内向けスマートフォンのように、Quick Share がない、または利用できない端末を使用している場合
- Google アプリをインストールしていないカスタム ROM を使用している場合
- 相手に別のアプリをインストールしてもらう必要なく、既存の Quick Share のままファイルを送受信したい場合

主に Android Quick Share、macOS の NearDrop、Windows の Quick Share との相互運用を対象としており、幅広い端末で対応できる範囲には制約があるため、AirDrop、AWDL、iPhone の検出、Apple 製品側との相互運用はまだ検討していません。

<table>
  <tr>
    <td><img src="docs/assets/ja/home.png" alt="Bada のホーム画面"></td>
    <td><img src="docs/assets/ja/send.png" alt="Bada の送信シート"></td>
    <td><img src="docs/assets/ja/accept.png" alt="Bada の受信確認プロンプト"></td>
    <td><img src="docs/assets/ja/settings.png" alt="Bada の設定画面"></td>
  </tr>
</table>

## 主な機能

- 同一 LAN の共有 Wi-Fi 経路および Wi-Fi Direct 経路で、近くにある標準 Quick Share 送信元からファイルを受信し、ダウンロードフォルダまたはアプリ内で指定したフォルダに保存します。
- ホーム画面の **ファイルの受信** で、**開いている間**、**スキャン時**、**常に** の 3 つの受信モードを選択できます。
- 上部バーの **QR コードをスキャン** アイコンを使い、Pixel や Galaxy 端末に表示された Quick Share の QR コードを読み取ってファイルを受信します。
- Android のシステム共有シートから、同一 LAN の共有 Wi-Fi 経路および Wi-Fi Direct 経路を通じて標準 Quick Share 対応端末へファイルを送信します。
- 他のアプリから共有されたリンクやテキストを送信します。全体が http(s) リンクの場合は受信側でそのまま開ける URL として送信され、それ以外はプレーンテキストとして送信されます。
- アプリ内の **フォルダを送信** ボタンから、受信側でもフォルダ構成を維持したままフォルダを送信します。
- Quick Share と同じ 4 桁の PIN 確認フローを表示します。
- **Quick Share 表示名** で、送信側に表示されるデバイス名を設定できます。
- ワンタップで受信を開始できるクイック設定タイルを備えています。
- **設定** > **テーマ** に、**Bada** と **Material 3 Expressive** の 2 つのテーマを用意しています。Android 12 以降では、**壁紙の色** を有効にすると壁紙に合わせてアプリの配色が変化します。
- 英語、韓国語、日本語、簡体字中国語、繁体字中国語、ロシア語に対応しています。

## インストール

Bada は Android 7.0 以降（`minSdk = 24`）に対応しています。

### ビルド済み APK をダウンロードする

一般ユーザーの方は、[GitHub Releases ページ](https://github.com/kyujin-cho/Bada/releases)から署名済みのリリース APK をインストールできます。

1. 最新リリースを開き、`.apk` アセットをダウンロードします。
2. Android から確認が表示された場合は、ブラウザやファイルマネージャーに対して提供元不明のアプリのインストールを許可します。標準の手順については、Google の Android ヘルプページ「[他の提供元からアプリをダウンロードする](https://support.google.com/android/answer/9457058?hl=en)」を参照してください。
3. ダウンロードした APK を開き、インストール確認ダイアログでインストールを実行します。

### ソースからビルドする

コントリビューターや開発者の方は、デバッグ用 APK をビルドしてサイドロードできます。

```bash
./gradlew :app:assembleGithubDebug
adb install -r app/build/outputs/apk/github/debug/app-github-debug.apk
```

必要な環境:

- JDK 17 および Android SDK
- 十分な相互運用検証を行うため、Wi-Fi と Bluetooth が有効であること

デバッグビルドのパッケージ ID は `dev.bluehouse.bada.debug`、リリースビルドは `dev.bluehouse.bada` です。

`:app` には同じパッケージ ID を共有する 2 つの配布フレーバーがあります。`github`（GitHub Releases で公開され、上記のコマンドでビルドされる APK）と `fdroid`（F-Droid がソースからビルドするバージョン）です。F-Droid フレーバーをビルドするには `./gradlew :app:assembleFdroidDebug` を実行します。生成されるデバッグ APK は `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk` です。

## 使い方

### 受信する

1. Bada を開き、求められる権限を許可します。
2. ホーム画面の **ファイルの受信** からモードを選択します。
   - **開いている間**: Bada を開いている間、近くにいるすべての端末から共有を受け付けます。Bada を離れると数秒後に受信が停止しますが、すでに進行中の転送は最後まで完了します。
   - **スキャン時**: 近くの端末が Bluetooth でスキャンしている間のみ Bada が検出可能になります。
   - **常に**: 近くの端末がスキャンしていなくても、Wi-Fi 上で常に検出可能な状態を維持します。
3. 受信機能の稼働中は、Bada が待機している Wi-Fi ネットワークを示す常駐通知が表示されます。
4. 送信側が転送を開始したら、表示された PIN を照合して **承諾** をタップします。辞退する場合は **拒否** をタップします。

受信したファイルはデフォルトでシステムのダウンロードフォルダに保存されます。保存先を変更するには、**設定** > **受信ファイルの保存先** から別のフォルダを選択してください。

上部バーの電源アイコン（**Bada をオフにする**）をタップすると、受信機能を完全に停止できます。**Bada をオンにする** で再び有効になります。

### QR コードで受信する

1. 送信側の Pixel または Galaxy 端末で、Quick Share の QR コードを表示します。
2. Bada の上部バーにある **QR コードをスキャン** アイコンをタップし、カメラを QR コードに向けます。

### 送信する

1. 任意の Android アプリからファイル、リンク、またはテキストを共有して **Quick Share で送信** を選ぶか、Bada を開いて **ファイルを送信** をタップします。
2. 近くの端末が表示されるのを待ってタップし、PIN を照合して相手側が承諾するのを待ちます。

Bada の **フォルダを送信** を使うと、フォルダ構成を維持したままフォルダごと送信できます。送信シートの **QR を表示** をタップすると、受信側がスキャンしたり開いたりできる QR コードとリンクが表示されます。

## 互換性

| 相手端末 | 現在の対応状況 |
| --- | --- |
| Pixel / GMS 端末の標準 Android Quick Share | 同一 LAN の共有 Wi-Fi モードおよび Wi-Fi Direct モード（同じ Wi-Fi ネットワークへの接続が不要）の両方で送受信に対応しています。BLE を利用した検出とブートストラップについては、標準 Android 向けランブックに記載しています。 |
| 標準 Samsung Quick Share / One UI | 同一 LAN の共有 Wi-Fi モードおよび Wi-Fi Direct モード（同じ Wi-Fi ネットワークへの接続が不要）の両方で送受信に対応しています。最近のテストでは、Galaxy S26 Ultra と Z Fold 7 に対する BLE GATT ブートストラップも確認済みです。冗長な GATT ログを確認する前に、後述の Samsung 端末に関する注記を参照してください。 |
| macOS の NearDrop | 未検証 |
| Windows の Quick Share | vivo X300 Ultra と Windows 11 デスクトップ PC（ASRock X870E Nova WiFi マザーボード）間で動作を確認しています。その他の PC やネットワーク構成では未検証です。 |

ネットワークに関する注意点:

- 同一 LAN の共有 Wi-Fi モードでは、mDNS マルチキャストが許可された同一 SSID/VLAN に接続している必要があります。
- Wi-Fi Direct モードは LAN 外の Quick Share 経路に対応します。近距離での検出とブートストラップを経て直接 Wi-Fi リンクで転送するため、両方の端末が同じ Wi-Fi ネットワークに接続している必要はありません。
- ゲスト Wi-Fi、クライアント分離、ルーティングされた VLAN、企業ネットワークのマルチキャストフィルタリングがある環境では、相手端末が表示されない場合があります。
- Bluetooth Classic/RFCOMM は、意図的にユーザー向けフローには公開していません。

## 権限

Bada は、受信、端末検出、転送状況の表示、およびアプリ自身のアップデート機能に関連する権限を求めます。

- **付近の Wi-Fi デバイス**: ローカルネットワーク上の Quick Share 対応端末を検出し、自端末を通知します。
- **Bluetooth のアドバタイズ / スキャン**: 近距離の Quick Share 検出で使用する BLE パルスを送受信します。
- **Bluetooth 接続**: BLE の直接リンクを確立し、近距離検出に必要な Bluetooth アダプターの状態を取得します。
- **通知**: フォアグラウンド受信サービスの状態、受信確認プロンプト、転送の進捗を表示します。
- **旧バージョンの Android における位置情報**: Android 11 以下では、BLE スキャン結果や一部の Wi-Fi API の利用に位置情報の権限が必要です。Bada は物理的な位置情報を使用しません。
- **バッテリー最適化の除外**: 任意ですが、バックグラウンドのフォアグラウンドサービスを厳しく停止するメーカー製 OS では有効にしておくと安定します。
- **カメラ**: QR スキャナーでのみ使用します。任意です。
- **全画面通知**（任意）: 受信時に他のアプリの上やロック画面上に PIN 確認画面を表示できるようにします。許可しない場合は通常の通知として届きます。
- **不明なアプリのインストール**（`REQUEST_INSTALL_PACKAGES`、GitHub ビルドのみ）: アプリ内の自己アップデート機能で GitHub Releases からダウンロードした新しい Bada APK をインストールできるようにします。実際のインストール時にはシステムの確認ダイアログが表示され、権限の付与は任意です。

マニフェストには、まだ開発中でアプリ内では非表示になっているネームカード交換機能向けに、NFC、連絡先、電話番号の権限も宣言されています。Bada が連絡先や電話番号へのアクセスを求めることはありません。

また、GitHub ビルドは新しいバージョンを通知するために 6 時間ごとにバックグラウンドで GitHub Releases を確認します。この動作は **設定** の **自動アップデート確認** トグルでオフにできます。F-Droid ビルドは F-Droid 経由でアップデートされるため、アプリ自身が APK をダウンロードまたはインストールすることはなく、`REQUEST_INSTALL_PACKAGES` も要求しません。GitHub の更新確認も、トグルをオンにするまでオフのままになっています。

## トラブルシューティング

- 相手端末が表示されない場合は、まず両方の端末を同じ Wi-Fi ネットワークに接続し、ゲストネットワークやクライアント分離を無効にしてみてください。
- 標準 Android の送信側から Bada が見えない場合は、Bada を開いて **ファイルの受信** を **常に** に設定してください。
- 画面を消灯すると受信が止まってしまう場合は、**設定** > **バックグラウンド動作** から Bada のバッテリー最適化を無効にしてください。
- Samsung 端末のログに `No handler registered` と出力された場合でも、すぐに失敗と判断せず、送信側や受信側の UI で処理が進行しているか確認してください。
- vivo / OriginOS / Funtouch OS でインストールが止まる場合は、メーカー独自のセキュリティ確認プロンプトが手動承認待ちになっている可能性があります。
- 受信したファイルが見つからない場合は、選択されている保存先フォルダと、転送ステータスが **完了** に達しているかを確認してください。

## プロジェクトドキュメント

- [アーキテクチャ](docs/architecture.md): モジュール構成図とプロトコル読解ガイド
- [標準 Android 相互運用ランブック](docs/testing/interop-stock-quick-share-android.md)
- [QR 受信相互運用ランブック](docs/testing/interop-qr-receive.md)
- [NearDrop macOS 相互運用ランブック](docs/testing/interop-neardrop-macos.md)
- [リリースビルド](docs/release.md)
- [調査メモ](docs/research/)
- [エージェントおよびコントリビューター向けガイド](AGENTS.md)

## ビルドとテスト

```bash
./gradlew :app:assembleGithubDebug :app:assembleFdroidDebug
./gradlew :app:testGithubDebugUnitTest :app:testFdroidDebugUnitTest
./gradlew :core-protocol:test
./gradlew staticAnalysis
./gradlew check
```

コアプロトコルモジュールは純粋な Kotlin/JVM で実装されており、意図的に `android.*` のインポートを含みません。Android 固有の検出処理、サービス、UI は別モジュールに分離されています。モジュール構成図とプロトコル読解ガイドについては、[アーキテクチャ](docs/architecture.md)を参照してください。

## 参考資料

- プロトコル仕様: <https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md>
- NearDrop ソースコード: <https://github.com/grishka/NearDrop>
- Google の UKEY2 ハンドシェイク仕様: <https://github.com/google/ukey2>

## ライセンス

Bada はフリーソフトウェアです。[GNU General Public License](LICENSE) バージョン 3、または（任意で）それ以降のバージョン（`GPL-3.0-or-later`）の条件の下で再配布および改変できます。無保証で提供されます。詳細はライセンス本文を参照してください。

一部のファイルは他プロジェクト由来であり、元のライセンスを維持しています。`core-protocol/src/main/proto/` 配下の Google Protocol Buffers 定義および Gradle Wrapper スクリプトは、各ヘッダーに記載のとおり Apache License 2.0 の下で提供されています。F-Droid ビルドには Roboto Flex フォント（`app/src/fdroid/res/font/`、`scripts/generate-roboto-flex-statics.sh` で生成された [googlefonts/roboto-flex](https://github.com/googlefonts/roboto-flex) 3.200 リリースの静的インスタンス）が同梱されており、SIL Open Font License 1.1 が適用されます。詳細は [`licenses/RobotoFlex-OFL.txt`](licenses/RobotoFlex-OFL.txt) を参照してください。GitHub ビルドにはフォントファイルは含まれず、実行時に Google Play Services から Google Sans Flex を読み込みます。
