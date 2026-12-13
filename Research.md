# Designing Lex for a small screen and a variable connection

> This study describes 0.3.0. For the newer VP8 stream, recovery policy and measurements, see [Architecture](Architecture.md#streaming-recovery-and-large-folders-in-050) and [Verification](TESTING.md).

Product and engineering review for Lex 0.3.0 · 12 December 2026

The [0.4.0 follow-up](docs/Feature-review.md) reviews KDE Connect and Phone Link, shows the new interface and ranks future additions.

**The most valuable improvement is to make a small desktop target easy to select on a slow connection.** A person checking a spreadsheet from a phone needs the text to stay readable, a way to place the pointer without hiding the cell, and confidence that a tap will go to the intended place. These three problems interact.

This review combines published interaction research, official product and protocol documentation, inspection of Lex 0.2.0 at [9187ff6](https://github.com/Zero378/lex/tree/9187ff6) and tests of the new implementation. Product comparisons describe documented behavior. We have yet to conduct a user study or measure physical phones on cellular networks.

## Where the previous design got in the way

| Situation | What the earlier code did | Decision for 0.3.0 |
| --- | --- | --- |
| Checking a mostly static document on mobile data | Every screen request returned a full JPEG. Moving a pointer and displaying a new image had no separate representation. | Reuse unchanged images and send pointer coordinates independently. Keep legible text available through High detail. |
| Selecting a cell or a small window control | A tap immediately clicked under the finger. Dragging panned the picture. | Preserve direct touch and offer an explicit precision mode with a movable target, magnifier and separate click. |
| Typing while watching the desktop | Moving to Keyboard stopped the screen stream. | Put a short text editor and three common keys in the viewer. Keep the full keyboard for longer work. |
| Changing from Wi-Fi to a relay | Fit, quality and interaction choices were temporary. | Remember them for each paired PC and route. The phone can use different settings for Local, Direct and Relayed. |
| Getting a group of files | The phone already fetched all authorized pages but required individual retrieval taps. | Search and sort the existing listing, select across searches, show the combined size and recheck IDs before queueing. |
| Temporarily hiding a private window | Removing screen permission could end the whole session. | Give the PC owner an independent pause switch, a visible sharing indicator and a fresh image on resume. |
| Presenting away from the lectern | Small keyboard arrows competed with unrelated keys. | Provide large slide controls and an elapsed timer within Controls. |

## Evidence and design choices

### Touch and visibility

Vogel and Baudisch identified finger occlusion and uncertainty about the contact point as important targeting problems in [Shift, CHI 2007](https://doi.org/10.1145/1240624.1240727) ([abstract](https://openalex.org/works/W2108518773)). Their technique uses an offset callout. The [Windows App Android input guide](https://learn.microsoft.com/en-us/windows-app/input-keyboard-mouse-touch-pen) and [Moonlight touch controls](https://github.com/moonlight-stream/moonlight-docs/wiki/Setup-Guide) also distinguish direct interaction from pointer movement.

Lex keeps touch as the default. Precision mode moves a crosshair locally at 65% of finger travel. A 2.5× lens shows the decoded pixels away from the finger. Lifting finishes aiming. A separate tap commits a left click and holding commits a right click. This extra step lets the user check the target without waiting for network feedback. The magnifier cannot reconstruct detail missing from a compressed image, so the viewer also offers High detail.

The white arrow marks the last Windows pointer position. The green crosshair marks the next click. The two can differ until the PC processes a click. The client draws a generic arrow for a visible pointer on the selected monitor, using [GetCursorInfo](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-getcursorinfo) and [CURSORINFO](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-cursorinfo). It does not reproduce every Windows cursor shape.

![Precision mode magnifying a time in a sample schedule](docs/images/precision.png)

*Simulated Android view using a sample schedule and illustrative stream readings. Measurements below come from separate tests.*

The [Android accessibility guidance](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) recommends 48 dp touch targets. Large slide buttons, labeled menus, an explicit full-screen exit and Android Back reduce the need for memorized gestures. [Android immersive mode](https://developer.android.com/develop/ui/views/layout/immersive) guides bar hiding and restoration. A physical TalkBack and large-font pass remains necessary.

### Streaming and feedback

[RFC 6143 §7.5.3](https://www.rfc-editor.org/rfc/rfc6143#section-7.5.3) explains how a viewer can use a cached framebuffer and explicitly request a full refresh. [scrcpy's video guide](https://github.com/Genymobile/scrcpy/blob/master/doc/video.md) describes a frame rate tied to content changes. [Windows Desktop Duplication](https://learn.microsoft.com/en-us/windows/win32/direct3ddxgi/desktop-dup-api) illustrates separate handling for changed regions and the pointer.

Lex retains its pinned TLS protocol and JPEG decoder. It compares consecutive encoded pictures exactly on the same authenticated channel. If the phone has the previous image and the monitor, quality preset and bytes match, the host sends metadata only. Each new stream, monitor switch, profile change, explicit refresh or return from pause starts with a full picture. Older clients still get complete pictures. This avoids repeat transmission and decoding. The PC continues capturing and encoding to detect changes. A blinking caret or clock can still cause a full image update.

[Moonlight's performance guide](https://github.com/moonlight-stream/moonlight-docs/wiki/Frequently-Asked-Questions#what-do-the-numbers-mean-in-the-on-screen-connection-statistics) separates network and display costs. [RFC 8836](https://www.rfc-editor.org/rfc/rfc8836) describes the need for quick reactions to growing delay and stability under competing traffic. Lex uses a simple application-level quality policy over TCP. Its thresholds are initial engineering choices for testing.

| Mode | Longest image edge | Behavior |
| --- | --- | --- |
| Auto | 640, 960 or 1280 px | Start at 1280 locally and 960 elsewhere. Two consecutive full-picture deliveries taking at least 350 ms lower one level. Eight taking at most 175 ms raise one. |
| High detail | Up to 1920 px | Prioritize text clarity. The encoder can lower JPEG quality to fit the existing frame limit. |
| Low data | Up to 640 px | Reduce image quality and wait at least 750 ms between replies. |

Delivery time includes host pacing, capture, transfer and phone decoding. Reuse replies provide no throughput sample. After four identical replies the PC lengthens its normal wait from 90 to 220 ms. This reduces idle work at the cost of slower first feedback after inactivity. The optional overlay reports decoded dimensions, fresh images per second, JPEG payload per second and the last control heartbeat round trip. Protocol overhead, other channels and time until pixels appear on the phone are outside those measurements.

### Files and task-specific controls

The [LocalSend protocol](https://github.com/localsend/protocol/blob/main/README.md) groups files under a transfer with per-file identifiers. The [Android search guide](https://developer.android.com/develop/ui/compose/components/search-bar) describes query-driven filtering. Lex reuses the PC's existing opaque IDs and permission-filtered listing. A selection is reviewed with its count and total bytes, then saved in a single queue update. Each file retains its own overwrite decision, interruption handling and hash check. Selection never grants access to other directories.

[KDE Connect](https://userbase.kde.org/KDEConnect) documents its presentation remote, and [Unified Remote](https://www.unifiedremote.com/remotes) organizes controls by task. Lex puts presentation controls inside the existing Controls tab. Its fixed keys follow [LibreOffice Impress shortcuts](https://help.libreoffice.org/latest/en-US/text/simpress/04/01020000.html). The active PC window receives them, so the panel tells the user to focus their slides. The timer runs on the phone.

<p><img src="docs/images/batch.png" width="280" alt="Two PDFs selected and total download size shown"> <img src="docs/images/presenter.png" width="280" alt="Presentation controls with elapsed time"></p>

*Android screens rendered with sample session data.*

## What the tests establish

In a forced-relay fixture, the first of ten identical 128 KiB pictures carried image bytes. Nine replies updated pointer coordinates without another JPEG. That is **128 KiB instead of 1,280 KiB of image payload** for this constructed sequence. A changed picture, forced refresh, monitor change and return from pause each produced a fresh payload. The fixture also verified that the PC skipped capture during pause and revocation ended all three connections. See [verification records](TESTING.md).

The source review leaves three important physical tests.

1. **Target accuracy.** On two phone sizes, alternate direct touch and precision mode on the same set of small Windows controls. Record first-click success, accidental clicks and time to select. Include a second monitor with different scaling.
2. **Mobile cost and responsiveness.** Repeat a static document, scrolling document and video for the same duration over Wi-Fi, mobile direct and forced relay. Measure whole-device network bytes, PC CPU, phone temperature and time from gesture to visible response. Compare each quality mode while a file transfer runs.
3. **Privacy and recovery.** Pause during a monitor switch and a transfer. Check that the last image clears, that other authorized controls continue, and that revocation blocks all routes. Test a dropped mobile link and a fresh connection with an empty picture cache.

If the physical tests show excessive CPU or poor motion quality, the next experiment is a Windows Desktop Duplication capture path with dirty-region tracking or hardware video encoding. It needs a fallback for unavailable graphics sessions and separate tests for pointer shape, display rotation and decode support. Lex 0.3.0 keeps the bounded JPEG path while those hardware questions remain open.
