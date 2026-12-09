# Verification

## Build artifacts

The Android debug build and x64 Windows self-contained publish both completed. Android's package tools verified the APK signature (v2), minimum API 26 and launcher activity. Android lint reported zero errors and three warnings, covering the certificate-pin trust manager and two views constructed directly by Compose. The Windows output is an x64 PE GUI executable.

| Artifact | SHA-256 |
| --- | --- |
| `out/android/Lex.apk` | `ff817800b1e8e08d08c8662ce88c0350904a1f0e24d9b348a2f874345a0393c2` |
| `out/windows/Lex.Windows.exe` | `5c40e0311862468c1ed818373f8c65c12aa770c186d0885d2669c2eafa454475` |

## Integration results

The 1 GiB suite passed in an isolated Linux network namespace with a virtual Ethernet pair, LAN address `192.168.77.10/24`, broadcast address `192.168.77.255` and no default route. It ran the phone’s production Java transport on a JVM, the production .NET host and file handlers, and the Python TLS relay. A desktop test adapter recorded input, held-key state and clipboard text, and supplied two synthetic monitor frames.

| Check | Observed result |
| --- | --- |
| First pairing offline | Broadcast discovery returned the PC. Both endpoints calculated the same code. Declining on either side prevented trust. Approving both enabled local input. An incorrect certificate pin and a pairing attempt on the direct internet listener were rejected. |
| Input and permissions | Pointer deltas and Unicode text reached the adapter. Permission checks rejected unauthorized file, screen, clipboard and screen-click requests. The adapter released held input on disconnect and after heartbeat loss. |
| Interrupted upload | The local upload resumed at 268,435,456 bytes and finished at 1,073,741,824 bytes. Twelve mouse commands were acknowledged during the resumed payload. The longest observed acknowledgement took 3 ms in this run. |
| File handling | The host reported an overwrite conflict, accepted an approved replacement, rejected an invalid filename and a bad digest, and acknowledged a dropped-file offer. Pausing a file transfer kept the control connection usable. |
| Direct and forced relay | The direct listener reported **Direct**. A fresh session through the TLS relay reported **Relayed**. Aborting a blocked file read preserved the control connection. The screen channel delivered a synthetic frame for the selected monitor in low-data mode and the control channel accepted a normalized click. The 1 GiB download resumed at 268,435,456 bytes. |
| Disconnect and revoke | Owner disconnect ended the session and allowed a subsequent authorized connection. Revoking during a relayed download closed control and stopped the file stream before completion. Reconnection failed on local, direct and relay routes. |

The source, completed upload and completed download shared this SHA-256 digest.

```text
bc71eb4f7494178598b4a077e5ce57111db8fe93a9dae899fa0fd1a654017305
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
2. **Input and desktop controls.** Try a single click, double-click, two-finger right-click, scrolling, a held drag and two sensitivity settings. In a text editor send Unicode, use a modifier shortcut and press Esc. Cut the link while dragging, then repeat while holding Ctrl. After the disconnect timeout, check that physical mouse and keyboard input work normally. Exercise manual clipboard transfer in both directions, volume and media playback.
3. **Share and resume.** Enable file permission and choose receive folders on both devices. Share multiple photos through Android’s Share menu and drop multiple files into the Windows window. Check destination names, progress, cancellation, and both choices at an overwrite prompt. Transfer a 1 GiB file in each direction, interrupt around 256 MiB and reconnect. Verify a nonzero resume offset, responsive cursor movement during transfer, and matching full-file hashes. Select a local Android folder such as `Documents/LexTest` through the folder picker to exercise the Storage Access Framework.
4. **Away from home.** Restore the PC’s internet connection. Authorize this phone, enable screen and file access, configure a reachable direct endpoint and relay, and sync locally. Disconnect Wi-Fi on the phone and use mobile data. Check **Direct** when the public address is reachable. Retrieve a file, view the actual desktop, pinch to zoom, switch monitors, tap a visible target and try low-data mode. Repeat using **Force relay** and check **Relayed**. Also try **Internet** with the direct endpoint unreachable to exercise automatic fallback.
5. **Authorization changes.** Disable each of the four permissions and try the corresponding operation. Disconnect the session from Windows and verify that the phone can reconnect. During a new screen session with a download in progress, revoke the phone. Verify the screen stops updating, the download stops, and subsequent local and internet connections require renewed authorization.

For an independent digest comparison after a hardware download, run these commands in PowerShell with USB debugging enabled. Substitute the two actual paths. Each new test file has its own expected hash.

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath 'C:\LexTest\source.bin'
adb pull /sdcard/Documents/LexTest/source.bin "$env:TEMP\lex-phone-received.bin"
Get-FileHash -Algorithm SHA256 -LiteralPath "$env:TEMP\lex-phone-received.bin"
```
