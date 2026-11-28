# Proposal: receive from an iPhone using an App Clip

Status: proposal for maintainer discussion, based on Bada
`bcb862369515a8f640af8d5aded6785d7bb1e07a`. This document adds no executable
feature. Bada's current compatibility statements still apply.

## The feature request

Let someone with an iPhone send selected photos and videos to Bada without
first installing an iOS app. The Android user chooses **Receive from iPhone**,
then the iPhone user taps the Android phone or scans its QR code, opens an
iOS App Clip, selects media, and approves joining a temporary Wi-Fi network.
Bada asks its user to accept the offer before saving any files.

NFC and QR carry the invitation. Wi-Fi carries the media. The proposed first
version sends from iPhone to Android; it does not add AirDrop, AWDL, background
iPhone discovery, or a general no-install iPhone file receiver.

## Existing implementation to adapt

The same user flow has an implementation in
[LocalSend PR #3369](https://github.com/localsend/localsend/pull/3369), with
[website PR #185](https://github.com/localsend/website/pull/185). Both are open
drafts as of 2026-11-28. The app PR explicitly reports that iOS device testing
has not been completed. Its results must not be presented as Bada results.

Use the fixed app revision
[`f82d092d5fd506d45ec0ee789d4929c5b55ce6c0`](https://github.com/IvanChanPing/localsend/tree/f82d092d5fd506d45ec0ee789d4929c5b55ce6c0)
and website revision
[`20e943b028a58dfcc01394b41a91a34a7d994100`](https://github.com/IvanChanPing/website/tree/20e943b028a58dfcc01394b41a91a34a7d994100)
when reviewing or porting the feature. Preserve the applicable source license
and notices when importing code; this proposal imports no implementation.

| Reference at the app revision above | Reusable responsibility |
| --- | --- |
| `docs/APP_CLIP_DESIGN.md` | Ordered flow, invitation, bootstrap, transfer and lifecycle contracts. |
| `docs/APP_CLIP_DEPLOYMENT.md` | Parent/clip capabilities, website association and release checks. |
| `app/ios/AppClip/AppClipInvocation.swift` | Strict invocation URL parsing. |
| `app/ios/AppClip/AppClipHotspot.swift` | User-approved, temporary hotspot join. |
| `app/ios/AppClip/AppClipBootstrap.swift` | Restricted WebKit bootstrap. |
| `app/ios/AppClip/AppClipReverseDownloadServer.swift` | Bounded LocalSend v2 reverse-download server. |
| `app/ios/AppClip/AppClipTransferCoordinator.swift` | Selection, staging, transfer and cleanup coordination. |
| `app/ios/AppClip/AppClipRootView.swift` | Native sender UI. |
| `app/ios/AppClipTests/AppClipProtocolTests.swift` | Protocol tests to carry forward with the port. |
| `app/android/app/src/main/kotlin/org/localsend/localsend_app/appclip/` | Authenticated bootstrap and host-lifecycle reference. |
| `.github/workflows/ios_app_clip.yml` | Existing macOS build/test workflow reference. |

Do not copy LocalSend's Flutter/Rust platform bridge into Bada. Its receiver
calls LocalSend v2 HTTP endpoints; Bada's Quick Share receiver expects Nearby
frames and UKEY2. Those are different protocols. The missing integration is a
Bada-side HTTP receive adapter plus an iOS parent app and embedded App Clip.

## Fit into Bada

The proposed mode is opt-in and owns one transfer session. Keep it separate
from Quick Share's wire protocol and discovery state. Reuse these existing
owners rather than adding parallel versions of their capabilities:

| Bada owner | Proposed use and required boundary |
| --- | --- |
| `app/.../ui/SendReceiveFragment.kt` | Entry point for the new receive action and explicit user-visible prerequisites. |
| `app/.../nfc/BadaNdefApduService.kt` and `NdefTagCodec.kt` | Existing Type-4 URI tag path; publish the active invitation and clear it on teardown. |
| `app/.../nfc/NfcPreferredService.kt` | Coordinate foreground HCE ownership. Its current preference targets `BadaTapHceService`, so it cannot be assumed to select the NDEF service for this mode. |
| `discovery-android/.../wifi/hotspot/HotspotPlatform.kt` | `HotspotController` and `HotspotReservation` already describe credentials, a listening socket and idempotent teardown. Adapt through this lifecycle seam. |
| `core-protocol/.../payload/FileDestinationFactory.kt` | Preserve the existing open/commit/abort lifecycle for destinations. Do not introduce Android dependencies into the core module. |
| `service-android/.../downloads/MediaStoreDownloadsFactory.kt` | Integrate the HTTP adapter with Bada's save pipeline and selected destination policy, after checking the concrete factory/caller contract. |

Paths in this table abbreviate the existing `dev/bluehouse/bada` package.
The new HTTP adapter belongs outside the Quick Share protocol implementation;
its exact module placement is a maintainer decision.

One required security change is already visible in the existing NFC owner:
`BadaNdefApduService.refreshNdefForCurrentLink()` logs the complete current
URL. An App Clip invitation contains hotspot credentials and a session key.
Redact that path and audit its callers before ever putting such an invitation
into `NfcLinkHolder`. Do not add another service for the same NDEF AID merely
to bypass the existing owner.

## Proposed ordered flow

1. Android user chooses **Receive from iPhone**. Check Android 8.0+, hotspot
   support, applicable Wi-Fi/location and notification permissions, and transfer
   availability. Show missing prerequisites; NFC is optional because QR remains.
2. A foreground host owns a fresh 16-byte session ID and 32-byte random key,
   local-only hotspot reservation, bootstrap listener and invitation lifetime.
3. Read the actual hotspot SSID/passphrase and reachable private IPv4 address.
   Never assume a fixed gateway. Publish the same invitation as QR and one
   Type-4 NDEF URI record only after the host is ready.
4. iPhone reads the invitation and iOS offers the configured Bada App Clip.
   If the parent app is installed, it must handle the same URL and sender flow.
5. iOS validates the exact configured HTTPS origin/path and all fields before
   displaying the destination or attempting a network operation.
6. The user selects photos/videos with PhotosPicker. Stage every selected item
   in temporary app-owned storage before switching Wi-Fi, including items that
   require an iCloud download. Surface selection/staging failures.
7. On **Send**, request the hotspot join using `NEHotspotConfiguration` with
   `joinOnce: true`. Show denial as a user-visible result.
8. Start a Wi-Fi-only `NWListener` on iPhone. A nonpersistent `WKWebView` sends
   the authenticated bootstrap to the exact Android private-IP candidates.
   Forbid redirects and navigation to other origins.
9. Android validates and atomically consumes the bootstrap, records the iPhone
   address from the accepted socket, and retains the result across UI recreation.
10. Android connects back to the iPhone HTTP listener to request the file offer.
    Convert that offer into Bada's receive UI. Ask **Accept** or **Decline**;
    requesting metadata does not authorize requesting file bytes.
11. After acceptance, stream each selected file to the established destination,
    check exact length, then commit it. Abort incomplete targets. Keep failed
    files retryable without duplicating already committed files.
12. Explicit cancellation, expiry and completion release all resources once:
    clear invitation/HCE, close sockets, cancel unfinished writes, release the
    hotspot, close iOS listeners, remove the temporary Wi-Fi configuration and
    delete staged media. Keep normal Quick Share transfers isolated.

This ordering preserves the source design's essential App Clip networking
choice. [Apple TN3179](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy)
states that App Clips cannot perform local-network operations, outgoing TCP
requires that access, incoming TCP acceptance does not, and WebKit-originated
traffic is exempt. A direct App Clip `URLSession` upload to Android is therefore
not an equivalent port. The exact WebKit/listener/hotspot flow still needs a
signed physical-iPhone test; the simulator does not model local-network privacy.

## Contracts to preserve or version explicitly

The reference design specifies the following. A Bada implementation must either
preserve these values on both ends or introduce an explicitly matched revision;
renaming only the Android side would break interoperability with the Swift code.

- **Invitation:** HTTPS, maximum 1,024 UTF-8 bytes, exactly one each of `v=1`,
  `sid`, `k`, `ssid`, `pass`, `hosts`, `bp` and `name`. Session ID/key are
  unpadded base64url, decoding to 16/32 bytes. SSID is 1–32 UTF-8 bytes,
  passphrase 8–63, display name 1–80, port 1–65535, and hosts are 1–4 unique
  canonical RFC1918 IPv4 literals. Reject missing, duplicate and unknown fields.
- **NFC:** AID `D2760000850101`, CC file `E103`, NDEF file `E104`, one URI
  record, no Android Application Record. QR and NFC expose the identical URL.
- **Bootstrap:** `POST /api/localsend/app-clip/v1/bootstrap`, exact
  `application/octet-stream` body of 75 bytes: version(1), session ID(16),
  listener port(2), Unix milliseconds(8), nonce(16), HMAC-SHA256(32).
  Integers use big-endian order. The MAC covers the first 43 bytes.
- **Authentication:** Constant-time MAC/session checks, 120-second timestamp
  tolerance and one accepted callback per attempt. Return 202 for the stored
  first result, 409 for replay, 403 for authentication failure and 400 for
  malformed input. Do not trust a body-provided peer IP.
- **Download capability:** Unpadded base64url of
  `HMAC-SHA256(key, "localsend-app-clip-download-v1")`.
- **Transfer API:** `POST /api/localsend/v2/prepare-download?pin=...`,
  `GET /api/localsend/v2/download?sessionId=...&fileId=...`, and
  `POST /api/localsend/v2/cancel?sessionId=...`. The prepare response contains
  `info`, `sessionId`, and a `files` map with `id`, `fileName`, `size` and
  `fileType`. Implement the existing DTO, not Nearby payload framing.
- **Bounds:** The source design specifies 10,000 files, 4 GiB per file,
  20 GiB total, 255 UTF-8 bytes per name, bounded headers and disk streaming.
  Validate totals, IDs, safe filenames and declared versus actual sizes before
  committing; reject traversal, overflow and unknown IDs.
- **Lifetime:** The source ready window is 10 minutes and post-bootstrap
  approval window is 2 minutes. Use monotonic deadlines and a session generation
  for Android lifecycle decisions. A transient missing address or UI recreation
  must not be treated as completion or failure; recheck the authority after a
  named settle window. Explicit user cancellation remains actionable.

This reference uses HTTP inside the temporary Wi-Fi network. Bootstrap HMAC is
authentication, not media encryption, and this mode does not run UKEY2. Evaluate
that threat model explicitly before release; do not label it end-to-end
encrypted. Never log or persist invitation URLs, keys, hotspot passwords or
download tokens, including in website/CDN request logs or exception text.

## Apple app and website work

Bada needs its own iOS parent app, embedded App Clip, bundle identities, Apple
team, provisioning and App Store Connect experience. LocalSend's Apple team,
bundle IDs, App Store listing and domain are not Bada deployment values.

Share the native sender components between parent and clip, and process the
same invocation in both. Apple's
[capability guidance](https://developer.apple.com/documentation/appclip/choosing-the-right-functionality-for-your-app-clip)
requires the parent to offer the clip's functionality, permits Hotspot
Configuration, and limits background activity and PhotoKit access. Use the
system picker flow and test it in the signed clip. Do not promise arbitrary
Files access or durable no-install receipt on iPhone.

For a custom invocation domain, configure Associated Domains on both targets
and serve matching `appclips.apps` identifiers in
`/.well-known/apple-app-site-association`, following Apple's
[website association instructions](https://developer.apple.com/documentation/appclip/associating-your-app-clip-with-your-website).
Deploy the invocation/fallback page and configure its App Store Connect
experience. Make the domain, path and bundle identity build-time settings.
Stage launch testing before enabling the Android action in a release.

Keep a small native target and measure its archived uncompressed size against
Apple's applicable limit for the selected OS versions and physical NFC/QR
invocation method. A larger digital-only allowance is not automatically
applicable to this flow.

## Suggested implementation and acceptance gates

1. Agree on this additive mode and its HTTP compatibility boundary. Record
   the chosen identity/domain and source-license provenance before importing.
2. Port protocol tests for invitation parsing, bootstrap MAC/replay/expiry,
   NDEF reads and malformed input. Exercise real socket transfers, exact-size
   validation, cancellation and interrupted-destination cleanup.
3. Integrate Bada's foreground session, existing NFC/hotspot ownership and save
   destination lifecycle, with explicit consent, progress and recoverable errors.
4. Add the native iOS parent/clip targets, installed-parent invocation fallback,
   capabilities, simulator tests and macOS archive/size checks.
5. Deploy the website association and configure a test App Clip experience.
6. Use a real Android/iPhone pair: NFC and QR, first launch, installed-parent
   launch, picker/iCloud staging, hotspot approval/denial, accept/decline,
   exact-hash multi-file and large-file transfers, retry, cancellation,
   rotation, foreground/background transitions and teardown. Check ordinary
   Quick Share, QR pairing and Name Card for regressions.

Proposal validation consists of reviewing the source mapping and contracts.
No Bada Android compilation, iOS build, signing, deployment or UI transfer test
is represented by this document. Maintainer agreement on expanding the current
Apple-side scope is the first implementation decision.
