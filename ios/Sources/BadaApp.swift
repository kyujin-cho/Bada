// Adapted from LocalSend PR #3369, revision f82d092d; Apache-2.0. See ../NOTICE.
// BadaClipApp is the native "Send with Bada" App Clip UI invoked by Android NFC or QR.
// It validates the capability URL, lets the user choose media, and delegates the private transfer.
// Protocol tests exist; signed App Clip launch and the complete tap-to-send UI remain unverified.
import SwiftUI

// Purpose: shared parent/clip entry; Invocation: the same configured HTTPS capability in both targets.
// Visual: instructions or the native media picker; invalid links show a redacted error panel.
// Contract: no invitation is a normal parent launch, not a terminal failure; no credentials are persisted.
// Verification: native project/Swift protocol suite; signed launch remains an Apple-device gate.
@main
struct BadaApp: App {
    @State private var invocation: AppClipInvocation?
    @State private var launchError: String?

    var body: some Scene {
        WindowGroup {
            Group {
                if let invocation {
                    AppClipRootView(invocation: invocation).id(invocation)
                } else if let launchError {
                    AppClipMessageView(icon: "exclamationmark.triangle", title: "Unable to open Bada", message: launchError)
                } else {
                    AppClipMessageView(icon: "iphone.and.arrow.forward", title: "Send with Bada", message: "On Android, open Receive from iPhone, then tap the phone or scan its QR invitation.")
                }
            }
            .onOpenURL(perform: handle)
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                guard let url = activity.webpageURL else {
                    launchError = "The App Clip invitation did not include a web address."
                    return
                }
                handle(url)
            }
        }
    }

    private func handle(_ url: URL) {
        do {
            let parsed = try AppClipInvocation.configured(url: url)
            if parsed != invocation { invocation = parsed }
            launchError = nil
        } catch {
            invocation = nil
            launchError = "The direct-transfer invitation is invalid or expired."
        }
    }
}
