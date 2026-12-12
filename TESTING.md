# Verification

## Build artifacts for 0.3.0

The Android debug build and x64 Windows self-contained publish both completed. Android's package tools verified the APK signature (v2), minimum API 26 and launcher activity. Android lint reported zero errors and three warnings, covering the certificate-pin trust manager and two views constructed directly by Compose. The certificate matches the 0.2.0 APK in commit `9187ff6`. The Windows output is an x64 PE GUI executable. Both builds embed the same installation instructions and download links.

| Artifact | SHA-256 |
| --- | --- |
| `out/android/Lex.apk` | `88b8f35863f2fcc6a9d4661f0d630dee384d56734f00e43aa7c82315b37c3536` |
| `out/windows/Lex.Windows.exe` | `7c9c25e56d34dd61013902c6e778e626643d907b6db91f64c713b18b1133d25f` |

## Android UI and gestures

All 17 Android tests passed. Ten unit tests cover click mapping, pan and crop limits, zoom, rotation, precision aiming, adaptive quality thresholds, JPEG metering and batch retrieval planning. Seven Robolectric tests exercise the Compose activity on simulated API 35 screens. They cover installation links, manual entry, the relay menu, touchpad settings, modifiers, file cancellation and history, searching and selecting multiple files, presentation controls, monitor and quality options, full-screen entry and exit, two-finger reveal, precision mode, Unicode quick typing, view-only permissions and the paused state.

The UI tests supply session data and images in memory. The [sample screens](Research.md) were captured in a separate Robolectric native graphics run. They illustrate layout and gestures with simulated desktop content.

Run from the repository root with JDK 17 and the Android SDK. The first run downloads the Robolectric Android runtime.

```sh
./android/gradlew -p android :app:testDebugUnitTest :app:lintDebug
```

On Windows use `./android/gradlew.bat -p android :app:testDebugUnitTest :app:lintDebug`.

## Integration results

The 1 GiB suite passed in an isolated Linux network namespace with a virtual Ethernet pair, LAN address `192.168.77.10/24`, broadcast address `192.168.77.255` and no default route. It ran the phone’s production Java transport on a JVM, the production .NET host and file handlers, and the Python TLS relay. A desktop test adapter recorded input, held-key state and clipboard text, and supplied two synthetic monitor frames.

| Check | Observed result |
| --- | --- |
| First pairing offline | Broadcast discovery returned the PC. Both endpoints calculated the same code. Declining on either side prevented trust. Approving both enabled local input. An incorrect certificate pin and a pairing attempt on the direct internet listener were rejected. |
| Input and permissions | Pointer deltas and Unicode text reached the adapter. Permission checks rejected unauthorized file, screen, clipboard and screen-click requests. The adapter released held input on disconnect and after heartbeat loss. |
| Interrupted upload | The local upload resumed at 268,435,456 bytes and finished at 1,073,741,824 bytes. The host acknowledged 27 mouse commands during the resumed payload. The maximum recorded round trip was 10 ms in this run. |
| File handling | The host reported an overwrite conflict, accepted an approved replacement, rejected an invalid filename, a bad digest and a corrupted partial file during resume, and acknowledged a dropped-file offer. Pausing a file transfer kept the control connection usable. |
| Direct and forced relay | The direct listener reported **Direct**. A fresh session through the TLS relay reported **Relayed**. Aborting a blocked file read preserved the control connection. The screen channel delivered a synthetic frame for the selected monitor in low-data mode and the control channel accepted a normalized click. The 1 GiB download resumed at 268,435,456 bytes. |
| Screen reuse | Ten successive 128 KiB synthetic pictures with identical bytes and moving pointer coordinates produced one JPEG payload and nine metadata-only replies. This saves 90% of the image bytes in this specific sequence. Network framing and TLS overhead are excluded. Changing the picture, monitor, preset or channel forced a fresh payload. A legacy request still received full image bytes. |
| Pause and resume | The PC skipped capture when paused, the control ping still succeeded, and the next unpaused reply included fresh image bytes. A right-click request reached the adapter. |
| Disconnect and revoke | Owner disconnect ended the session and allowed a subsequent authorized connection. Revoking during a relayed download stopped control, screen viewing and the active file stream before completion. Reconnection failed on local, direct and relay routes. |

The source, completed upload and completed download shared this SHA-256 digest.

