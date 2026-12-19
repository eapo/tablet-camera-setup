# Tablet camera setup

Offline Windows wizard that puts a one-tap camera icon on an Android tablet. The icon opens the camera full screen in VLC and keeps the screen awake only while that picture is in front.

The PC does not need internet. Copy this folder to the PC and run it. The tablet still needs a route to the camera, normally the same Wi-Fi network.

## Run it

1. Turn on USB debugging on the tablet.
2. Plug the tablet into this PC and tap Allow if it asks.
3. Put the tablet and the camera on the same network.
4. Double-click `Setup.bat`.
5. Enter the camera address and RTSP path. Press Enter to keep a value already shown.

When it finishes, the tablet shows the camera full screen. Press Home or Back and the tablet uses its normal sleep timer again. The next time, tap the Camera icon on the tablet.

`Setup.bat` reads no network address of its own. It does not download files and it does not call a model. Every program it runs is in this folder: `vendor\platform-tools\adb.exe`, the VLC apk, and `app\Camera.apk`.

## Address

The wizard asks for the camera address and the RTSP path. Port `554` is used unless you pass `-Port`. Leave the user name empty when the stream is open.

To keep an address on this PC without typing it every time, copy `local-defaults.example.ps1` to `local-defaults.ps1` and edit it. That file is gitignored.

If the camera requires a login, type the user name and password when asked. The wizard writes the address to `/sdcard/camera/stream.txt` on the tablet. A copy stays in the gitignored `devices` folder on the PC.

## Command line

```
Setup.bat -Yes -Ip 192.168.1.10 -StreamPath /stream
Setup.bat -Yes -Ip 192.168.1.10 -StreamPath /stream -User admin -Password secret
Setup.bat -Serial ABCDEF -Yes -Ip 192.168.1.10 -StreamPath /stream
```

`-Yes` accepts `local-defaults.ps1` when that file exists, and otherwise uses the values you pass. It asks no questions.
`-Force` continues when the tablet cannot ping the camera, or when the tablet does not match the bundled player.
`-Serial` picks one tablet when several are plugged in.
`-Port` changes the RTSP port. The default is 554.

## What the wizard does

1. Starts the adb in `vendor\platform-tools`. If another adb has marked the tablet offline, it restarts that server. Other adb clients disconnect until they start again.
2. Waits until the tablet is authorized.
3. Shows the tablet adb reported.
4. Pings the camera from the tablet.
5. Installs `vendor\vlc\org.videolan.vlc.apk` when that package is missing. An existing VLC install is left as it is.
6. Installs `app\Camera.apk` (package `cam.shortcut`).
7. Writes the RTSP address to `/sdcard/camera/stream.txt` and a wake token to `/sdcard/camera/token.txt`.
8. Asks the tablet to keep Wi-Fi connected while the screen is off.
9. Turns on wireless adb until the next reboot, when this PC is connected by USB.
10. Opens the Camera shortcut. Success is the shortcut in front when the lock screen is up, or VLC in front with the screen lock `cam:screen` held when the tablet is unlocked.

The shortcut reads one line from `stream.txt`. The line has to start with `rtsp://`. When the file is missing or the line is unusable, the shortcut closes without opening a stream. A second open stops the player first, then starts it again, so the picture is created on a fresh surface. When the lock screen is up, the shortcut draws the stream in its own window, in front of the lock. Leaving that picture puts the lock back.

## From another phone

Automation (`com.jens.automation2`) uses the action **Trigger a URL**. Choose **GET**. Paste the whole address the wizard prints into **URL to trigger**. Leave the user name, the password, and every parameter name/value row empty. **POST** and **Run script or executable** do not wake the tablet. The shortcut listens on port `8766` and wakes the screen only when the path matches the token in `/sdcard/camera/token.txt`. The listener starts at boot.

The same wizard prints an `adb connect` command. That connection drops when the tablet reboots. The HTTP request does not. The token and the tablet address stay in the gitignored `devices` folder and in `local-defaults.ps1`. They are not part of this repository.

Run the wizard again to point the icon at a different camera. That replaces `stream.txt` and opens the new address.

## Tablet

- Android 4.4 or newer (API 19)
- CPU ABI `armeabi-v7a`
- USB debugging allowed for this PC
- About 50 MB free for VLC, when VLC is not already installed

The bundled player is VLC 3.7.2, package `org.videolan.vlc`, native code `armeabi-v7a`.

Windows USB drivers are left alone. This wizard expects the tablet to already show up as an adb device.

## Screen

Tapping Camera while the tablet is unlocked starts VLC's video player on the stream. A wake from the lock screen draws the stream in the shortcut, because the external player stays behind a PIN. A small service takes a bright screen wake lock tagged `cam:screen`. While the picture is the front app, the lock is held. Leaving it releases the lock and the keyguard. The tablet's sleep timer stays as you set it.

The first launch also asks the home screen to add a Camera shortcut. The app drawer icon is the reliable one tap.

## Files

| Path | Role |
| --- | --- |
| `Setup.bat`, `setup.ps1` | Wizard |
| `app\Camera.apk` | Camera shortcut, already built and v1-signed |
| `app\src` | Source for that shortcut |
| `app\debug.keystore` | Debug signing key. Store password and key password are `android` |
| `build-app.ps1` | Optional rebuild. Needs an Android SDK. The wizard does not run it |
| `vendor\platform-tools` | Windows adb 37.0.0-14910828 |
| `vendor\vlc` | VLC 3.7.2 apk and the GPL text |

`build\`, `devices\`, and `local-defaults.ps1` stay on this PC.

## Rebuild the shortcut

On a PC that has the Android SDK and a JDK whose `javac` accepts `--release 8`:

```
powershell -NoProfile -ExecutionPolicy Bypass -File build-app.ps1
```

The script looks for the SDK in `ANDROID_HOME`, `ANDROID_SDK_ROOT`, then `%LOCALAPPDATA%\Android\Sdk`. It signs `app\Camera.apk` with `app\debug.keystore`.

The keystore is in this repository so a rebuilt apk replaces the installed one. The password is `android`. Anyone with this repository can sign an update for package `cam.shortcut`. Use it only for this sideloaded shortcut.

Android 4.4 installs a v1 (JAR) signature. The build script turns v2 and v3 signing off for that reason.

## License

The wizard and the Camera shortcut are MIT. See [LICENSE](LICENSE).

VLC is GPL-2.0-or-later. See [vendor/vlc/COPYING](vendor/vlc/COPYING) and [vendor/vlc/NOTICE](vendor/vlc/NOTICE). Source: https://code.videolan.org/videolan/vlc-android

The adb binaries are the Android SDK platform-tools. See [vendor/platform-tools/NOTICE](vendor/platform-tools/NOTICE).
