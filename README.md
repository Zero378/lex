# Lex

Use an Android phone as a touchpad and keyboard for your Windows PC. A local session also supports file transfers, screen viewing, clipboard text and media controls. Pairing works over Wi-Fi or a phone hotspot with the internet disconnected. The PC must be awake, signed in, and running the companion.

## Install the builds

The packaged builds are `out/windows/Lex.Windows.exe` for x64 Windows and `out/android/Lex.apk` for Android 8.0 or newer. The Windows executable includes its .NET runtime. The APK is debug-signed for sideloading.

Run these PowerShell commands from the repository root on the PC. For the phone install, use Android SDK Platform-Tools with `adb` on your path. Connect the phone by USB, enable USB debugging, and accept the phone’s USB authorization prompt. You can unplug USB after installation.

~~~powershell
$lexDir = Join-Path $env:LOCALAPPDATA 'Programs\Lex'
New-Item -ItemType Directory -Force $lexDir | Out-Null
Copy-Item '.\out\windows\Lex.Windows.exe' $lexDir -Force
Start-Process (Join-Path $lexDir 'Lex.Windows.exe')

adb install -r '.\out\android\Lex.apk'
adb shell am start -n dev.lex.remote/.MainActivity
~~~

## Pair and move the cursor offline

1. Connect both devices to the same LAN, or turn on your phone’s Wi-Fi hotspot and connect the PC to it. For the WAN-unplugged test, leave the router powered and unplug its internet cable.
2. In the Windows **Devices** tab, select **Pair a phone**. This opens a two-minute pairing window and displays a QR code and the PC’s LAN addresses.
3. Open Lex on the phone. Select the PC under **Nearby computers**, use **Scan QR code**, or choose **Enter IP** and type one of the displayed LAN addresses.
4. Compare all three groups of the confirmation code on both devices. When they match, select **Codes match** on each. The phone connects and shows **Local**. Slide a finger across **Touchpad** to move the Windows cursor.

If the PC does not appear, select **Refresh** on the phone. QR and manual entry bypass discovery. Both devices must be able to reach each other on the LAN. Guest Wi-Fi with client isolation can block this.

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
| Mouse and keyboard | Tap to click, tap twice to double-click, tap with two fingers to right-click, slide two fingers to scroll, or hold and drag. Adjust **Sensitivity** on the touchpad. In **Keyboard**, enter Unicode text and tap **Send text**. Tap a modifier to hold it and tap again to release it. |
| Send files to Windows | Enable **Send and retrieve files**. Choose **Lex** in Android’s Share menu or use **Files → Send files**. Windows saves to the folder shown in **Files → Receive on this PC**. |
| Retrieve files on Android | On the phone, choose **Files → Receive folder** and select a writable subfolder that supports renaming. Drop files onto the companion window to offer them to the connected or selected phone. To browse later, choose **Choose shared folder…** on Windows, then **Refresh** and **Retrieve** on the phone. |
| Manage a transfer | Follow the progress in **Files**. Use **Cancel** or **Resume** on the phone, or **Pause active transfers** on Windows. Reconnect to resume interrupted jobs. Approve **Replace existing file** for a name conflict. Lex verifies completed files with SHA-256. |
| View a monitor | Enable **View screen**, then open **Screen**. Tap the monitor selector to cycle displays, pinch to zoom and drag to pan. Enable input access to click on the image. **Low data** reduces image size, JPEG quality and refresh rate. |
| Clipboard and playback | In **Controls**, explicitly copy text from the PC or send phone clipboard text after enabling **Share clipboard**. Input access enables volume and playback buttons. |

**Disconnect session** ends the current session, including its file and screen connections. **Revoke phone** also removes the phone’s trust. Windows releases injected keys and mouse buttons on disconnect or after the idle timeout for a silent link failure.

## Connect over mobile data

Before leaving home, configure a reachable direct address, a self-hosted relay, or both under **Internet access** on the PC. Enable **Allow internet access** for the specific phone, apply its permissions and connect locally once to sync its routes. On mobile data, select **Internet** on the paired PC’s card. Lex prefers the direct route and falls back to the relay when the direct connection is unavailable. **Force relay** exercises the relay route. Both devices display the active route. [Direct routing and self-hosted relay setup](relay/README.md)

## Build from source

Run these commands in PowerShell at the repository root. Building requires the **.NET 10 SDK**, **JDK 17**, and the **Android SDK Command-line Tools**. Set `JAVA_HOME` and `ANDROID_HOME` to your JDK and Android SDK directories, and put `sdkmanager` and `adb` on your path. The first build downloads dependencies.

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

- [Product requirements](PRD.md)
- [Architecture and protocol](Architecture.md)
- [Delivery milestones](Phases.md)
- [Test results and physical-device acceptance checklist](TESTING.md)
