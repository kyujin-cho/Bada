# AGENTS.md

This file provides guidance to AI Agents like Claude Code (claude.ai/code) or OpenAI Codex when working with code in this repository.

## Project

Standalone Android port of Google's **Quick Share / Nearby Share** protocol, modelled on [NearDrop](https://github.com/grishka/NearDrop). The goal is to send and receive files between this app and any existing Quick Share peer (stock Android Quick Share, NearDrop on macOS, Quick Share on Windows) **without depending on Google Play Services for the protocol logic**.

The wire spec we target is the one documented at <https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md>. Apple-side interop (AirDrop, AWDL, iPhone discovery) is explicitly **out of scope**.

Phase 1 (Wi-Fi LAN parity with NearDrop) is complete; Phase 2 will add BLE auto-discovery.

## Common commands

```bash
# Build the debug APK of each distribution flavor (github = GitHub Releases build,
# fdroid = F-Droid build). There is no flavorless :app:assembleDebug any more.
./gradlew :app:assembleGithubDebug :app:assembleFdroidDebug

# Run :app's JVM unit tests for each flavor.
./gradlew :app:testGithubDebugUnitTest :app:testFdroidDebugUnitTest

# Build the release APK published on GitHub Releases (what release.yml runs).
./gradlew :app:assembleGithubRelease

# Run the JVM-only protocol tests (no emulator).
./gradlew :core-protocol:test

# Lint + style on all modules (single source of truth — wired by the root build).
./gradlew staticAnalysis        # alias for ktlintCheck + detekt across every subproject

# Full check (lint + style + tests across every module).
./gradlew check

# Run one test class on the JVM.
./gradlew :core-protocol:test --tests '*.crypto.HkdfTest'

# Run one test method (Kotlin backtick names need quoting; in Gradle, plain method
# name with spaces in single quotes works).
./gradlew :core-protocol:test --tests 'dev.bluehouse.libredrop.protocol.crypto.HkdfTest.RFC 5869 test case 1'

# Auto-format ktlint violations.
./gradlew ktlintFormat
```

CI (`.github/workflows/ci.yml`) runs `staticAnalysis`, `:core-protocol:test`, `:app:testGithubDebugUnitTest` + `:app:testFdroidDebugUnitTest`, and `:app:assembleGithubDebug` + `:app:assembleFdroidDebug` on JDK 17. `.github/workflows/release.yml` builds only `:app:assembleGithubRelease` and uploads the single APK from `app/build/outputs/apk/github/release/`.

### Distribution flavors

