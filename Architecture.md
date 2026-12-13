# Architecture

Android uses Kotlin, Compose, Android Keystore and Storage Access Framework. Windows uses .NET, WinForms, Win32 SendInput, and per-monitor GDI capture. The portable .NET host owns trust, session lifetime, file transfers and protocol handling. Platform adapters supply dialogs, desktop input, clipboard and capture. The optional relay uses Python’s standard library.

## Identity and transport

TLS sockets carry big-endian length-prefixed UTF-8 JSON and bounded binary frames. JSSE and SslStream share TLS 1.2 or newer. The PC keeps a persistent certificate and the phone pins its SHA-256 fingerprint. The phone signs fresh host challenges using a P-256 key. Pairing is available only on the local listener during an owner-opened window. QR includes the certificate pin. Discovery and manual entry require comparing the same confirmation code on the two displays. Trust is recorded after both approvals.

The LAN discovery service replies to UDP probes on port 47830. Local control connects to TCP 47831 on the attached network. Internet-authorized phones can connect to TCP 47832 directly, or use outbound connections to a relay. Inner pinned TLS terminates at the phone and PC on every route. On the relay path, Android uses a Conscrypt engine socket so the inner records travel through the outer TLS stream. The relay matches opaque streams and requires a host registration credential. Direct access needs a reachable address, such as a DNS name and a forwarded TCP port.

## Session and data ownership

One active phone controls the desktop at a time. The control connection creates a random session identifier. File, screen and media connections independently prove the same phone identity and attach to that live session. The PC enforces permissions on requests. Ending the control session cancels its other connections and releases its held buttons and keys. A heartbeat bounds cleanup after a silent link failure.

Windows protects the certificate and device settings with current-user DPAPI. Android keeps the signing key in Android Keystore. Granting input lets the phone operate the signed-in Windows desktop with the user's interactive privileges.

File traffic and JPEG frames use separate connections from input. Downloads are limited to files offered by the owner. Uploads use a receiver-selected directory, validated leaf names and isolated partial files. Resume uses a byte offset and a content identity. Receivers validate full length and SHA-256 before exposing completed files. Android stages files locally, hashes each one as it is staged, and can upload one while preparing the next. It keeps queued jobs and partial downloads across reconnection. Each upload chunk carries its length and payload in a single write. Windows reuses the receive buffer and reads back completed file ranges in order while later data arrives. The digest covers the resumed prefix as well as newly written bytes.

On Android, one monitor transform controls image rendering and tap coordinates in both fit and fill modes. The viewer ignores taps outside the image. Screen clicks require both screen and input permissions. Entering full screen keeps the stream open. Leaving the screen tab or stopping the activity closes it.

## Personalization and playback in 0.6.0

Android stores each nickname, start page and phone permission under the PC certificate fingerprint. A new session checks the start page against the PC grants. Pending shared documents take priority. Recovery preserves the active page. **Forget PC** removes that record, clears its display preferences and stops automatic transfer retries. The PC still controls its own trust list.

- **Phone status** With `phoneV1`, Android can include battery percentage and charging state in a heartbeat. An independent switch allows `canRing` only during a local session with sound enabled and Do Not Disturb off. Both switches default off. Windows binds a ring request to the displayed live session. Android limits the sound to 15 seconds with at least 30 seconds between starts. Disconnect, revocation or disabling the option stops it.
- **Player** The `mediaV1` capability enables a separate authenticated `media` connection. The Windows adapter reads the current system media session on demand. Android polls once per second while the player UI is visible. The optional `Media` grant (16) permits title, artist, duration and position. A seek also requires `Input` (1), an in-range position and a matching track. Windows checks the current player and timeline again before submitting the seek. No audio is transmitted.
- **Picture in picture** Android enters only on request and disables pointer input in the floating viewer. VP8 acknowledgements can include `compact` to cap the long edge at 512 pixels and target 1,200 kbit/s locally or 800 kbit/s over the internet. On expansion the normal preset returns. The sender limits size changes to one per 750 ms and starts each with a keyframe. The decoder follows size changes on the same authenticated connection. Older companions ignore the hint. JPEG viewing retains its selected profile.
- **Windows notification area** Only **Move to tray** hides the window. The icon offers screen pause, disconnect, restore and exit. Starting Lex again signals the existing window in the same Windows session. Closing the window still stops the host.

## Streaming, recovery and large folders in 0.5.0

The control profile adds three independent capabilities to protocol version 1. A phone connected to an older companion keeps the JPEG viewer, manual reconnection and original file listing. Older phones can continue using those requests on the new companion.

### Video

With `videoV1`, the phone starts a push stream on the authenticated screen connection. It selects a monitor, target frame rate and acknowledgement window. Smooth uses a whole-number divisor of the phone display rate, rounded to an integer and capped at 60 FPS. The fixed 30 FPS option trades temporal resolution for image detail. Local connections default to Smooth for a new profile. Internet connections default to Auto. Existing preferences take precedence.