```text
bc71eb4f7494178598b4a077e5ce57111db8fe93a9dae899fa0fd1a654017305
```

## Version compatibility

The 32 MiB suite passed with the 0.2.0 Java client and 0.3.0 host, and again with the 0.3.0 client and 0.2.0 host. The latter run also checked that the updated picture reader consumes full frames from an older companion when requesting reuse. These tests use the JVM transport and .NET fixture.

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

The runner builds the test host, checks the downloaded JARs against pinned SHA-256 values, generates a temporary relay certificate and runs all scenarios. A nonzero exit indicates failure. For a shorter development run, use `--mib 64`.

To reproduce the isolated run on Linux with user/network namespaces, virtual Ethernet support and `iproute2`, cache dependencies first. These commands create interfaces only inside the temporary namespace.

```sh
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
    python3 tests/run.py --mib 1024 --json-jar "$LEX_TEST_CACHE/json.jar" --tls-jar "$LEX_TEST_CACHE/conscrypt.jar"
'
```

## Physical device acceptance

The following checks are pending on an Android phone and an interactive Windows PC. Use the install instructions in the [README](README.md) and the [relay setup guide](relay/README.md).

1. **First pairing without internet.** Start with an unpaired phone, disable its mobile data, and unplug the router’s WAN cable. Keep the PC and phone on the LAN. Open **Pair a phone**, find the PC under **Nearby computers**, compare the codes and approve on both. In **Touchpad**, verify that a finger swipe moves the actual Windows cursor. Repeat using **Scan QR code** and **Enter IP**. Repeat with the PC joined to the phone’s hotspot.
2. **Input and desktop controls.** Try a single click, double-click, two-finger right-click, scrolling, a held drag and two sensitivity settings. Open **Install guide** on both devices and test both download links. In a text editor send Unicode, use a modifier shortcut and press Esc. Cut the link while dragging, then repeat while holding Ctrl. After the disconnect timeout, check that physical mouse and keyboard input work normally. Exercise manual clipboard transfer in both directions, volume and media playback.
3. **Share and resume.** Enable file permission and choose receive folders on both devices. Share multiple photos through Android’s Share menu and drop multiple files into the Windows window. Check destination names, progress, cancellation, and both choices at an overwrite prompt. Transfer a 1 GiB file in each direction, interrupt around 256 MiB and reconnect. Verify a nonzero resume offset, responsive cursor movement during transfer, and matching full-file hashes. Select a local Android folder such as `Documents/LexTest` through the folder picker to exercise the Storage Access Framework.
4. **Away from home.** Restore the PC’s internet connection. Authorize this phone, enable screen and file access, configure a reachable direct endpoint and relay, and sync locally. Disconnect Wi-Fi on the phone and use mobile data. Check **Direct** when the public address is reachable. Retrieve a file and open **Screen → Full screen**. Check rotation, automatic toolbar hiding, two-finger reveal, fit and fill modes, pinch zoom, pan, switching monitors, low-data mode and tap accuracy at each corner. Use Android Back and verify that the phone’s prior orientation and system bars return. Repeat using **⋯ → Force relay** and check **Relayed**. Also try **Internet** with the direct endpoint unreachable to exercise automatic fallback.
5. **Small targets and presentations.** Compare direct and precision clicks on a spreadsheet at mixed display scale factors. Check the visible pointer, lens, right-click and quick keyboard. Focus a slide deck, navigate forward and backward, test the presentation shortcuts and verify the phone timer. Search for and retrieve a batch of files from more than one results page.
6. **Privacy and authorization changes.** Use the PC’s screen pause switch while downloading. Verify that the previous picture clears, the sharing indicator changes, file progress continues and resuming shows a fresh picture. Disable each of the four permissions and try the corresponding operation. Disconnect the session from Windows and verify that the phone can reconnect. During a new screen session with a download in progress, revoke the phone. Verify the screen stops updating, the download stops, and subsequent local and internet connections require renewed authorization.

For an independent digest comparison after a hardware download, run these commands in PowerShell with USB debugging enabled. Substitute the two actual paths. Each new test file has its own expected hash.

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath 'C:\LexTest\source.bin'
adb pull /sdcard/Documents/LexTest/source.bin "$env:TEMP\lex-phone-received.bin"
Get-FileHash -Algorithm SHA256 -LiteralPath "$env:TEMP\lex-phone-received.bin"
```
