# Changelog

## 20261123.01

- **Introducing the Material 3 Expressive theme** - Now you can switch to Google's Material 3 Expressive design in Settings > Theme, with vibrant colors, buttons that change shape, and spring motion. On Android 12 and later, you can also turn on Wallpaper colors to match the app's colors to your wallpaper. Bada stays the default theme and looks the same as before. (#326, #327)
- **Fixed the "received_file" name on files from a Mac or Chromebook** - Now you can receive files from NearDrop on a Mac or from a Chromebook with their original names. Before, they were saved to Downloads as "received_file" with no file extension. (#324, #328)

## 20261102.01

- **Improved messages when a send stops** - Now you can see why a send ended early: you cancelled it, the other person closed or stopped it, or the other phone is set to receive files only from contacts or from its own devices. In that last case, the message shows which Quick Share setting to change. (#319, #320)
- **Introducing our new logo** - Now you can see the bada logo at the top of the home screen. It is black in light mode and white in dark mode. (#323)
- **Fixed failed sends to a Galaxy phone on another network** - Now you can send files from Bada to a Galaxy phone that is not on your Wi-Fi. Before this update, these transfers reached 100% and then failed. The send screen also shows "Sent successfully" at the end of every transfer, including the few that start over Bluetooth Low Energy. (#314, #316, #322)
- **Fixed duplicate entries for your phone** - Now you can find your phone listed once on Windows and Galaxy share screens. Before, a new copy of your phone appeared after each transfer, and on Windows the list kept getting longer while it was open. (#197, #306, #315, #321)
- **Fixed the 1980 date on files sent to Windows** - Now you can send files to a Windows PC and keep their original modified dates. Before, Windows showed January 1, 1980 for every received file. (#310, #318)
- **Fixed cut-off text on two-line buttons** - Now you can read the whole label on buttons whose text wraps onto a second line. Before, the second line was cut off. (#307, #317)
- **Fixed oversized logs during large receives** - Now you can receive large files with much smaller diagnostic logs. Before, one 2.7 GB transfer wrote about 12 MB of log lines. (#304, #308)

## 20261007.01

- Send links and text shared from another app (YouTube, a browser, a chat app) over Quick Share instead of stopping on the "unsupported" screen: a whole http(s) link goes out as a URL the receiver can open, anything else as plain text, and the send sheet shows the host or a one-line preview. (#301, #302)
- Show a device-type icon for each peer in the send picker (laptop, tablet, or phone) instead of the same phone glyph for every device, and keep a real device type from being overwritten by a later BLE observation that carries none. (#277, #297)
- Fix the receive progress bar stalling near empty while the percent label counted up on fast Wi-Fi LAN transfers; the bar no longer restarts its animation on every payload chunk. (#298, #303)

## 20260914.01

- Add a master on/off switch at the top of Settings: off stops the receiver service entirely (no mDNS, no BLE advertisement, no listener) and every path that could bring it back honours the choice, while the receive tab greys out the visibility pill and says why. The Name Card entry is hidden until that flow is usable end to end. (#239, #293)
- Keep servicing the LAN channel while a receiver-side Wi-Fi Direct upgrade offer is pending and make the upgrade accept cancellable, so a stock sender that ignores the offer no longer stalls the transfer until the receiver gives up. Bug reports now include the inbound diagnostics log. (#285, #288, #289)
- Advertise real Wi-Fi band support and the current STA frequency to the peer on ConnectionRequest, UPGRADE_PATH_REQUEST and SAFE_TO_CLOSE_PRIOR_CHANNEL, so a stock group owner can form a 5 GHz Wi-Fi Direct group instead of pinning Bada senders to 2.4 GHz. (#287, #292)
- Show the Bluetooth-off warning in the send picker whenever Bluetooth is off, not only while the peer list is empty, with an inline button to turn it on. (#290, #291)
- Darken the night palette one step and pin the page background below the cards so the layering reads correctly in dark mode, stopping short of pure black to avoid OLED smearing. (#280, #294)

## 20260830.01

- Rewrite the Name Card exchange: set up a personal contact card in Settings and exchange it Bada-to-Bada with an NFC tap. (#251)
- Present the incoming-transfer consent as a bottom sheet that opens by itself the moment a transfer arrives, floating over whatever is on screen in its own task; the notification becomes a plain banner (no clipped buttons on OEM shades) whose tap opens the same sheet, and the completed-state photo blur now fills the sheet shape. (#279)
- Add an instant pressed wash to every frosted button so taps read immediately, including the send sheet's Cancel/Done plate where the ripple was invisible over the backdrop blur. (#278)
- Fix the send picker's peer-device names to inherit the DayNight theme text color instead of remaining dark in night mode. (#275)
- Harden the Bluetooth-to-Wi-Fi-Direct bandwidth upgrade: solicit only at upgrade-loop entry while still on Bluetooth, scale the pre-payload offer wait by time since the entry request, and track prior-channel teardown commitment on both roles. (#265, #266, #268)
- Stop MdnsAdvertisementGate from flooding the diagnostics log during peer sessions. (#269)

- 2026-11-28 16:21 — Document proposed iPhone-to-Bada App Clip receive flow, source adoption map, protocol and deployment requirements; documentation checks only, no runtime support added.

- 2026-11-28 17:54 — Implement Bada App Clip Android receiver and native iOS sender source; Android assembly and 52 JVM/Robolectric tests pass, with the original unchanged NSD harness failure retained in the journal. APK SHA256 3d5fa8aca60f2310eb07d2b55c32712130a461cf5e2c99f046e0a292221f1ff4 is delivered separately, excluded from Git. Native compilation, signing/domain setup, device UI transfer, terminal teardown ordering and session-qualified consent remain pending.