`:app` (only `:app`; library modules and `:radio-helper` have no flavors) has a `distribution` flavor dimension with two flavors: `github`, the APK published on GitHub Releases (the default flavor, unchanged behavior), and `fdroid`, the build F-Droid compiles from source (epic #331). Both keep the applicationId `dev.bluehouse.bada` (plus the debug `.debug` suffix). Per-flavor behavior is driven by `BuildConfig` flags declared in `productFlavors`: `DISTRIBUTION` (`"github"` / `"fdroid"`), `AUTO_UPDATE_CHECK_DEFAULT`, and `IN_APP_UPDATE_INSTALL_ENABLED`; shared code reads the flag rather than comparing `DISTRIBUTION`. `fdroid` sets both update flags to `false` (#335): the background GitHub check and the launch-time badge refresh are opt-in (`UpdatePreferences.autoCheckEnabled()` / `launchCheckEnabled()`), and the in-app APK install (`UpdateInstallActivity`, `UpdateInstallReceiver`, `UpdateInstallWorker`, `UpdateDownloadInstaller`, `REQUEST_INSTALL_PACKAGES`, `FOREGROUND_SERVICE_DATA_SYNC`, the dataSync `SystemForegroundService` override) lives only in `app/src/github/`; the update notification's flavor action comes from `UpdateNotificationFlavorAction`, which each flavor implements (github: "Download & install", fdroid: "Open F-Droid" on the F-Droid listing). `FdroidMergedManifestTest` / `GithubMergedManifestTest` check the merged manifest of each variant. Flavor-only code, resources, and manifest entries go in `app/src/github/` or `app/src/fdroid/`; flavor-only JVM tests go in `app/src/testGithub/` or `app/src/testFdroid/`. The github release APK keeps the `<applicationId>-<versionName>.apk` filename that `UpdateApkAssets` and release.yml depend on; the fdroid release APK adds a `-fdroid` suffix.

### On-device debugging

Several diagnostic logcat tags are wired up for real-device testing — useful when discovery or transfer behaves differently from JVM tests:

```bash
adb logcat -s LibreDropDiscovery LibreDropSend LibreDropOutbound LibreDropBleScan LibreDropBleAdv LibreDropMdnsGate
```

If a manufacturer's logcat filter swallows the app's `Log.i` output (vivo Funtouch OS does this), `OutboundConnection`'s logger uses `Log.e` and also appends to `getExternalFilesDir(null)/libredrop-outbound.log` — pull it with:

```bash
adb shell cat /sdcard/Android/data/dev.bluehouse.libredrop.debug/files/libredrop-outbound.log
```

### Debug Loop
Debug loop spawns when testing on actual devices are required. Unless user explicitly calls out for, this function won't be executed. For debug loop testing, two android devices will be connected - one with vanila GMS (e.g. Samsung, Pixel, ...) and one without vanila GMS (Oppo, Vivo, ...).Install LibreDrop on the phone without GMS and use adb's UIAutomator/Screen Dump to automate test steps. OriginOS (FuntouchOS) specific: APK installtion step stalling for more than 5 seconds means Vivo's security care feature is blocking the app installtion until explicit consent from the user is made, so in this case use uiautomator to clear the agreement and then continue.

## Architecture

Five Gradle modules. The split is driven by one hard rule: the protocol implementation must be JVM-testable, so anything that imports `android.*` lives outside `:core-protocol`.

```
:core-protocol         pure Kotlin/JVM — wire framing, UKEY2, SecureMessage, payload
                       reassembly, sharing FSM, Inbound/OutboundConnection orchestrators.
                       NO android.* imports. Adding one is a regression — guard in review.
:core-protocol-test    KAT vectors and shared fixtures. Pure JVM.
:discovery-android     mDNS publish/browse via Android NsdManager (migrated from JmDNS
                       in #98 to fix vivo / Funtouch / OriginOS interop), network-change
                       watcher. Phase 2 BLE: pulse scanner (BleQuickShareScanner,
                       service UUID 0xFE2C), sender pulse advertiser (BleAdvertiser,
                       0xFE2C), and receiver-side fast-advertisement advertiser
                       (BleQuickShareAdvertiser, 0xFEF3, #121) — all under
                       `discovery.ble`. Android-only; wraps :core-protocol's
                       EndpointInfo / BleServiceData byte encoders.
:service-android       Foreground receiver service (connectedDevice type), MediaStore-backed
                       FileDestinationFactory, consent notification + broadcast receiver.
:app                   UI: permissions onboarding, share-intent SendActivity, ShowQrActivity,
                       consent trampoline.
```

`:core-protocol` enables `explicitApi()` and `allWarningsAsErrors`. Everything public must be intentional.

### Protocol layers (reading guide)

The Quick Share stack is best read bottom-up:

1. **`...protocol.transport.FramedConnection`** — 4-byte big-endian length prefix over `java.net.Socket`, with `SANE_FRAME_LENGTH = 5 * 1024 * 1024`. `EndOfFrameStream` is the dedicated signal for a clean half-close at a frame boundary; mid-header truncation throws `EOFException`.
2. **`...protocol.crypto.Hkdf`** — RFC 5869 HKDF-SHA256, hand-rolled on `javax.crypto.Mac("HmacSHA256")`. Tink is intentionally NOT a dependency: its transitive `protobuf-java` clashes with `protobuf-javalite` on Android.
3. **`...protocol.ukey2.{Ukey2Client,Ukey2Server}`** — P256_SHA512 key-exchange handshake over `FramedConnection`. Computes `dhs = SHA256(magnitude(ECDH.x))`, exposes the raw serialized `Ukey2Message` bytes for downstream HKDF input. Includes explicit on-curve validation because SunEC's `KeyFactory.generatePublic` only range-checks.
4. **`...protocol.crypto.D2DKeyDerivation` + `D2DSessionKeys`** — derives `authString` (PIN material), `nextSecret`, the four AES-256 / HMAC-SHA256 traffic keys (client/server × encrypt/HMAC). All salt/info bytes are pinned by KAT vectors in `:core-protocol-test`.
5. **`...protocol.crypto.securemessage.{SecureMessageCodec,SecureChannel}`** — AES-256-CBC + HMAC-SHA256 envelope with **HMAC-verify-before-decrypt** order and **pre-incremented sequence numbers** (replay-protected). `SecureChannel` is the per-connection wrapper that reads/writes `OfflineFrame` protos.
6. **`...protocol.payload.{PayloadAssembler,PayloadTransferEncoder}`** — chunk reassembly for BYTES + FILE payloads, including the Android "two-frame BYTES" quirk (data chunk followed by a zero-body LAST_CHUNK). FILE bytes stream through a caller-supplied `FileDestinationFactory`. The encoder emits the same two-frame shape on send.
7. **`...protocol.sharing.{Inbound,Outbound}SharingFsm`** — pure FSMs that drive the Sharing.Nearby.Frame negotiation (PairedKeyEncryption, PairedKeyResult, Introduction, ConnectionResponse, Cancel). Inputs are events; outputs are an ordered `List<SharingFsmEffect>`. No I/O.
8. **`...protocol.connection.{Inbound,Outbound}Connection`** — top-level orchestrators. Tie 1–7 together over a single `Socket`; expose `suspend fun run(...)`, `StateFlow<…ConnectionState>`, and a thread-safe `cancel()`. Receiver glue (consent, file destinations, transfer metadata) goes through here.

`:service-android` wraps `OutboundConnection` (called by `SendActivity` after the user picks a peer) and runs `TcpReceiverServer` + `InboundConnection` from `ReceiverForegroundService` (foreground-service type `connectedDevice`).

### Quick Share interop quirks worth knowing

These are baked into the codebase as comments at the relevant call sites; surfacing them here so future work doesn't relearn them the hard way:

- **mDNS visibility bit is always 1 for stock Quick Share.** The "Everyone vs Contacts only" decision is enforced during the negotiation, not at the mDNS layer. The picker must not filter peers by `EndpointInfo.hidden`.
- **Wi-Fi address resolution must use `ConnectivityManager.LinkProperties`**, not the deprecated `WifiManager.connectionInfo`. The latter returns sentinel `0.0.0.0` on API 31+ for apps without precise-location permission, and we don't ask for that.
- **`ConnectionRequestFrame` minimum required fields**: `endpoint_id`, `endpoint_info`, `endpoint_name` (legacy, can be empty), `mediums = [WIFI_LAN]`, `keep_alive_interval_millis`, `keep_alive_timeout_millis`. Without `mediums`, Android 14+ Nearby Connections rejects the request.
- **`ConnectionResponseFrame`** must have `response = ACCEPT`, `os_info.type = ANDROID` (`LINUX = 100` is g3-test-only and Samsung One UI silently FINs on it), `multiplex_socket_bitmask = 0` (Samsung One UI 8.0.5+ silently FINs without it; stock Google Nearby Connections always sets it; 0 = "no medium supports multiplex", which matches our single-Wi-Fi-LAN-socket implementation), and `safe_to_disconnect_version = 1` (Samsung One UI 7+ requires it). The deprecated legacy `status = 0` is also set for older receivers.
- **ConnectionResponse exchange order is send-first-then-receive** (matches NearDrop's `OutboundNearbyConnection`). Receive-first deadlocks both peers until the receiver times out.
- **FILE payloads require a dedicated empty `LAST_CHUNK` terminator** (same two-frame shape as BYTES). Samsung One UI 7+ silently discards FILE payloads whose final data chunk fuses the body with the `LAST_CHUNK` flag — the receiver decodes the SecureMessage successfully, the safe-disconnect handshake completes, but the file is never written to disk and the UI shows "couldn't receive file". Split the terminator into its own zero-byte frame (`flags=LAST_CHUNK, offset=totalSize, body=empty`). See `PayloadTransferEncoder.encodeFilePayload`.
- **Outbound `DisconnectionFrame` must set `request_safe_to_disconnect = true`** because we advertise `safe_to_disconnect_version = 1` in `ConnectionResponseFrame`. Samsung One UI 7+ enforces the contract: a raw TCP FIN before the receiver's read pipeline drains marks every in-flight payload failed. After sending the Disconnection, drain the wire for up to 1500 ms waiting for the peer's `ack_safe_to_disconnect=true` (or peer FIN) before closing the socket. Gate the drain on terminals where we sent the request (Completed, Rejected, Cancelled-LOCAL); skip on Cancelled-PEER and Failed paths. See `OutboundConnectionDriver.runReceiveLoop` / `shouldDrainForSafeDisconnect`.
- **Deliver the prior-channel `Disconnection` before closing a BLE GATT bootstrap.** After a BLE-bootstrapped Wi-Fi Direct upgrade, GMS 26.41.31 keeps its read loop on the BLE channel until our raw `Disconnection` arrives there or about 10 s pass, and only then reads the upgraded channel. GATT writes complete asynchronously, so `BleGattClientTransport.close()` keeps the link up (at most 1 s) until queued writes drain. Clearing the queue on close dropped that frame; the receiver then read the file 10 s late, the 5 s safe-disconnect drain timed out, and the sender card stayed on "Sending 100%".
- **`IntroductionFrame` must set `use_case = NEARBY_SHARE` and every `FileMetadata` must have a non-zero `id`** matching its `payload_id`. Samsung One UI 8.0.5 keys its receive-side bookkeeping on `FileMetadata.id`; leaving it at the proto default (0) silently discards the attachment with only a `NULL_MESSAGE` log at the medium layer.
- **Blocking Socket I/O under `withContext(Dispatchers.IO)` does NOT honour coroutine cancellation while parked in a syscall.** `runReceiveLoop` in both connection drivers (and `TcpReceiverServer.stop`) closes the socket BEFORE `cancelAndJoin`'ing the pump, otherwise teardown deadlocks. The same trap applied to the medium providers' server-side `ServerSocket.accept()` (Wi-Fi Direct / hotspot): a `withTimeoutOrNull` around it never fired, so an inbound connection whose peer ignored the upgrade offer hung forever in `Handshaking` (#288). Provider accepts now go through `acceptCancellable()` (closes the listener on cancellation) and the orchestrator closes the listener via `cancelPendingUpgrade()` before joining the accept coroutine.
- **The receiver must keep servicing the LAN channel while its bandwidth-upgrade offer is pending.** Stock GMS senders that ignore or fail an `UPGRADE_PATH_AVAILABLE` keep negotiating (PKE / introduction) on the prior channel; a receiver that parks on the provider's accept until the peer joins the P2P group looks dead and the sender times out before the consent UI ever appears (#288, vivo X200 Pro). `InboundConnectionDriver.runPendingUpgradeLoop` starts the sharing FSM on the bootstrap channel right after the offer, polls that channel + user events + an inline KEEP_ALIVE, and adopts the upgraded transport mid-negotiation when the peer does connect (or abandons the offer on timeout / peer `UPGRADE_FAILURE`). BLE GATT / L2CAP bootstraps keep the legacy complete-upgrade-first ordering (`runBlockingUpgradeThenNegotiate`).
- **Advertise the real Wi-Fi band support in `MediumMetadata`.** A stock Nearby Connections group owner picks the Wi-Fi Direct group's band and channel from the peer's `medium_metadata` (`supports_5_ghz`, `supports_6_ghz`, `ap_frequency`) on the opening `ConnectionRequest` / `UPGRADE_PATH_REQUEST`, plus the `sta_frequency` hint on `SAFE_TO_CLOSE_PRIOR_CHANNEL`. The all-false placeholder from #132 read as "2.4 GHz only", so a Samsung receiver forming the group for a Bada sender pinned it to 2.4 GHz at a tenth of the reverse direction's speed (#287, Xiaomi 15 to Tab S9). `AndroidWifiCapabilities.read` fills `LocalWifiCapabilities` from `WifiManager` and the sender threads it into every metadata site; `:core-protocol` only sees the data class.
- **Stock GMS receivers never offer a bandwidth upgrade unprompted.** They advertise `autoUpgradeBandwidth: false` and their `BandwidthUpgradeManager` stays idle unless the sender sends `BANDWIDTH_UPGRADE_NEGOTIATION{UPGRADE_PATH_REQUEST}` — verified against Samsung One UI / GMS Nearby on SM-F971N (#256). An off-LAN RFCOMM-bootstrapped send that skips the request runs the entire payload over Bluetooth at ~140 KB/s. `OutboundConnectionDriver.runWifiDirectUpgradeReceiveLoop` solicits Wi-Fi Direct as soon as it takes over after the handshake — right after the sharing FSM's initial PKE frame, when the post-UKEY2 offer probe didn't already upgrade — so the receiver's P2P group bring-up overlaps the consent wait, and adopts the resulting offer mid-negotiation. Failure policy: an RFCOMM bootstrap falls back to staying on Bluetooth for pre-teardown failures (no offer, malformed offer, adopt timeout), but a failure after the prior-channel teardown began (LAST_WRITE sent) is terminal — the Bluetooth socket is no longer safe to stream on (`ActiveTransportChannel.fallbackChannelUsable`). BLE bootstraps still hard-fail on any upgrade failure (they cannot carry payloads). While negotiating on RFCOMM the loop also sends inline KEEP_ALIVEs; a failed tick doubles as the peer-gone detector because the polling read side cannot see a dead link.
- **Follow the offer's `supports_disabling_encryption` on a client-side upgrade.** A GMS group owner that sets `upgrade_path_info.supports_disabling_encryption = true` in its `UPGRADE_PATH_AVAILABLE` runs the upgraded channel as plain length-prefixed `OfflineFrame`s (no SecureMessage, no D2D sequence numbers). GMS 26.41.31 (seen on a Galaxy Z Fold7; #314 shows the same failure against a Galaxy S25) applies its own flag even when our `CLIENT_INTRODUCTION` says false (`BandwidthUpgradeManager ignoring wire CLIENT_INTRODUCTION.supportsDisablingEncryption=false ... using local intent true`, channel `ENCRYPTED_BLUETOOTH -> WIFI_DIRECT`). A client that keeps SecureMessage framing fails with `SecureMessage proto failed to parse` on the first peer frame and the receiver drops every chunk, so an off-LAN Bada-to-Galaxy send streams to 100% and then fails. `BandwidthUpgradeOrchestrator.completeClientUpgrade` mirrors google/nearby's client rule (Quick Share is always P2P_POINT_TO_POINT, so the offer's flag decides), echoes it in `CLIENT_INTRODUCTION`, and opens the new channel with `SecureChannel.withTransport(..., encryptionDisabled = true)`. The prior channel stays encrypted for LAST_WRITE / SAFE_TO_CLOSE, and `DualChannelFrameReader` holds plaintext upgraded-channel frames until the prior channel's LAST_WRITE is delivered. Our own offers never set the flag, so GMS clients keep `ENCRYPTED_WIFI_DIRECT` in the other direction.
- **Keep the receiver's endpoint id stable across inbound transfers.** From May to November 2026 `ReceiverIdentityRotator` gave the receiver a new endpoint id after every terminal inbound result, because Samsung ShareLive then tried a stale `mosey0` TCP path (port 8770) on the next tap. Every rotation republished mDNS and BLE under a new id, so senders listed the phone again each time; Quick Share on Windows probes each new mDNS service with a zero-byte TCP connection, which failed, rotated again, and grew the list about once a second (#197, #306, #315: 42 of 44 and 282 of 294 rotations in those reports came from such probes). On a Galaxy Z Fold7 with GMS 26.41.31 (2026-11-01), ShareLive still tries the old `mosey0` address after a transfer, but GMS then connects normally: 8 of 8 off-LAN sends and 3 of 3 sends after a sender cancel succeeded with a stable id, and Windows kept one entry. With rotation on, the old entry stayed next to the new one and tapping it failed, which left the Galaxy hiding the receiver until its id changed again. The one cost of a stable id: right after the receiver rejects, the Galaxy hides it for about 80 seconds.

### Tests

JVM tests under `:core-protocol/src/test/...` are the safety net for the entire wire stack — they cover bit-level KATs (HKDF / HMAC / AES-CBC / AES-GCM / ECDH P-256), sequence-number invariants on the SecureMessage envelope, and end-to-end loopback integration that pairs `OutboundConnection` with `InboundConnection` over real loopback `Socket` pairs (with `@Timeout(SEPARATE_THREAD)` so a hung integration fails the run instead of the whole JVM).

Manual on-device interop is documented as Markdown checklists under `docs/testing/`:
- `docs/testing/interop-neardrop-macos.md` — reference implementation on Mac.
- `docs/testing/interop-stock-quick-share-android.md` — Pixel + Samsung coverage.

### Pre-merge debug-loop regression

As the final test step before merging any PR that changes discovery, advertised device names, BLE initial-control, mDNS gating, Wi-Fi Direct upgrade, safe-disconnect, or payload transfer behavior, run the real-device debug loop against one vanilla GMS Android device and one non-GMS Android device. Do not merge until every scenario below passes 5 consecutive times in both directions.

Matrix factors:
- Topology: same Wi-Fi, and different/no shared Wi-Fi. If two distinct APs cannot be controlled reliably through ADB, use a no-shared-LAN setup such as GMS device Wi-Fi off with mobile data on while the non-GMS device stays on Wi-Fi.
- File size: small file and large file.
- File count: single file and multiple files.
- Bada receiver name: default Android device name and customized advertised Bada device name.
- Direction: Bada/non-GMS to GMS Quick Share, and GMS Quick Share to Bada/non-GMS.

Acceptance criteria:
- Every matrix cell completes 5 consecutive successful transfers with no retries hidden between attempts.
- The receiver stores the expected number of files, with exact byte sizes for each payload and no stale files counted from earlier attempts.
- The customized Bada name is visible and selectable from the GMS sender before GMS-to-Bada transfers.
- Both same-Wi-Fi LAN paths and no-shared-LAN BLE/Wi-Fi Direct paths are exercised.
- On failure, capture the relevant logcat tags from the On-device debugging section and, for vivo/Funtouch devices, also pull `getExternalFilesDir(null)/libredrop-outbound.log` before changing code.

## Conventions

- **Branch names**: `<type>/<short-description>` where type is `feature`, `bugfix`, `hotfix`, `refactor`, `docs`, `test`, or `chore`. Issue-scoped branches include the issue number, e.g. `bugfix/issue-83-discovery-real-devices`.
- **Commit / PR messages**: English only. No AI attribution lines (no `Co-Authored-By: Claude`, no `Generated with` blurbs). Use the `feat:` / `fix:` / `chore:` / `refactor:` / `docs:` / `test:` prefix that matches the change.
- **License headers**: the project is `GPL-3.0-or-later` (see `LICENSE`). New source files start with a block comment holding `Copyright 2026 Bada contributors.` and `SPDX-License-Identifier: GPL-3.0-or-later`. Files vendored from other projects (the Google `.proto` files, the Gradle wrapper) keep their original Apache-2.0 headers.
- **Release process**: when preparing a release, make the Git release tag version match the app version defined in Gradle. In this repo, the source of truth is `app/build.gradle.kts` `defaultConfig.versionName`; if you bump the release tag to `vX.Y.Z`, update `versionName` to the same `X.Y.Z` variant string in the same change and verify they stay aligned. Also add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (at most 500 characters, plain text, named after the new `versionCode`) in the same release-bump change so the F-Droid listing shows the release notes.
- **Merge strategy**: squash-merge (`gh pr merge <N> --squash --delete-branch`) is the default. The `--delete-branch` flag will fail to delete the local branch if a worktree is using it; clean up the worktree afterwards with `git worktree remove --force <path>`, then `git branch -D <branch>`.
- **Worktrees**: parallel work uses sibling worktrees at `../wt-epic-<E>-issue-<N>` or `../wt-issue-<N>`. Always copy `local.properties` from the primary tree (it's gitignored): `cp /Users/kyujin/Projects/LibreDrop/local.properties .` — Android builds need it for `sdk.dir`.
