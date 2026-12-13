# Delivery phases

1. **Offline cursor** Prove a JVM TLS client and a .NET TLS server can exchange framed data. Pair over a LAN or hotspot, compare the codes, record both identities, and drive SendInput from the touchpad. The hardware gate is a first pairing and visible cursor motion with WAN disconnected.
2. **Keyboard and files** Add held-input cleanup, Unicode and shortcuts, Android share intents, Windows file drops, independent file connections, destination selection, conflict handling and restartable verified transfers. Interrupt a 1 GiB transfer and compare both full-file hashes.
3. **Internet access** Add per-phone authorization, direct addresses, authenticated relay registration, end-to-end pinning and route display. Exercise forced relay, loss of the control stream, and revocation during an active session.
4. **Screen and desktop controls** Add monitor capture, mapped clicks, zoom, low-data capture, manual clipboard exchange, and media keys. Validate permissions independently. The final hardware gate is a screen view and file retrieval from mobile data.
5. **Precision and bandwidth** Add local aiming, adaptive image delivery, PC-controlled screen pause, batch retrieval and presentation controls. Validate cache invalidation, mixed versions and revocation across three active connections.
6. **Device and permission controls** Show the active route, latency and access grants. Prefer the discovered address of a trusted PC. Require review for shared text and verify the recipient when offering files from Windows. The [feature review](docs/Feature-review.md) separates this work from proposed additions.
7. **Smooth video and recovery** Add VP8 capture and Android decoding, bounded in-flight frames, signed recovery and PC-side file search. Verify local and relayed video, session interruption, owner disconnect, a 10,000-file folder and compatibility with 0.4.0.
8. **Personalization and playback** Add per-PC preferences, optional phone status, local ringing, a permission for player details, live seeking, picture in picture and Windows tray controls. Exercise certificate isolation, stale player changes, screen privacy, live resizing and mixed 0.5.0 and 0.6.0 connections.

Build and installation commands are in the [README](README.md). The [verification record](TESTING.md) lists the checks completed in the isolated LAN and the remaining physical-device tests.
