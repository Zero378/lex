# Verification

## Build artifacts for 0.5.0

Both packages were built from [`976c969`](https://github.com/Zero378/lex/commit/976c969f30113f1fd71978460e1f066181ca351b). Android’s package tools verified the debug APK’s v2 signature, version `0.5.0` (code 5), minimum API 26 and launcher. The signing certificate matches the 0.4.0 APK in `c2cec3b`. Android lint reported zero errors and three warnings covering the certificate-pin trust manager and two views constructed directly by Compose.

The unsigned, self-contained Windows x64 executable has file version `0.5.0.0`. The compressed codec in the single-file bundle matched the checked-in `lexvp8.dll` byte for byte. The Windows assembly contains the codec license. Both apps embed the same installation instructions and download links.

| Artifact | SHA-256 |
| --- | --- |
| `out/android/Lex.apk` | `d9de6a08b68d8823c450df6afcd4404de014af754f359afb45b55b153b5cad02` |
| `out/windows/Lex.Windows.exe` | `a65b0d76a2ecd2410072c51d2cb2605614b17422fe81299779721f8a3643cb2c` |

## Android UI and gestures

All **28 Android tests** passed. Twelve unit tests cover viewport geometry, precision aiming, stream measurement, adaptive JPEG quality, display-rate selection, reconnection limits and batch retrieval. Sixteen Robolectric UI tests cover the Compose activity on simulated API 35 screens. Cases include manual entry with Enter, installing and pairing, permission changes, touchpad and keyboard controls, shared links, files and transfer history, page boundaries, selections across searches, video negotiation, still-frame scaling, full-screen navigation and privacy pause.

Seven additional native graphics checks produced sample layouts for visual review. The [screenshots in the guide](README.md#new-in-050) show simulated session data.

### Android emulator

A software-rendered Android 10 (API 29, x86-64) emulator ran the APK against the .NET host with a synthetic desktop over `adb reverse`. Pairing used Android Keystore and matching confirmation codes. Updating with `adb install -r` preserved the saved pairing.

- Android MediaCodec displayed the VP8 feed. A still image kept its aspect ratio in portrait before any further motion and filled the matching landscape display. A tap reached the host.
- Pausing cleared the image. Resuming, dropping just the screen socket and interrupting the control connection each restored the picture. Owner disconnect prevented automatic recovery. Revocation during full-screen viewing closed the session and the phone showed “This phone is not authorized”.
- In a 10,000-file listing, jumping to page 173 showed entries 8,257–8,304.

### Windows checks on Linux

Under Wine 10, the Windows x64 codec produced 120 distinct frames and suppressed 120 duplicates. On a private 1440 × 900 virtual desktop a separate harness used the Windows capture, encoder and input code to move the cursor and capture a moving test window at 960 × 600. FFmpeg decoded all 90 distinct frames. Duplicate suppression passed.

The packaged companion extracted its codec under Wine. Startup stopped when Wine could not create an ECDSA P-256 key through `NCryptCreatePersistedKey`. A native Windows launch, interactive UI and hardware performance remain unverified.

### Run the Android tests

Run from the repository root with JDK 17 and the Android SDK. The first run downloads the Robolectric Android runtime.

```sh
./android/gradlew -p android :app:testDebugUnitTest :app:lintDebug
```

On Windows use `./android/gradlew.bat -p android :app:testDebugUnitTest :app:lintDebug`.

## Integration results

The 1 GiB suite passed in an isolated Linux network namespace with a virtual Ethernet pair, LAN address `192.168.77.10/24`, broadcast address `192.168.77.255` and no default route. It ran the phone’s production Java transport on a JVM, the production .NET host and file handlers, and the Python TLS relay. A desktop test adapter recorded input, held-key state and clipboard text, and supplied synthetic monitor images and motion. The network and hardware tests below are separate.

| Check | Observed result |
| --- | --- |
| First pairing offline | Broadcast discovery returned the PC. Both endpoints calculated the same code. Declining on either side prevented trust. Approving both enabled local input. An incorrect certificate pin and a pairing attempt on the direct internet listener were rejected. |
| Input and permissions | Pointer deltas and Unicode text reached the adapter. Permission checks rejected unauthorized file, screen, clipboard and screen-click requests. The adapter released held input on disconnect and after heartbeat loss. |
| Recovery | A signed request could replace a half-open socket and recover an interrupted session. Held input was released and a fresh session ID issued. Stale IDs, switching from local to internet, an explicit exit and an owner disconnect all prevented automatic resumption. A permitted direct session recovered through the relay. |
| Large folder | With 10,000 files, the first 48 rows arrived in 59 ms. The last page held 16 files. Global search and sort, downloading the final file, refresh and rejecting invalid queries passed. Withdrawing the share, deleting a file or replacing it with a symbolic link blocked a download by cached ID. |
| Interrupted upload | The local upload resumed at 268,435,456 bytes and finished at 1,073,741,824 bytes. The host acknowledged four mouse commands during the resumed payload. The longest round trip in this run was 3 ms on the test machine. |
| Recipient and clipboard | The host rejected a file offer without file permission and rejected an old recipient key while another phone was active. Selecting the same file twice produced one offer. A Unicode URL made a round trip as clipboard text. |
| File handling | The host reported an overwrite conflict, accepted an approved replacement, rejected an invalid filename, a bad digest and a corrupted partial file during resume, and acknowledged a dropped-file offer. Pausing a file transfer kept the control connection usable. |
| Direct and forced relay | The direct listener reported **Direct**. A fresh session through the TLS relay reported **Relayed**. Aborting a blocked file read preserved the control connection. The screen channel delivered a synthetic frame for the selected monitor in low-data mode and the control channel accepted a normalized click. The 1 GiB download resumed at 268,435,456 bytes. |
| Screen reuse | Ten successive 128 KiB synthetic pictures with identical bytes and moving pointer coordinates produced one JPEG payload and nine metadata-only replies. This saves 90% of the image bytes in this specific sequence. Network framing and TLS overhead are excluded. Changing the picture, monitor, preset or channel forced a fresh payload. A legacy request still received full image bytes. |
| Pause and resume | The PC skipped capture when paused, the control ping still succeeded, and the next unpaused reply included fresh image bytes. A right-click request reached the adapter. |
| Disconnect and revoke | Owner disconnect ended the session and allowed a subsequent authorized connection. Revoking during a relayed download stopped control, the live VP8 stream and the active file stream before completion. Reconnection failed on local, direct and relay routes. |

The source, completed upload and completed download shared this SHA-256 digest.

```text
bc71eb4f7494178598b4a077e5ce57111db8fe93a9dae899fa0fd1a654017305
```

## Video compression and pacing

The isolated run used the production encoder, screen protocol and Java reader. FFmpeg decoded every recorded frame and each image within each run was distinct.

| Route | Picture | FPS target | Added acknowledgement delay | Frames | Received FPS | VP8 payload bytes |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Local | 960 × 540 | 60 | 0 ms | 120 | 57.4 | 956,557 |
| Forced relay | 960 × 540 | 30 | 0 ms | 45 | 30.6 | 250,649 |
| Forced relay | 640 × 360 | 60 | 80 ms | 240 | 59.8 | 708,313 |

Rates measure elapsed time from the first to the last received picture. Short samples can vary around the target. The 80 ms case delayed each receiver acknowledgement and used six frames in flight. All services ran on one machine. Mobile networks, capture on a physical PC and phone display performance still need measurement. Control input remained responsive during each stream. Idle suppression, the backlog limit, owner pause and resuming with a fresh keyframe all passed.

In a separate compression comparison, 120 synthetic `testsrc2` pictures at 960 × 540 and 60 FPS occupied **953,554 bytes** with Lex VP8 in an IVF file and **2,847,088 bytes** with FFmpeg MJPEG at `-q:v 6`. VP8 used **66.5% fewer bytes** for this sample with slightly lower structural similarity (SSIM 0.988459 vs 0.992056). This compares encoded file sizes for equal frame counts. It excludes network overhead and uses FFmpeg’s JPEG encoder, so actual bandwidth savings over Lex’s adaptive Windows JPEG mode will vary.

### Sustained video

The longer check sent 3,600 moving frames per route at a 60 FPS target. It recorded the 3,599 intervals between completed frame reads on the Java client. The 99th percentile shows how long all but the slowest 1% of intervals took. At 60 FPS, evenly spaced frames arrive about 16.67 ms apart.

| Run and route | Received FPS | Median gap | 95th percentile | 99th percentile | Longest gap | Gaps over 50 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 · Local | 59.5 | 16.88 ms | 19.77 ms | 21.88 ms | 66.78 ms | 2 |
| 1 · Forced relay | 59.6 | 16.62 ms | 19.77 ms | 21.73 ms | 35.59 ms | 0 |
| 2 · Local | 59.4 | 16.82 ms | 20.03 ms | 28.14 ms | 70.16 ms | 3 |
| 2 · Forced relay | 59.5 | 16.62 ms | 19.80 ms | 20.76 ms | 50.89 ms | 1 |

Both trials used the same isolated LAN and the 0.5.0 streaming code. The first trial extended the sample in a temporary test harness. The second used the `--sustained-video` option on `main`. The local feed was 960 × 540. The relayed feed was 640 × 360 with an 80 ms acknowledgement delay. Each stream acknowledged a mouse command every 60 frames. FFmpeg decoded all 3,600 distinct pictures in each stream. These numbers describe delivery on the test machine. Use **Screen → Display → Stream stats** to check frames displayed on a phone.

## Version compatibility

The 32 MiB transport suite passed with a 0.5.0 Java client and 0.4.0 host, and with a 0.4.0 Java client and 0.5.0 host. A separate 0.5.0 run without the optional video library exercised the JPEG-only test path. Upgrading both apps enables VP8, session recovery and paged browsing.

Earlier 0.3.0 verification used a 32 MiB suite. It passed with the 0.2.0 Java client and 0.3.0 host, and again with the 0.3.0 client and 0.2.0 host. The latter run also checked that the updated picture reader consumes full frames from an older companion when requesting reuse. These tests use the JVM transport and .NET fixture.

## Upload performance in 0.2.0

A Linux benchmark ran the Java client and .NET host on one machine. Each version uploaded a 512 MiB file once to warm up and five times for measurement. Timing began on an open file connection and ended after the PC confirmed SHA-256 verification. The test independently hashed each destination. The results exclude Android file preparation and real wireless links.

| Build | Median upload time | Median throughput | 95th percentile input round trip |
| --- | ---: | ---: | ---: |
| `6fef66f` | 0.950 s | 538.9 MiB/s | 3 ms |
| 0.2.0 | 0.617 s | 829.6 MiB/s | 3 ms |

Median throughput rose by 54% in this benchmark. Individual 0.2.0 trials ranged from 0.536 to 1.660 seconds. The slowest input round trip rose from 3 to 18 ms. Phone storage, Wi-Fi, mobile data and relay capacity can each limit real transfers. The 32 MiB integration checks also passed with the older Java client and updated host, and with the updated client and older host.

```sh
python3 tests/run.py --benchmark-upload --mib 512
```

## Reproduce the integration suite

On Linux, install the .NET 10 SDK, JDK 17, Python 3.11+ and OpenSSL. From the repository root, allow about 4 GiB of temporary disk space and make UDP port 47830 available.

```sh
python3 tests/run.py --mib 1024
```

The runner builds the test host, checks the downloaded JARs against pinned SHA-256 values, generates a temporary relay certificate and runs the core scenarios. The VP8 scenarios require `--video-lib` as shown below. A nonzero exit indicates failure. For a shorter development run, use `--mib 64`.

To include VP8, use x86-64 Linux with Bash, GCC, Make, Perl, NASM, curl, tar and FFmpeg. The [native build guide](pc/native/README.md) lists the dependencies. Build the codec and cache the JARs while online. The isolated run also needs user and network namespaces, virtual Ethernet support and `iproute2`. The commands create interfaces only inside the temporary namespace.

```sh
export LEX_NATIVE_CACHE="$(mktemp -d)"
pc/native/build.sh linux
python3 tests/compare_video.py "$LEX_NATIVE_CACHE/liblexvp8.so"
export LEX_TEST_CACHE="$(mktemp -d)"
curl -fsSLo "$LEX_TEST_CACHE/json.jar" https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar
curl -fsSLo "$LEX_TEST_CACHE/conscrypt.jar" https://repo.maven.apache.org/maven2/org/conscrypt/conscrypt-openjdk-uber/2.10.0/conscrypt-openjdk-uber-2.10.0.jar
dotnet build tests/HostFixture -c Release
unshare --user --map-root-user --net sh -ec '
  ip link set lo up
  ip link add lexpc type veth peer name lexpeer
  ip addr add 192.168.77.10/24 broadcast 192.168.77.255 dev lexpc
  ip link set lexpeer up
  ip link set lexpc up
  test -z "$(ip route show default)"
  LEX_TEST_LAN=192.168.77.10 LEX_TEST_DISCOVERY=192.168.77.255 \
    python3 tests/run.py --mib 1024 --video-lib "$LEX_NATIVE_CACHE/liblexvp8.so" \
      --json-jar "$LEX_TEST_CACHE/json.jar" --tls-jar "$LEX_TEST_CACHE/conscrypt.jar"
'
```

For [sustained video](#sustained-video), use the test runner on `main`, which includes the additional check after the `v0.5.0` tag. In the isolated command above, change `--mib 1024` to `--mib 32 --sustained-video` and leave the video library and JAR arguments in place. To run normally after building the codec, use the following command.

```sh
python3 tests/run.py --mib 32 --sustained-video --video-lib "$LEX_NATIVE_CACHE/liblexvp8.so"
```

## Physical device acceptance

The following checks are pending on an Android phone and an interactive Windows PC. Use the install instructions in the [README](README.md) and the [relay setup guide](relay/README.md).

1. **First pairing without internet.** Start with an unpaired phone, disable its mobile data, and unplug the router’s WAN cable. Keep the PC and phone on the LAN. Open **Pair a phone**, find the PC under **Nearby computers**, compare the codes and approve on both. In **Touchpad**, verify that a finger swipe moves the actual Windows cursor. Repeat using **Scan QR code** and **Enter IP**. Repeat with the PC joined to the phone’s hotspot.
2. **Input and desktop controls.** Try a single click, double-click, two-finger right-click, scrolling, a held drag and two sensitivity settings. Open **Install guide** on both devices and test both download links. In a text editor send Unicode, use a modifier shortcut and press Esc. Cut the link while dragging, then repeat while holding Ctrl. After the disconnect timeout, check that physical mouse and keyboard input work normally. Exercise manual clipboard transfer in both directions, volume and media playback.
3. **Share and resume.** Enable file permission and choose receive folders on both devices. Share multiple photos through Android’s Share menu and drop multiple files into the Windows window. Check destination names, progress, cancellation, and both choices at an overwrite prompt. Transfer a 1 GiB file in each direction, interrupt around 256 MiB and reconnect. Verify a nonzero resume offset, responsive cursor movement during transfer, and matching full-file hashes. Select a local Android folder such as `Documents/LexTest` through the folder picker to exercise the Storage Access Framework.
4. **Away from home.** Restore the PC’s internet connection. Authorize this phone, enable screen and file access, configure a reachable direct endpoint and relay, and sync locally. Disconnect Wi-Fi on the phone and use mobile data. Check **Direct** when the public address is reachable. Retrieve a file and open **Screen → Full screen**. Check rotation, automatic toolbar hiding, two-finger reveal, fit and fill modes, pinch zoom, pan, switching monitors, low-data mode and tap accuracy at each corner. Use Android Back and verify that the phone’s prior orientation and system bars return. Repeat using **⋯ → Force relay** and check **Relayed**. Also try **Internet** with the direct endpoint unreachable to exercise automatic fallback.
5. **Small targets and presentations.** Compare direct and precision clicks on a spreadsheet at mixed display scale factors. Check the visible pointer, lens, right-click and quick keyboard. Focus a slide deck, navigate forward and backward, test the presentation shortcuts and verify the phone timer. Search for and retrieve a batch of files from more than one results page.
6. **Privacy and authorization changes.** Use the PC’s screen pause switch while downloading. Verify that the previous picture clears, the sharing indicator changes, file progress continues and resuming shows a fresh picture. Disable each of the four permissions and try the corresponding operation. Disconnect the session from Windows and verify that the phone can reconnect. During a new screen session with a download in progress, revoke the phone. Verify the screen stops updating, the download stops, and subsequent local and internet connections require renewed authorization.
7. **Device and sharing controls in 0.4.0.** Check the sidebar, countdown and permission summary at 100% and 150% Windows display scale. Change the PC’s address, refresh on Android and verify the saved computer reconnects. Tap the page header and check the route and four permissions. Toggle reverse scrolling and tap feedback, then restart the app. Share a link, decline once, then approve. Verify that only clipboard text changes on the intended PC. With two paired phones, switch recipients while the Windows picker is open and confirm Lex blocks the send. Open the receive folder.
8. **Video playback.** Play a known 60 FPS clip, choose **Screen → Display → Smooth** and turn on **Stream stats**. Record displayed FPS, target, resolution, traffic and input lag for a minute in full screen. Check a 60 or 120 Hz display against 60 FPS and a 90 Hz display against 45 FPS. Compare **Video · 30 FPS** and **Low data** over local Wi-Fi, mobile data and forced relay. Check a completely still desktop in portrait and landscape, then test monitor switching and touch accuracy.
9. **Connection recovery.** Briefly drop Wi-Fi during a drag, a download and a screen session. Confirm the PC releases held input, a recovered viewer shows fresh pixels and transfers resume at a nonzero offset. Repeat and choose **Stop reconnecting** on the PC. Confirm a manual connection is needed. Check a direct internet session can recover over an authorized relay.
10. **Large folders.** Share 10,000 files, search for a file on the last page, sort by size, select across pages and jump directly to page 173. Add and delete files on the PC and press **Refresh**. Verify the count and selection reset, then withdraw the share and confirm access ends.

For an independent digest comparison after a hardware download, run these commands in PowerShell with USB debugging enabled. Substitute the two actual paths. Each new test file has its own expected hash.

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath 'C:\LexTest\source.bin'
adb pull /sdcard/Documents/LexTest/source.bin "$env:TEMP\lex-phone-received.bin"
Get-FileHash -Algorithm SHA256 -LiteralPath "$env:TEMP\lex-phone-received.bin"
```
