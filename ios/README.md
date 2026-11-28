# Bada native iOS sender and App Clip

`Sources` is shared by the parent app and its embedded App Clip. Both handle
the same HTTPS invitation and present the same native media sender. This is
the executable port of LocalSend PR #3369; see `NOTICE` for source provenance.

On a Mac with Xcode and XcodeGen:

```sh
cd ios
xcodegen generate
xcodebuild build -project Bada.xcodeproj -scheme BadaClip \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO
xcodebuild test -project Bada.xcodeproj -scheme Bada \
  -destination 'platform=iOS Simulator,name=iPhone 16' CODE_SIGNING_ALLOWED=NO
```

For a signed deployment, supply your own `DEVELOPMENT_TEAM`, `BADA_BUNDLE_ID`,
`APP_CLIP_INVOCATION_BASE_URL`, `APP_CLIP_ASSOCIATED_DOMAIN` and
`APP_LINK_ASSOCIATED_DOMAIN` build settings. The checked-in example.invalid
domain is deliberately not a production association. Register/provision
both identities, enable their matching capabilities, embed the clip in the
parent release, configure App Store Connect, and measure the archived clip
against Apple's applicable physical-invocation size limit.

Build the matching Android host with
`./gradlew :app:assembleDebug -PappClipInvocationBaseUrl=https://YOUR_DOMAIN/clip`.
Without a configured HTTPS URL the Android screen reports that setup is
missing. No LocalSend team, domain or App Store identity is borrowed.

The native clip and Android adapter use the same 75-byte authenticated
bootstrap and LocalSend v2 reverse-download API. This Bada port also advertises
`info.badaCommitAck=true` and requires
`POST /api/bada/app-clip/v1/complete?sessionId=...` after Android commits every
accepted file. The iPhone shows Sent only after that acknowledgement. Until
then served files remain downloadable, allowing destination failures to retry.

Android uses its existing hotspot, QR renderer, NDEF service and chosen-file
destination factory. NFC/QR contain short-lived credentials; do not log,
persist, copy to clipboard, or put those URLs in analytics. Media transfers
use HTTP inside the private Wi-Fi link; the bootstrap HMAC is not end-to-end
media encryption.

The website generator in `scripts/generate-app-clip-site.py` produces the
matching AASA and fallback page from real deployment identifiers. Configure
origin/CDN access logging to omit query strings before hosting it. The parent
must also have an `applinks` association so installed-app invocation reaches it.

Physical acceptance: NFC and QR launch, installed-parent launch, PhotosPicker
including iCloud-backed media, hotspot approval/denial, Android acceptance,
exact-hash multi-file/large-file transfer, destination failure and retry,
decline/cancel, rotation, backgrounding and restoration of normal networking.
Simulator/unit tests cannot establish App Clip local-network privacy behavior.