| Route | Maximum long edge above 30 FPS | Maximum long edge at 30 FPS | Encoder bitrate target |
| --- | ---: | ---: | ---: |
| Local | 960 px | 1280 px | 4 Mbit/s |
| Direct or relayed | 640 px | 960 px | 1.45 Mbit/s |

Windows scales the selected display into a reusable GDI bitmap. The [encoder](pc/native/README.md) skips identical source pixels and uses real-time VP8 with no lookahead. The PC waits for acknowledgement credit before capture. The phone acknowledges ordered packets after submitting them to MediaCodec. Two to eight updates may be in flight, depending on the last ping and target rate. This limits lag without dropping frames that later VP8 packets depend on. Slow clients reduce capture throughput. Idle desktops send cursor changes and occasional heartbeats.

MediaCodec renders to a TextureView. The gesture overlay uses the same transform for video, touch and pointer placement. Stream stats count texture updates over elapsed time and include only compressed payload bytes. The PC owner’s pause stops capture, discards the encoder and clears the phone image. Resuming starts with a keyframe. The viewer can reopen a lost screen connection independently. If video initialization or playback fails, it can switch to adaptive JPEG.

### Session recovery

With `resumeV1`, a transport interruption leaves a 45-second recovery window on the PC. The phone signs a fresh challenge over the old session ID and the resume request. Only the same paired key can replace a half-open connection or recover that interrupted session. Each success issues a fresh ID. The PC releases held input and closes the old file and screen channels. The phone discards pending input, restarts the viewer if visible and requeues interrupted transfers for this PC.

The phone makes up to four attempts after delays of 0.8, 1.6, 3.2 and 6.4 seconds. Local recovery retries discovery and stays local. Authorized internet recovery can change between direct and relay. Force relay stays on the relay. Certificate failures and explicit refusals end automatic retries. Owner disconnect, revocation and changes to the affected phone’s permissions invalidate pending recovery. Once a session is ended explicitly the user must connect manually.

### Browsing

With `listV2` the PC builds a per-session snapshot of file metadata, filters names case-insensitively, sorts the full result and returns at most 48 rows per request. It caches the last ordered result. Refresh, a new session or changes to the shared folder or offer list rebuild the snapshot. Ordinary additions and deletions on disk appear on refresh. The first scan and memory on the PC scale with folder size.

Android debounces searches for 250 ms and discards superseded responses. It keeps the current page and explicitly selected rows. The file ID is a hash of the absolute path. A cached filename can accelerate lookup, but each download must match a path in the current shared directory or an active offer for the same phone. The PC checks for linked and missing files and hashes the opened file before sending data.

## Device selection and sharing in 0.4.0

Android groups discovery results with saved PCs by certificate fingerprint. A matching result moves the observed address to the front of the local candidate list. Discovery cannot change the trusted certificate or the internet routes. The connection panel reads the route and permission mask from the authenticated session and the round-trip time from its existing heartbeat.

For Android plain-text shares, the phone holds the text in memory while the user chooses a PC. Confirmation sends the existing `clipSet` command, subject to the clipboard permission and 16,000-character limit. Files take precedence over any accompanying caption. Lex treats URLs as text.

For Windows file offers the connected phone takes priority over the selected phone. The UI asks for confirmation when these differ and remembers the recipient while the owner picks or drags files. The host rechecks the recipient and file grant under the same lock used for session and permission changes, then records one offer per distinct path for that phone.

## Screen updates in 0.3.0

The existing version 1 control profile advertises optional `screenV2` and `presenter` features. The phone falls back to the original screen settings and legacy keys when they are absent. The screen request retains `monitor` and `low` and adds a bounded `edge` preset, a `screenV2` pause capability and a `reuse` flag.

- A normal `frame` response is followed by one bounded JPEG. The phone waits for that image before the next request. There is no backlog of old frames to replay.
- A phone with a cached image can opt into a `same` reply. The PC compares encoded bytes using the same monitor identity, index and preset on this stream. A matching reply has metadata only. The optional `pointer` uses the same 0–10000 coordinate range as clicks. A client missing its cache requests a full update.
- The desktop pause switch applies to every phone until cleared or the companion exits. A `paused` reply suppresses the picture and pointer, clears the caches and keeps the control session open. The next unpaused update includes a fresh picture. Legacy viewers close their screen channel on pause and can reopen it later. Bytes already sent remain outside the PC's control.
- The client adjusts quality using full-picture delivery times. Local preferences are keyed by PC pin and route. Precision aiming, the magnifier and view-only mode run on Android. A click includes a left or right button and still requires both input and screen access on the host.

The [design review](Research.md) covers timings, tradeoffs and the remaining physical tests.
