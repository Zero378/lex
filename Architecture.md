# Architecture

Android uses Kotlin, Compose, Android Keystore and Storage Access Framework. Windows uses .NET, WinForms, Win32 SendInput, and per-monitor GDI capture. The portable .NET host owns trust, session lifetime, file transfers and protocol handling. Platform adapters supply dialogs, desktop input, clipboard and capture. The optional relay uses Python’s standard library.

## Identity and transport

TLS sockets carry big-endian length-prefixed UTF-8 JSON and bounded binary frames. JSSE and SslStream share TLS 1.2 or newer. The PC keeps a persistent certificate and the phone pins its SHA-256 fingerprint. The phone signs fresh host challenges using a P-256 key. Pairing is available only on the local listener during an owner-opened window. QR includes the certificate pin. Discovery and manual entry require comparing the same confirmation code on the two displays. Trust is recorded after both approvals.

The LAN discovery service replies to UDP probes on port 47830. Local control connects to TCP 47831 on the attached network. Internet-authorized phones can connect to TCP 47832 directly, or use outbound connections to a relay. Inner pinned TLS terminates at the phone and PC on every route. On the relay path, Android uses a Conscrypt engine socket so the inner records travel through the outer TLS stream. The relay matches opaque streams and requires a host registration credential. Direct access needs a reachable address, such as a DNS name and a forwarded TCP port.

## Session and data ownership

One active phone controls the desktop at a time. The control connection creates a random session identifier. File and screen connections independently prove the same phone identity and attach to that live session. The PC enforces permissions on requests. Ending the control session cancels its other connections and releases its held buttons and keys. A heartbeat bounds cleanup after a silent link failure.

Windows protects the certificate and device settings with current-user DPAPI. Android keeps the signing key in Android Keystore. Granting input lets the phone operate the signed-in Windows desktop with the user's interactive privileges.

File traffic and JPEG frames use separate connections from input. Downloads are limited to files offered by the owner. Uploads use a receiver-selected directory, validated leaf names and isolated partial files. Resume uses a byte offset and a content identity. Receivers validate full length and SHA-256 before exposing completed files. Android stages files locally, hashes each one as it is staged, and can upload one while preparing the next. It keeps queued jobs and partial downloads across reconnection. Each upload chunk carries its length and payload in a single write. Windows reuses the receive buffer and reads back completed file ranges in order while later data arrives. The digest covers the resumed prefix as well as newly written bytes.

On Android, one monitor transform controls image rendering and tap coordinates in both fit and fill modes. The viewer ignores taps outside the image. Screen clicks require both screen and input permissions. Entering full screen keeps the stream open. Leaving the screen tab or stopping the activity closes it.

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
