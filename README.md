# Lex

Use an Android phone as a touchpad and keyboard for your Windows PC. A local session also supports file transfers, screen viewing, clipboard text and media controls. Pairing works over Wi-Fi or a phone hotspot with the internet disconnected. The PC must be awake, signed in, and running the companion.

## Install the builds

**Current version · [v0.6.0](https://github.com/Zero378/lex/tree/v0.6.0)** · [Version history and older downloads](#version-history)

Update both apps for [picture in picture, live media controls and per-PC settings](#new-in-060). Install over your existing copies to keep your pairings. Battery sharing, ringing and player details are off by default. The [verification record](TESTING.md) includes SHA-256 checksums and test results.

### Android phone

On Android 8.0 or newer, download the APK and open **Downloads → Lex.apk**. If Android asks, allow your browser or file manager to install apps from this source. Tap **Install** (or **Update**) and then **Open**. This APK is debug-signed for sideloading. [Download Lex.apk](https://github.com/Zero378/lex/raw/refs/heads/main/out/android/Lex.apk)

### Windows PC

On x64 Windows 10 (version 1809 or later) or Windows 11, download the unsigned, self-contained executable. Before updating, close the main window or right-click the tray icon and select **Exit Lex**. With the file saved as `Downloads\Lex.Windows.exe`, run the PowerShell commands below to install and start the companion under your Windows account. [Download Lex.Windows.exe](https://github.com/Zero378/lex/raw/refs/heads/main/out/windows/Lex.Windows.exe)

~~~powershell
$lexDir = Join-Path $env:LOCALAPPDATA 'Programs\Lex'
$lexExe = Join-Path $lexDir 'Lex.Windows.exe'
New-Item -ItemType Directory -Force $lexDir | Out-Null
Copy-Item (Join-Path $env:USERPROFILE 'Downloads\Lex.Windows.exe') $lexExe -Force
Start-Process $lexExe
~~~

The install guide is also available from the Windows sidebar and the Android connection screen. During a phone session, open **Controls → Install guide**.

### Install from a checkout

The packaged files in this repository are `out/windows/Lex.Windows.exe` and `out/android/Lex.apk`. To use these copies, run the following from the repository root on Windows. For the phone install, connect it by USB, enable USB debugging, authorize the PC and put Android SDK Platform-Tools’ `adb` on your path.

~~~powershell
$lexDir = Join-Path $env:LOCALAPPDATA 'Programs\Lex'
New-Item -ItemType Directory -Force $lexDir | Out-Null
Copy-Item '.\out\windows\Lex.Windows.exe' $lexDir -Force
Start-Process (Join-Path $lexDir 'Lex.Windows.exe')

adb install -r '.\out\android\Lex.apk'
adb shell am start -n dev.lex.remote/.MainActivity
~~~

## Version history

Each [Git tag](https://github.com/Zero378/lex/tags) points to the original source and both builds for that version. Use the downloads from the same row to get a matching pair.

| Version | Build commit | Main changes | Android | Windows |
| --- | --- | --- | --- | --- |
| [v0.1.0](https://github.com/Zero378/lex/tree/v0.1.0) | [`6fef66f`](https://github.com/Zero378/lex/commit/6fef66fe3a3bbb6dd9e0ef75be117b49c9c98235) | First release with offline pairing, remote input, files, screen viewing and encrypted relay access | [APK](https://github.com/Zero378/lex/raw/refs/tags/v0.1.0/out/android/Lex.apk) | [EXE](https://github.com/Zero378/lex/raw/refs/tags/v0.1.0/out/windows/Lex.Windows.exe) |
| [v0.2.0](https://github.com/Zero378/lex/tree/v0.2.0) | [`9187ff6`](https://github.com/Zero378/lex/commit/9187ff6e6454f8c9aaeea813442c77c441354635) | Redesigned controls, full-screen viewing, faster uploads and in-app install guides | [APK](https://github.com/Zero378/lex/raw/refs/tags/v0.2.0/out/android/Lex.apk) | [EXE](https://github.com/Zero378/lex/raw/refs/tags/v0.2.0/out/windows/Lex.Windows.exe) |
| [v0.3.0](https://github.com/Zero378/lex/tree/v0.3.0) | [`7f5ecdc`](https://github.com/Zero378/lex/commit/7f5ecdce9946303531c56162d267062bf6e359bd) | Adaptive streaming, precision magnifier, screen pause, quick keyboard, presentation controls and batch downloads | [APK](https://github.com/Zero378/lex/raw/refs/tags/v0.3.0/out/android/Lex.apk) | [EXE](https://github.com/Zero378/lex/raw/refs/tags/v0.3.0/out/windows/Lex.Windows.exe) |
| [v0.4.0](https://github.com/Zero378/lex/tree/v0.4.0) | [`c2cec3b`](https://github.com/Zero378/lex/commit/c2cec3b77ca8a8043214e156c7a3e8c80aaa1be8) | Redesigned pairing, live permissions, touchpad preferences, media controls, shared text and file recipient checks | [APK](https://github.com/Zero378/lex/raw/refs/tags/v0.4.0/out/android/Lex.apk) | [EXE](https://github.com/Zero378/lex/raw/refs/tags/v0.4.0/out/windows/Lex.Windows.exe) |
| [v0.5.0](https://github.com/Zero378/lex/tree/v0.5.0) | [`4b2641a`](https://github.com/Zero378/lex/commit/4b2641a50cf35808c35eb3e31b16a4dcfcfb9d1e) | Smooth VP8 video, automatic reconnection and paged search for large folders | [APK](https://github.com/Zero378/lex/raw/refs/tags/v0.5.0/out/android/Lex.apk) | [EXE](https://github.com/Zero378/lex/raw/refs/tags/v0.5.0/out/windows/Lex.Windows.exe) |
| **[v0.6.0](https://github.com/Zero378/lex/tree/v0.6.0)** | [`f2ffc1b`](https://github.com/Zero378/lex/commit/f2ffc1b57e5dc33f1ea62b8f34c7e842d43f6bbc) | Picture in picture, Now playing, per-PC settings, optional phone status and Windows tray controls | [APK](https://github.com/Zero378/lex/raw/refs/tags/v0.6.0/out/android/Lex.apk) | [EXE](https://github.com/Zero378/lex/raw/refs/tags/v0.6.0/out/windows/Lex.Windows.exe) |

### Which version am I using?

- **Android** — In 0.4.0 and later, look under **Lex** on the connection screen or tap the page title during a session. You can also open **Settings → Apps → Lex** on Android.
- **Windows** — In 0.4.0 and later, check the sidebar under **Lex**. You can also right-click `Lex.Windows.exe` and open **Properties → Details → File version**. The first release, v0.1.0, used the .NET default `1.0.0.0`. The current executable shows `0.6.0.0`.
- **Source checkout** — Run these commands in the repository to fetch the tags, show the nearest release and identify your exact working revision.

~~~sh
git fetch origin --tags
git describe --tags --match "v[0-9]*" --abbrev=0
git describe --tags --match "v[0-9]*" --always --dirty
~~~

For example, `v0.3.0-1-gabcdef0` means your checkout is one commit past v0.3.0 at commit `abcdef0`. A `-dirty` suffix indicates uncommitted changes to tracked files.

## New in 0.6.0

| Choose how each PC opens | See what is playing |
| --- | --- |
| <img src="docs/images/customize.png" width="315" alt="Customize PC with the Screen start page selected and separate battery and ringing switches"> | <img src="docs/images/now-playing.png" width="315" alt="Track title, progress slider, ten-second jumps, playback, volume and clipboard controls"> |

- **Personalize a PC** from **⋯ → Customize PC**, or tap the page title during a session. Set a nickname and pick a start page. A first connection still opens the touchpad. Shared documents open Files first. If your preferred page lacks permission, Lex opens Touchpad or Controls.
- **Find a phone nearby** by enabling **Ring this phone** in Customize PC. With a local session and sound on, select **Devices → Ring phone** on Windows. Either side can stop it. Ringing lasts up to 15 seconds, respects silent mode and Do Not Disturb, and has a 30-second cooldown between starts. **Share battery** separately shows charge level and charging status on Windows during a session.
- **Control playback** from **Controls**. In Windows **Devices**, enable **Show Now playing** for this phone and apply permissions to share track details. With input access and a compatible player you can drag the slider or jump ten seconds. Hold volume up or down to repeat. Basic media keys work with input permission alone. Audio stays on the PC.
- **Keep the PC visible** from **Screen → Display → Picture in picture** on supported phones. The floating window is view-only. Expand it using Android’s controls. VP8 uses a smaller picture while floating and restores the normal size when expanded.
- **Keep Lex running on Windows** with **Move to tray**. Double-click the icon or launch Lex again to reopen it. Right-click the icon to pause screen sharing, disconnect or quit. Closing the main window exits Lex.
- **Remove an old PC** from **⋯ → Forget PC**. If names match, compare the PC ID with the one in the Windows sidebar. This removes the saved address, routes and preferences on this phone and stops queued transfers. Files stay in place. Use **Revoke phone** on the PC to withdraw trust.

The full-screen playback panel keeps the timeline and controls within reach in landscape.

<img src="docs/images/playback.png" width="720" alt="Full-screen desktop with track position and playback controls side by side">

*These Android screenshots use simulated desktop and player data.*

## New in 0.5.0

| Smooth playback | Jump to a page |
| --- | --- |
| <img src="docs/images/video.png" width="315" alt="Display menu with Smooth and Video 30 FPS options"> | <img src="docs/images/browse.png" width="315" alt="Inline page selector and two selected files in a simulated 10,000-file folder"> |

*Android screenshots show sample data from a simulated session.*

- **Watch motion.** In **Screen → Display**, select **Smooth** for up to 60 FPS, then **Full screen**. Choose **Stream stats** to see how many frames the phone displays against the target. **Video · 30 FPS** uses a larger image at a lower rate. Both use VP8 compression. Screen sharing carries video only.
- **Recover a session.** If the network drops, Lex releases held input and tries to reconnect up to four times. It resumes interrupted transfers and reopens the viewer when it was visible. Tap **Cancel** on Android or **Stop reconnecting** on the PC to end the attempt. An explicit Windows disconnect requires a new manual connection.
- **Find a file.** Search and sort the entire shared folder on the PC. Android loads up to 48 entries at a time. Use **Previous** and **Next**. For three or more pages, tap the file range to enter a page or jump to the first or last page. **Refresh** rescans the folder and clears the selection.

## New in 0.4.0

| Connect | Touchpad | Connection details | Controls |
| --- | --- | --- | --- |
| ![Connect to a PC by QR or IP](docs/images/first-use.png) | ![Touchpad with click buttons and settings](docs/images/touchpad.png) | ![Connection details with response time and PC permissions](docs/images/session.png) | ![Media and clipboard controls](docs/images/controls.png) |

*Android screenshots use a simulated session. The [KDE Connect and Phone Link review](docs/Feature-review.md) explains the design decisions and ranks ideas for future releases.*

- **Find a PC.** A saved computer that answers discovery now shows **Nearby** with its current address. Choose **Local** to try this address first. Windows shows the time remaining to scan the pairing code.
- **Check access.** During a session, tap the page title to see the route, round-trip time and permissions. Use **Devices** on Windows to change them.
- **Share a link.** Select text or a URL on Android and choose **Share → Lex**. Connect if needed, check the PC name and tap **Copy to PC** or **Discard**. Enable **Share clipboard** on Windows first. The limit is 16,000 characters. Links stay as plain text.
- **Send files.** Check the recipient in **Files** on Windows. Lex asks for confirmation if the connected phone differs from the selection in **Devices**. A changed recipient while picking files stops the send. The Android **Files** badge counts pending transfers.

## New in 0.3.0

[Read the design research](Research.md) for the touch interaction findings, protocol choices, comparison with other apps and additional screenshots.

![Precision mode with an offset magnifier](docs/images/precision.png)

*Simulated Android screen with a sample schedule and illustrative stream statistics.*

## Pair and move the cursor offline

1. Connect both devices to the same LAN, or turn on your phone’s Wi-Fi hotspot and connect the PC to it. For the WAN-unplugged test, leave the router powered and unplug its internet cable.
2. In the Windows sidebar, open **Devices** and select **Pair a phone**. This opens a two-minute pairing window and displays a QR code and the PC’s LAN addresses.
3. Open Lex on the phone. Choose the nearby PC, scan its pairing QR code, or enter one of its displayed LAN addresses manually.
4. Compare all three groups of the confirmation code on both devices. When they match, select **Codes match** on each. The phone connects and shows **Local**. Slide a finger across **Touchpad** to move the Windows cursor.

If the PC does not appear, refresh the nearby PC list on the phone. QR and manual entry bypass discovery. Both devices must be able to reach each other on the LAN. Guest Wi-Fi with client isolation can block this.

If Windows Firewall blocks the connection, run the following once in an **administrator PowerShell** on the PC. These inbound rules apply to the installed executable and devices on its local subnet, including a phone hotspot marked Public by Windows.

~~~powershell
$lexExe = Join-Path $env:LOCALAPPDATA 'Programs\Lex\Lex.Windows.exe'
New-NetFirewallRule -DisplayName 'Lex local discovery' -Direction Inbound -Action Allow -Program $lexExe -Protocol UDP -LocalPort 47830 -RemoteAddress LocalSubnet
New-NetFirewallRule -DisplayName 'Lex local session' -Direction Inbound -Action Allow -Program $lexExe -Protocol TCP -LocalPort 47831 -RemoteAddress LocalSubnet
~~~

## Use a paired PC

Each new phone starts with input access. Select the phone in **Devices**, choose its permissions, and select **Apply permissions**. One phone can control the PC at a time.

| Task | How to use it |
| --- | --- |
| Mouse and keyboard | Tap to click, tap twice to double-click, tap with two fingers to right-click, slide two fingers to scroll, or hold and drag. Tap the sliders beside **Right click** to adjust **Sensitivity**, **Reverse scrolling** and **Tap feedback**. Optional **Pointer acceleration** slows precise movements and boosts fast swipes. In **Keyboard**, enter Unicode text and tap **Send text**. Tap a modifier to hold it and tap again to release it. |
| Send files to Windows | Enable **Send and retrieve files**. Choose **Lex** in Android’s Share menu or use **Files → Send files to PC**. Windows saves to the folder shown in **Files → Receive on this PC**. Select **Open folder** to view it. |
| Retrieve files on Android | On the phone, choose **Files → Phone receive folder** and select a writable subfolder that supports renaming. Drop files onto the companion window to offer them to the connected or selected phone. To browse later, choose **Choose shared folder…** on Windows, then **Refresh** and **Retrieve** on the phone. |
| Retrieve a batch | In **Files on PC**, search by name or extension. The sliders sort by name or size. Tap **Select**, tick files or use **Select shown**. Selections carry across pages, searches and sort changes. **Select shown** applies to the visible page. Review the combined size and tap **Retrieve**. **Done** exits selection without downloading. |
| Manage a transfer | On Android, **Files** shows preparation, direction, bytes, transfer rate when available, and verification. Use **Cancel** to stop a transfer, then **Resume** to continue or **Dismiss** to clear it. Canceling during preparation discards the staged copy. Use **Replace file** to approve an overwrite. Reconnect to resume interrupted jobs. Expand **Recent transfers** for completed items, which show **Verified** after SHA-256 verification. On Windows, **Files → Transfer activity** shows the file, byte count and percentage, with **Pause active transfers** underneath. |
| View a monitor | Enable **View screen**, then open **Screen**. Tap **Full screen** for landscape. Tap with two fingers to bring back the hidden controls. **Display → Fill display** removes the black bars by cropping the edges. See [Full-screen controls](#full-screen-controls) for zoom and monitor selection. |
| Present slides | Focus your slide deck on the PC, then open **Controls → Presentation remote**. **Start show** sends F5 and starts the phone timer. Use the arrows to navigate, **Black slide** to send B and **End show** to send Esc. The active Windows app determines what those keys do. Leaving the remote closes its timer. |
| Clipboard and playback | Enable **Share clipboard** and open **Controls**. Choose **PC to phone** or **Phone to PC** to copy the clipboard in that direction. Input access enables volume and playback buttons. |

**Devices → Pause screen sharing for all phones** stops sending new pictures until you uncheck it or restart the companion. The phone clears its viewer when the pause reply arrives. File, input and clipboard permissions stay active.

**Disconnect session** ends the current session, including its file, screen and player connections. During a network interruption, **Stop reconnecting** closes the 45-second recovery window. **Revoke phone** also removes the phone’s trust. Windows releases injected keys and mouse buttons on disconnect or after the idle timeout for a silent link failure.

Changing the receive or shared folder in Windows ends the current session. Reconnect from your phone to use the new folder.

## Full-screen controls

Open **Screen → Full screen**. The app rotates to landscape and hides the controls after a few seconds. A two-finger tap shows or hides them. Select **Display → Keep controls visible** to disable the timeout. Use Android Back or **Exit full screen** to return.

- With input permission, tap the playback icon to control the PC while watching. Tap outside the panel or use Back to dismiss it.
- **Display → Fit entire screen** shows the whole desktop. **Fill display** uses the full phone screen while preserving the monitor’s proportions. Reselect either mode to reset zoom.
- **Touch** lets you tap the image to click and hold to right-click. Pinch to zoom and drag to pan. Tapping a black border does nothing.
- **Touch → Precision** lets you move a green crosshair by dragging. The magnifier appears during the drag. Lift your finger, then tap anywhere on the image to click at the crosshair. Hold to right-click. Use two fingers to pan while zoomed. The white arrow shows the last visible Windows pointer on this monitor.
- Use the current input menu (**Touch** or **Precision**) to open **Quick keyboard** without leaving the picture. **View only** disables clicks and typing in this viewer. The PC still enforces its permission settings.
- **Display → Smooth** targets a rate that divides evenly into the phone's display refresh where possible. A 60 or 120 Hz display targets 60 FPS. A 90 Hz display targets 45 FPS. Actual motion depends on the source, PC capture and encoding speed, network and phone decoder. **Video · 30 FPS** can help when playback stutters.
- **Display** also lets you switch monitors and select **Auto** for adaptive JPEG quality, **High detail** for fine text or **Low data** for a smaller, slower picture. Lex remembers the quality, fit and input choices per PC and route. New local profiles start on Smooth. Internet profiles start on Auto. If a saved profile still shows Auto after updating, select Smooth once. If video is unavailable, Lex falls back to JPEG.
- **Display → Stream stats** shows resolution, displayed video FPS and target or fresh JPEGs per second, compressed image traffic and the latest control ping. A still desktop can show zero new images while Lex continues checking for changes.

## Connect over mobile data

Before leaving home, configure a reachable direct address, a self-hosted relay, or both under **Internet access** on the PC. Enable **Allow internet access** for the specific phone, apply its permissions and connect locally once to sync its routes. On mobile data, select **Internet** on the paired PC’s card. Lex prefers the direct route and falls back to the relay when the direct connection is unavailable. To test the relay, open the paired PC’s **⋯** menu and select **Force relay**. Both devices display the active route. [Direct routing and self-hosted relay setup](relay/README.md)

## Build from source

Run these commands in PowerShell at the repository root. Building requires the **.NET 10 SDK**, **JDK 17**, and the **Android SDK Command-line Tools**. Set `JAVA_HOME` and `ANDROID_HOME` to your JDK and Android SDK directories, and put `sdkmanager` and `adb` on your path. The first build downloads dependencies. The checked-in [x64 VP8 library](pc/native/README.md) is bundled into the EXE. The linked instructions cover rebuilding it on Linux.

~~~powershell
dotnet publish .\pc\Lex.Windows\Lex.Windows.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:EnableCompressionInSingleFile=true -p:DebugType=None -o .\out\windows

sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-35" "build-tools;34.0.0"
.\android\gradlew.bat -p android :app:assembleDebug :app:lintDebug
New-Item -ItemType Directory -Force .\out\android | Out-Null
Copy-Item .\android\app\build\outputs\apk\debug\app-debug.apk .\out\android\Lex.apk -Force
~~~

On Linux or macOS, use `./android/gradlew -p android :app:assembleDebug :app:lintDebug`. You can cross-publish the Windows executable by passing `pc/Lex.Windows/Lex.Windows.csproj` and `-o out/windows` to the same `dotnet publish` command.

## Project and test records

- [KDE Connect and Phone Link comparison, screenshots and priorities](docs/Feature-review.md)
- [Screen viewing research and screenshots](Research.md)
- [Product requirements](PRD.md)
- [Architecture and protocol](Architecture.md)
- [Delivery milestones](Phases.md)
- [Test results and physical-device acceptance checklist](TESTING.md)
