# Changelog

## 20270101.01

- **Introducing receive modes** - Now you can choose when your phone receives files, right on the home screen: While open, On scan, or Always. While open stops receiving a few seconds after you leave Bada, and a transfer that is already running still finishes. On scan works the way Bada did before. You can also turn Bada off and on with the power button in the top bar. This replaces the on/off switch in Settings. (#348, #379)
- **Introducing QR code receiving** - Now you can receive files by scanning the Quick Share QR code on a Pixel or Galaxy phone. Tap the QR icon in the top bar and point the camera at the code. (#369, #370)
- **Introducing Russian** - Now you can use Bada in Russian. (#349)
- **Introducing our new app icon** - Now you can find Bada on your home screen by the "b" from its logo. The icon also supports themed icons on Android 13 and later. (#374, #377)
- **Improved Quick Settings tile** - Now you can start receiving with one tap on the Quick Settings tile. Before, the tile only opened the app. (#366, #367)
- **Improved Credits screen** - Now you can see the people who contributed code to Bada on the Credits screen. (#373, #376)
- **Improved scrolling in Settings** - Now you can scroll Settings and see the content fade out at the top and bottom of the list. Before, it was cut off in a hard line. (#375, #378)
- **Fixed failed transfers between phones on different networks** - Now you can send and receive more reliably when the two phones do not share a Wi-Fi network. Before, some of these transfers stopped partway with an error. (#353, #354, #355, #356, #357, #358)
- **Fixed sends that showed "Sent" when nothing arrived** - Now you can trust the result of a send that starts over Bluetooth Low Energy. Before, when the other phone never offered Wi-Fi Direct, Bada showed the send as complete although no file arrived. (#347, #351)
- **Fixed a freeze when the receiving phone has Wi-Fi off** - Now you can send to a phone with Wi-Fi turned off and keep using Bada. Before, the app could stop responding. (#350, #352)
- **Fixed Bada missing from the list on some Pixel phones** - Now you can receive from a Pixel phone that reads the older form of Bada's Bluetooth advertisement. Before, such a phone could not read the advertisement and did not list Bada. (#380)
- **Fixed D-Pad and arrow-key navigation** - Now you can move through the receive prompt and the send sheet with a D-Pad or keyboard arrow keys. Before, focus got stuck or closed the sheet. (#363, #365)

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
