# What Lex can learn from KDE Connect and Phone Link

12 December 2026 · [Lex 0.4.0](https://github.com/Zero378/lex/tree/v0.4.0) · [Verification record](../TESTING.md)

> **Update for 0.6.0** — [Per-PC start pages, battery status, local ringing and Now playing](../README.md#new-in-060) cover the first two recommendations and player controls from the third. Audio output selection remains open. Lex also adds pointer acceleration, picture in picture and a Windows tray menu.

> **Update for 0.5.0** — [Smooth screen viewing, signed reconnection and paged PC search](../README.md#new-in-050) are now implemented. The comparison below describes 0.4.0.

**Make the next action obvious for the computer in front of you.** At home this means finding the right PC after its address changes and getting straight to the touchpad. Away from home it means seeing which route is in use, why a feature is unavailable and whether a file is still waiting. A device name alone answers none of those questions.

I reviewed KDE Connect’s Android and desktop GitHub sources and Microsoft’s documentation for Phone Link with Android. The KDE links below point to the revisions reviewed. Microsoft documents some features for specific devices, versions or markets. This is a source and documentation review. It does not measure the competing apps on physical devices.

## What changed in Lex 0.4.0

| Pair locally | Choose a saved PC | Check access | Control media |
| --- | --- | --- | --- |
| ![First connection with QR scan and manual entry](images/first-use.png) | ![Nearby saved PC and its local and internet routes](images/paired.png) | ![Live connection sheet showing route and grants](images/session.png) | ![Playback and directional clipboard controls](images/controls.png) |

These are Android renderings from Robolectric. The PC names, network addresses, response time and transfer count are sample data.

| User need | Evidence from the review | What shipped |
| --- | --- | --- |
| Find the right PC | KDE’s [Android device page][DeviceFragment] and [desktop device page][DevicePage] distinguish paired from reachable devices. Microsoft uses [QR pairing and account sign-in][phonehelp]. | A saved PC matching a discovery result appears once. Local connection tries the newly seen address first and still checks the saved certificate. **Saved** means Lex remembers it. **Nearby** means it answered discovery. The Windows QR code has a countdown. Local setup still works without an account. |
| Understand a disabled control | KDE has [settings per plugin][PluginSettings]. Phone Link groups switches under [Settings → Features][phonehelp]. | Tap the Android header to inspect the encrypted route, latest round-trip time and four PC grants. On Windows the active session has its own status. The selected phone has a separate permission summary. Only the PC owner can grant access. |
| Adjust the touchpad | KDE exposes [scroll direction and haptics][MousePadActivity] and a separate [acceleration model][PointerAccelerationProfile]. | The touchpad tracks finger contact with a ring. Larger click buttons, optional tap feedback and reversible scrolling accompany the sensitivity slider. The pad reuses a small grid tile. Pointer acceleration remains a future option. |
| Share a link or a sentence | KDE’s [Share activity][ShareActivity] handles text and files and can queue a URL for an unreachable device. Its [desktop share][shareplugin] and [clipboard][clipboardplugin] plugins address different uses. | Android **Share → Lex** previews plain text for the named PC. Copying requires the clipboard grant and a tap on **Copy to PC**. Lex never opens the link. The pending text stays in memory and can be discarded. A shared file takes priority over its caption. |
| Send to the intended phone | Microsoft documents [drag and drop][drag] and separately [phone access in Windows 11 File Explorer][wireless]. Its preinstalled Samsung drag-and-drop flow specifies 100 files per batch and 512 MB per file. Those limits apply to that flow. | Windows names the recipient and checks the target and permission when publishing offers. A different selected and connected phone triggers confirmation. **Open folder** takes you to received files. A badge on Android counts pending transfers for the current PC and unassigned items. Lex’s [1 GiB interruption test](../TESTING.md#integration-results) exercises the transport through a simulated desktop. |
| Control playback without looking down for long | KDE’s [now-playing view][MprisNowPlayingFragment] includes track position and volume. Its [volume plugin][SystemVolumePlugin] knows about output devices. | A large play/pause target sits between previous and next. Volume controls occupy their own row. The two clipboard actions show their directions. Track information and output selection remain proposals. |

## What to add next

These are recommendations, in priority order. None of the items below is included in 0.4.0.

| Rank | Addition | Why and how to test it |
| --- | --- | --- |
| 1 | **Pinned actions per PC** | Borrow the idea behind [Phone Link favorites][apps]. Let someone pin Touchpad on a home PC, Presentation on a work PC or Files on a travel PC. Store an allowed page or action identifier under the certificate fingerprint. Switch between two identically named PCs and remove a permission. The shortcut must follow the right identity and disappear when access ends. |
| 2 | **Battery and find-my-phone** | KDE reports [charge changes][BatteryPlugin] and supports [ringing a phone][FindMyPhonePlugin]. Phone Link shows [battery and network state][phone]. Start with battery percentage and charging state during an active session. Make ringing a separate phone-side opt-in with a stop button and short timeout. Check that it stops on disconnect, mute or revocation. A disconnected phone cannot be located through this design. |
| 3 | **Now playing and audio output** | Use [Windows media sessions][media] for track metadata and a seek bar when the player supports seeking. Keep the existing media keys for unsupported players. Add output selection separately. Test a browser, a music player and two simultaneous players, including the case where the active app exits. |
| 4 | **Selected photos and recent transfers** | Microsoft’s [photo view][photos] helps people retrieve pictures quickly. Use the [Android photo picker][picker] for a read-only selection and offer small previews on Windows. Avoid exposing an entire camera roll. Check that unselected pictures never appear, thumbnails expire and a revoked device cannot retrieve cached previews. |
| 5 | **Opt-in notification summaries** | [KDE’s notifications plugin][NotificationsPlugin] and [Phone Link][notify] support app filtering and some replies. Android’s [notification listener][listener] can read sensitive material. Begin with an empty per-PC allowlist and app names or counts only. Test lock-screen redaction, loss of Android permission, disconnect and revocation before considering message bodies or replies. |

## What to improve in existing features

- **Connection recovery.** Explain a missing route, an unreachable PC and a changed certificate separately. Offer an explicit local retry. Never replace a pin after a failed check. Test by changing DHCP leases and then connecting a different PC at the previous address.
- **Large folders and transfers.** Android currently filters a listing after it arrives. Add paged filename search on the PC for large folders and show remaining bytes before a mobile download. Compare time to first match, cancel latency and input responsiveness while retrieving a 1 GiB file over the relay.
- **Screen viewing on mobile data.** Phone Link’s [Phone screen][mirror] displays a supported Android device on Windows. Lex streams the Windows desktop to Android. Keep Lex’s precision pointer and paused-screen behavior. Compare changed image regions or hardware video encoding with the [current JPEG reuse scheme](../Research.md) on a still document, scrolling text and a moving video. Measure network bytes, response time, phone temperature and battery drain.
- **Touchpad precision.** Offer acceleration as an optional profile alongside the existing fixed sensitivity. Compare the time and missed clicks for a small close button and a pointer movement across two monitors. Preserve the fixed setting for users who prefer predictable motion.

## What to defer

Calls, SMS, Android app streaming and a phone webcam would expand the scope of trust significantly. Microsoft documents [Bluetooth for calls][phone], device requirements for [Android app streaming][apps] and a separate [Windows mobile camera setup][camera]. Each needs a separate compatibility and consent study. Lex’s first-run path should stay focused on pairing offline and moving the cursor.

[DeviceFragment]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/ui/DeviceFragment.kt
[DevicePage]: https://github.com/KDE/kdeconnect-kde/blob/54cc2d2074bc9b27338ba79e17e9c7d0e666753c/app/qml/DevicePage.qml
[phonehelp]: https://support.microsoft.com/en-us/windows/apps/phonelink/phone-link-requirements-and-setup
[PluginSettings]: https://github.com/KDE/kdeconnect-kde/blob/54cc2d2074bc9b27338ba79e17e9c7d0e666753c/app/qml/PluginSettings.qml
[MousePadActivity]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/mousepad/MousePadActivity.kt
[PointerAccelerationProfile]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/mousepad/PointerAccelerationProfile.kt
[ShareActivity]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/share/ShareActivity.kt
[shareplugin]: https://github.com/KDE/kdeconnect-kde/blob/54cc2d2074bc9b27338ba79e17e9c7d0e666753c/plugins/share/shareplugin.cpp
[clipboardplugin]: https://github.com/KDE/kdeconnect-kde/blob/54cc2d2074bc9b27338ba79e17e9c7d0e666753c/plugins/clipboard/clipboardplugin.cpp
[drag]: https://support.microsoft.com/en-us/windows/apps/phonelink/file-drag-drop-in-link-to-windows-pre-installed
[wireless]: https://support.microsoft.com/en-us/windows/experience/fileexplorer/setting-up-and-using-your-phone-in-file-explorer
[MprisNowPlayingFragment]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/mpris/MprisNowPlayingFragment.kt
[SystemVolumePlugin]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/systemvolume/SystemVolumePlugin.kt
[apps]: https://support.microsoft.com/en-us/windows/apps/mobileapps/use-apps-from-your-android-device-on-your-pc
[BatteryPlugin]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/battery/BatteryPlugin.kt
[FindMyPhonePlugin]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/findmyphone/FindMyPhonePlugin.kt
[phone]: https://www.microsoft.com/en-us/windows/sync-across-your-devices
[media]: https://learn.microsoft.com/en-us/uwp/api/windows.media.control.globalsystemmediatransportcontrolssession?view=winrt-26100
[photos]: https://support.microsoft.com/en-us/windows/apps/photos/view-and-manage-photos-from-your-android-device-on-your-pc
[picker]: https://developer.android.com/training/data-storage/shared/photo-picker
[NotificationsPlugin]: https://github.com/KDE/kdeconnect-android/blob/8050a94e123f752c5952e7268b107ae236fbeb6d/src/main/java/org/kde/kdeconnect/plugins/notifications/NotificationsPlugin.kt
[notify]: https://support.microsoft.com/en-us/windows/apps/view-and-manage-mobile-notifications-on-your-pc
[listener]: https://developer.android.com/reference/android/service/notification/NotificationListenerService
[mirror]: https://support.microsoft.com/en-us/windows/apps/phonelink/setting-up-and-using-phone-screen-in-the-phone-link
[camera]: https://support.microsoft.com/en-us/windows/apps/phonelink/use-your-mobile-device-s-camera
