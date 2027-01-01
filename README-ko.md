# Bada

[English](README.md) | 한국어 | [日本語](README-ja.md) | [简体中文](README-zh-CN.md) | [繁體中文](README-zh-TW.md)

Bada는 프로토콜 구현에 Google Play Services를 사용하지 않고 **Quick Share / Nearby Share** 기기와 파일을 주고받는 Android 앱입니다.

Quick Share는 Google Play Services에 포함되어 있어, 해당 서비스가 없거나 제한된 기기에서는 사용할 수 없습니다. Bada를 사용하면 이런 기기에서도 주변의 Galaxy, Pixel, Windows PC와 파일을 주고받을 수 있습니다.

다음과 같은 경우에 필요합니다.

- vivo, OPPO, Xiaomi, Huawei의 중국 내수용 스마트폰처럼 Quick Share가 없거나 이용할 수 없는 기기를 사용하는 경우
- Google 앱을 설치하지 않은 커스텀 롬을 사용하는 경우
- 상대방이 별도의 앱을 설치할 필요 없이 기존 Quick Share 그대로 파일을 주고받고 싶은 경우

기본적으로 Android Quick Share, macOS의 NearDrop, Windows의 Quick Share와의 상호운용을 목표로 하며, 다양한 디바이스들의 지원 능력 한계로 인해 AirDrop, AWDL, iPhone 검색 및 Apple 측 상호운용은 아직 검토하고 있지 않습니다.

<table>
  <tr>
    <td><img src="docs/assets/ko/home.png" alt="Bada 홈 화면"></td>
    <td><img src="docs/assets/ko/send.png" alt="Bada 보내기 시트"></td>
    <td><img src="docs/assets/ko/accept.png" alt="Bada 수신 확인 화면"></td>
    <td><img src="docs/assets/ko/settings.png" alt="Bada 설정 화면"></td>
  </tr>
</table>

## 주요 기능

- 동일 LAN의 공유 Wi-Fi와 Wi-Fi Direct 경로를 통해 근처의 기본 Quick Share 발신 기기로부터 파일을 수신하고, 다운로드 폴더 또는 앱에서 지정한 폴더에 저장합니다.
- 홈 화면의 **파일 받기** 항목에서 **열려 있을 때**, **스캔 시**, **항상**의 세 가지 수신 모드를 제공합니다.
- 상단 바의 **QR 코드 스캔** 아이콘으로 Pixel 또는 Galaxy 휴대전화에 표시된 Quick Share QR 코드를 스캔하여 파일을 받습니다.
- Android 시스템 공유 시트에서 동일 LAN의 공유 Wi-Fi와 Wi-Fi Direct 경로를 통해 기본 Quick Share 기기로 파일을 보냅니다.
- 다른 앱에서 공유한 링크와 텍스트를 전송합니다. 전체가 http(s) 링크인 경우 수신 측에서 바로 열 수 있는 URL로 전송되며, 그 외에는 일반 텍스트로 전송됩니다.
- 앱의 **폴더 보내기** 버튼으로 폴더 구조를 유지한 채 수신 기기로 폴더를 전송합니다.
- Quick Share와 동일한 4자리 확인 PIN 절차를 제공합니다.
- **Quick Share 표시 이름**에서 발신 기기에 표시될 기기 이름을 지정할 수 있습니다.
- 한 번의 탭으로 수신을 시작할 수 있는 빠른 설정 타일을 포함합니다.
- **설정** > **테마**에서 **Bada**와 **Material 3 Expressive**의 두 가지 테마를 제공합니다. Android 12 이상에서는 **배경화면 색상**으로 앱 색상을 배경화면에 맞출 수 있습니다.
- 영어, 한국어, 일본어, 중국어 간체, 중국어 번체, 러시아어를 지원합니다.

## 설치

Bada는 Android 7.0 이상(`minSdk = 24`)을 지원합니다.

### 빌드된 APK 다운로드

