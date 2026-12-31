# Interop test: receive by scanning a sender's QR code

Manual runbook for Bada as the **receiver** of a Quick Share QR-code
transfer: a stock Android sender shows a QR code, Bada scans it, and the
sender connects and sends without a consent prompt on Bada.

## What is being verified

1. **Scan** — `ScanQrActivity` (overflow menu, "Scan QR code", or a
   `https://quickshare.google/qrcode#key=...` link opened with Bada)
   decodes the code and calls `ReceiverForegroundService.startQrReceive`.
2. **Advertise** — `QrReceiveSession` adds the QR advertising token
   (type-1 TLV) to the EndpointInfo under a fresh endpoint id, and
   `QrSessionActiveHolder` lets mDNS publish without a BLE pulse.
3. **Handshake** — `InboundConnectionDriver` sends the
   `QrReceiverHandshake` tag in its PairedKeyEncryption and checks the
   sender's signature with `QrHandshakeVerifier`.
4. **Auto-accept** — `ConsentCoordinator` accepts a verified sender
   without a prompt and opens the receive sheet on its progress panel.

## Setup

- Sender: an Android phone with stock Quick Share (GMS). Note its GMS
  version in the results.
- Receiver: Bada, receiving switched on, camera permission granted.
- Both on the same Wi-Fi. Run each case once with Bluetooth on and
  once with it off on the receiver.

```bash
adb logcat -s LibreDropDiscovery LibreDropMdnsGate
adb shell cat /sdcard/Android/data/dev.bluehouse.bada.debug/files/bada-inbound.log
```

## Cases

| # | Steps | Expected |
|---|-------|----------|
| 1 | Sender: share a text, tap the QR code button. Bada: Scan QR code, point at it. | The scan screen closes; the receive sheet shows "Connecting to sending device…" with a spinner and Cancel. |
| 2 | Continue case 1. | The sender connects within a few seconds. No consent prompt on Bada. The sheet shows progress, then "Transfer complete" with the text and a Copy button. Inbound log: `QR sender signature verified=true`. |
| 3 | Repeat case 1 with a photo, then with three files. | Files land in Downloads with the exact byte sizes. |
| 4 | Scan, then tap Cancel on the sheet before the sender connects. | The sheet closes. The sender no longer lists Bada after about a minute. |
| 5 | Scan, then do nothing on the sender for 2 minutes. | The sheet closes by itself when the 120 s window ends. |
| 6 | Run case 2 twice in a row with the same sender. | The second scan also connects (it advertises under a new endpoint id). |
| 7 | Point the scanner at a QR code that is not a Quick Share code. | "That isn't a Quick Share QR code" hint; nothing starts. |
| 8 | Receiving switched off in Bada, then scan. | The scan screen says "Bada is off"; nothing starts. |
| 9 | Send normally (no QR) from the same sender afterwards. | Bada shows the usual consent prompt; it is not auto-accepted. |