일반 사용자는 [GitHub Releases 페이지](https://github.com/kyujin-cho/Bada/releases)에서 서명된 릴리스 APK를 설치할 수 있습니다.

1. 최신 릴리스를 열고 `.apk` 파일을 다운로드합니다.
2. Android에서 요청하는 경우 브라우저나 파일 관리자의 출처를 알 수 없는 앱 설치 권한을 허용합니다. 기본 절차는 Google Android 도움말의 [다른 출처에서 앱 다운로드](https://support.google.com/android/answer/9457058?hl=en) 문서에서 확인할 수 있습니다.
3. 다운로드한 APK를 열고 설치 확인 창에서 설치를 진행합니다.

### 소스에서 빌드

기여자 및 개발자는 디버그 APK를 직접 빌드하여 설치할 수 있습니다.

```bash
./gradlew :app:assembleGithubDebug
adb install -r app/build/outputs/apk/github/debug/app-github-debug.apk
```

요구 사항:

- JDK 17 및 Android SDK가 필요합니다.
- 원활한 상호운용을 위해 Wi-Fi와 Bluetooth를 활성화하는 것이 좋습니다.

디버그 패키지 ID는 `dev.bluehouse.bada.debug`이며, 릴리스 빌드는 `dev.bluehouse.bada`를 사용합니다.

`:app` 모듈은 동일한 패키지 ID를 공유하는 두 가지 배포 플레이버를 가집니다. `github`는 GitHub Releases에 게시되는 APK이며 위 명령으로 빌드되는 대상이고, `fdroid`는 F-Droid가 소스에서 직접 컴파일하는 빌드입니다. F-Droid 플레이버를 빌드하려면 `./gradlew :app:assembleFdroidDebug`를 실행하며, 디버그 APK는 `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`에 생성됩니다.

## 사용 방법

### 받기

1. Bada를 열고 요청되는 권한을 허용합니다.
2. 홈 화면의 **파일 받기**에서 수신 모드를 선택합니다.
   - **열려 있을 때**: Bada가 열려 있는 동안 근처의 모든 기기에서 파일을 보낼 수 있습니다. Bada를 벗어나면 몇 초 후 수신이 중지되며, 이미 진행 중인 전송은 완료될 때까지 계속됩니다.
   - **스캔 시**: 근처 기기가 Bluetooth로 스캔하는 동안에만 Bada가 검색되도록 합니다.
   - **항상**: 근처에서 스캔하는 기기가 없어도 Wi-Fi에서 항상 검색 가능한 상태를 유지합니다.
3. 수신 기능이 실행되는 동안 Bada가 수신 중인 Wi-Fi 네트워크가 상시 알림에 표시됩니다.
4. 발신 기기가 전송을 시작하면 PIN을 비교한 뒤 **수락**을 탭합니다. **거부**를 탭하면 전송을 거절합니다.

받은 파일은 기본적으로 시스템 다운로드 폴더에 저장됩니다. 다른 폴더를 사용하려면 **설정** > **받은 파일 저장 위치**에서 변경할 수 있습니다.

상단 바의 전원 아이콘(**Bada 끄기**)을 탭하면 수신이 완전히 중지됩니다. **Bada 켜기**를 탭하면 다시 켜집니다.

### QR 코드로 받기

1. 발신 측 Pixel 또는 Galaxy 휴대전화에서 Quick Share의 QR 코드를 엽니다.
2. Bada 상단 바의 **QR 코드 스캔** 아이콘을 탭하고 카메라로 QR 코드를 비춥니다.

### 보내기

1. 아무 Android 앱에서나 파일, 링크, 텍스트를 공유한 뒤 **Quick Share로 보내기**를 선택하거나, Bada를 열고 **파일 보내기**를 탭합니다.
2. 근처 기기가 나타나면 탭하여 PIN을 비교하고, 상대방이 수락할 때까지 기다립니다.

Bada의 **폴더 보내기**를 사용하면 폴더 구조를 유지한 채 폴더 전체를 수신 기기로 보낼 수 있습니다. 보내기 시트의 **QR 표시**를 탭하면 수신 측에서 스캔하거나 열 수 있는 QR 코드와 링크가 표시됩니다.

## 호환성

| 상대 기기 | 현재 지원 상태 |
| --- | --- |
| Pixel / GMS 기기의 기본 Android Quick Share | 동일 LAN의 공유 Wi-Fi 모드와, 두 기기가 같은 Wi-Fi 네트워크에 연결되어 있지 않아도 되는 Wi-Fi Direct 모드 모두에서 송수신을 지원합니다. BLE 보조 검색 및 부트스트랩은 기본 Android 실행 가이드에 정리되어 있습니다. |
| 기본 Samsung Quick Share / One UI | 동일 LAN의 공유 Wi-Fi 모드와, 두 기기가 같은 Wi-Fi 네트워크에 연결되어 있지 않아도 되는 Wi-Fi Direct 모드 모두에서 송수신을 지원합니다. 최근 테스트에서는 Galaxy S26 Ultra 및 Z Fold 7을 대상으로 BLE GATT 부트스트랩도 검증했습니다. 잡음이 많은 GATT 로그를 해석하기 전에 아래의 Samsung 관련 참고 사항을 먼저 확인합니다. |
| macOS의 NearDrop | 테스트되지 않았습니다. |
| Windows의 Quick Share | vivo X300 Ultra와 Windows 11 데스크톱 PC(ASRock X870E Nova WiFi 메인보드) 간 동작을 확인했습니다. 다른 PC 및 네트워크 환경은 테스트하지 않았습니다. |

네트워크 참고 사항:

- 동일 LAN의 공유 Wi-Fi 모드는 mDNS 멀티캐스트가 허용된 동일한 SSID 또는 VLAN 환경을 의미합니다.
- Wi-Fi Direct 모드는 LAN 외부의 Quick Share 경로를 담당합니다. 두 기기가 같은 Wi-Fi 네트워크에 연결되어 있지 않아도 근거리 검색 및 부트스트랩을 거친 뒤 직접 Wi-Fi 링크로 파일을 전송합니다.
- 게스트 Wi-Fi, 클라이언트 격리, 라우팅된 VLAN, 기업용 멀티캐스트 필터링 환경에서는 상대 기기가 보이지 않을 수 있습니다.
- Bluetooth Classic 및 RFCOMM은 사용자 대상 흐름에서 의도적으로 노출하지 않습니다.

## 권한

Bada는 파일 수신, 기기 검색, 전송 상태 표시 및 자체 업데이트 절차를 위해 다음 권한을 요청합니다.

- **근처 Wi-Fi 기기**: 로컬 네트워크에서 Quick Share 기기를 검색하고 알리는 데 사용합니다.
- **Bluetooth 송출 및 스캔**: 근거리 Quick Share 검색에 사용되는 BLE 신호를 송출하고 수신합니다.
- **Bluetooth 연결**: BLE 직접 링크를 열고 근거리 검색에 필요한 Bluetooth 어댑터 상태를 읽습니다.
- **알림**: 포그라운드 수신 상태, 수신 동의 확인 창, 전송 진행 상황을 표시합니다.
- **구버전 Android의 위치 권한**: Android 11 이하에서는 BLE 스캔 결과와 일부 Wi-Fi API가 위치 권한을 통해 제공됩니다. Bada는 실제 물리적 위치를 사용하지 않습니다.
- **배터리 최적화 제외**: 선택 사항이지만, 백그라운드에서 실행되는 포그라운드 서비스를 강하게 종료하는 제조사 기기에서 유용합니다.
- **카메라**: QR 코드 스캐너에서만 사용합니다. 선택 사항입니다.
- **전체 화면 알림**(선택 사항): 파일 수신 시 다른 앱 위나 잠금 화면에 PIN 확인 화면을 바로 표시할 수 있습니다. 이 권한이 없으면 수신 요청이 일반 알림으로 도착합니다.
- **출처를 알 수 없는 앱 설치**(`REQUEST_INSTALL_PACKAGES`, GitHub 빌드 전용): 앱 내 자체 업데이트 기능이 GitHub 릴리스에서 다운로드한 최신 Bada APK를 설치할 수 있도록 합니다. 실제 설치 시에는 시스템 확인 대화상자가 별도로 표시되며, 권한 허용 여부는 사용자가 직접 선택합니다.

매니페스트에는 아직 개발 중이며 앱에서는 숨겨져 있는 네임 카드 교환 기능을 위해 NFC, 연락처, 전화번호 권한도 선언되어 있습니다. Bada는 연락처나 전화번호 접근 권한을 요청하지 않습니다.

GitHub 빌드는 새 버전을 알리기 위해 6시간마다 백그라운드에서 GitHub 릴리스를 확인하며, 이 기능은 **설정**의 **자동 업데이트 확인** 토글로 끌 수 있습니다. F-Droid 빌드는 F-Droid를 통해 업데이트를 받으므로 자체적으로 APK를 다운로드하거나 설치하지 않고 `REQUEST_INSTALL_PACKAGES` 권한도 요청하지 않으며, 사용자가 토글을 켜기 전까지 GitHub 업데이트 확인 기능을 꺼 둔 상태로 유지합니다.

## 문제 해결

- 근처 기기가 표시되지 않으면 먼저 두 기기를 같은 Wi-Fi 네트워크에 연결하고 게스트 네트워크 또는 클라이언트 격리 설정을 해제합니다.
- 기본 Android 발신 기기에서 Bada가 보이지 않으면 Bada를 열고 **파일 받기**를 **항상**으로 설정합니다.
- 화면이 꺼질 때 수신이 중지되면 **설정** > **백그라운드 활동**에서 Bada의 배터리 최적화를 해제합니다.
- Samsung 로그에 `No handler registered`가 표시되더라도 즉시 실패로 판단하지 말고 발신 측 또는 수신 측 UI에서 전송이 계속 진행되고 있는지 확인합니다.
- vivo, OriginOS, Funtouch OS 기기에서 설치가 멈춰 있는 경우 제조사의 보안 확인 창이 수동 승인을 기다리고 있을 수 있습니다.
- 받은 파일이 보이지 않으면 선택한 저장 폴더와 전송 상태가 **완료됨**에 도달했는지 확인합니다.

## 프로젝트 문서

- [아키텍처](docs/architecture.md): 모듈 구성 및 프로토콜 분석 가이드입니다.
- [기본 Android 상호운용 실행 가이드](docs/testing/interop-stock-quick-share-android.md)
- [QR 수신 상호운용 실행 가이드](docs/testing/interop-qr-receive.md)
- [NearDrop macOS 상호운용 실행 가이드](docs/testing/interop-neardrop-macos.md)
- [릴리스 빌드](docs/release.md)
- [조사 노트](docs/research/)
- [에이전트 및 기여자 가이드](AGENTS.md)

## 빌드 및 테스트

```bash
./gradlew :app:assembleGithubDebug :app:assembleFdroidDebug
./gradlew :app:testGithubDebugUnitTest :app:testFdroidDebugUnitTest
./gradlew :core-protocol:test
./gradlew staticAnalysis
./gradlew check
```

핵심 프로토콜 모듈은 순수 Kotlin/JVM으로 작성되어 있으며 의도적으로 `android.*` 임포트를 포함하지 않습니다. Android 전용 기기 검색, 서비스, UI는 별도의 모듈에 분리되어 있습니다. 모듈 구성과 프로토콜 분석 가이드는 [아키텍처](docs/architecture.md) 문서를 참고합니다.

## 참고 자료

- 프로토콜 명세: <https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md>
- NearDrop 소스 코드: <https://github.com/grishka/NearDrop>
- Google의 UKEY2 핸드셰이크 명세: <https://github.com/google/ukey2>

## 라이선스

Bada는 자유 소프트웨어입니다. [GNU General Public License](LICENSE) 버전 3 또는 그 이후 버전(`GPL-3.0-or-later`)의 조건에 따라 재배포하거나 수정할 수 있습니다. 본 소프트웨어에는 어떠한 보증도 제공되지 않으며, 자세한 내용은 라이선스 전문을 확인합니다.

일부 파일은 다른 프로젝트에서 가져왔으며 원래의 라이선스를 유지합니다. `core-protocol/src/main/proto/` 아래의 Google 프로토콜 버퍼 정의와 Gradle 래퍼 스크립트는 각 파일 헤더에 명시된 대로 Apache License 2.0이 적용됩니다. F-Droid 빌드에는 SIL Open Font License 1.1이 적용되는 Roboto Flex 폰트(`app/src/fdroid/res/font/`, `scripts/generate-roboto-flex-statics.sh`로 생성된 [googlefonts/roboto-flex](https://github.com/googlefonts/roboto-flex) 3.200 릴리스의 정적 인스턴스)가 포함되어 있으며, 자세한 내용은 [`licenses/RobotoFlex-OFL.txt`](licenses/RobotoFlex-OFL.txt)를 확인합니다. GitHub 빌드에는 폰트 파일이 포함되지 않으며, 실행 시 Google Play Services에서 Google Sans Flex를 불러옵니다.
