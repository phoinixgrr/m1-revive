<p align="center">
  <img src="docs/logo.svg" width="128" alt="M1 Revive logo">
</p>

<h1 align="center">M1 Revive</h1>

<p align="center">
  <a href="https://github.com/phoinixgrr/m1-revive/actions/workflows/build.yml"><img src="https://github.com/phoinixgrr/m1-revive/actions/workflows/build.yml/badge.svg?branch=main" alt="Build"></a>
  <a href="https://github.com/phoinixgrr/m1-revive/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/phoinixgrr/m1-revive/build.yml?branch=main&label=tests&logo=github" alt="Tests"></a>
  <a href="https://github.com/phoinixgrr/m1-revive/releases/latest"><img src="https://img.shields.io/github/v/release/phoinixgrr/m1-revive?label=release" alt="Latest release"></a>
  <a href="https://github.com/phoinixgrr/m1-revive/releases"><img src="https://img.shields.io/github/downloads/phoinixgrr/m1-revive/total?label=downloads" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white" alt="Android 10+">
  <a href="LICENSE"><img src="https://img.shields.io/github/license/phoinixgrr/m1-revive" alt="MIT license"></a>
  <a href="https://github.com/phoinixgrr/m1-revive/stargazers"><img src="https://img.shields.io/github/stars/phoinixgrr/m1-revive?style=social" alt="Stars"></a>
</p>

An Android app for the YI M1 mirrorless camera, replacing the official *YI Mirrorless* app that YI abandoned.

The official app is 32-bit only, so it won't install on current 64-bit-only phones (Pixel 7 and later, among
others). Where it does install, it can't join the camera's Wi-Fi on Android 10+. M1 Revive was written from
scratch. It needs no account and has no cloud or tracking, and the APK is about 2 MB.

The story behind it: [My YI M1 Was Abandoned, So I Had AI Help Me Write It a New App](https://www.mastori.dev/posts/yi-m1-camera-new-android-app/).

<p>
  <img src="docs/screenshots/welcome.png" width="19%" alt="Welcome screen with the Connect button">
  <img src="docs/screenshots/remote.png" width="19%" alt="Remote control with live view">
  <img src="docs/screenshots/photos.png" width="19%" alt="Photos on the card, grouped by day">
  <img src="docs/screenshots/share.png" width="19%" alt="Sharing options">
  <img src="docs/screenshots/edit.png" width="19%" alt="Quick editor">
</p>

## Features

**Remote**
- Connect with one tap: the camera is found over Bluetooth and the phone joins its Wi-Fi automatically.
- Auto-connect: with the app open, switching the paired camera on is enough. It can be turned off.
- Live view, tap to focus, remote shutter (the volume keys work as a shutter too).
- Every setting: mode, shutter, aperture, ISO, EV, white balance, focus, drive, metering, format, size, aspect,
  color style.
- Self-timer, time-lapse (2 s to 5 min intervals) and exposure bracketing (3/5/7 shots).
- Grid and histogram overlays.
- Optional auto-save: each new shot is copied to the phone right after it's taken.

**Photos**
- Browse the card by day. Filter by JPG, RAW or not yet on the phone.
- Swipe through photos full screen; pinch or double-tap to zoom.
- Copy all new photos, a day, or a selection to `DCIM/M1 Revive`. JPG and DNG are both supported.
- Share to any app. *Quick share* sends 2048 px copies (fast in messaging apps, camera metadata removed);
  *Original* sends the full file.
- Quick edits: rotate, crop (1:1, 4:5, 16:9, 3:2), brightness, contrast, saturation, warmth, B&W. Edits are
  saved as a new copy; the photo on the card is never changed.

The camera's clock is set from the phone on every connect.

## Install

Download the APK from [Releases](../../releases) and open it on your phone. Requires Android 10 or newer.

## First connection

1. Switch the camera on. Firmware 3.2 (the last release) is tested; older 3.x versions should work.
2. Close the old YI app if it's open. The camera talks to one app at a time.
3. Tap **Connect** and allow Bluetooth / Nearby devices.
4. Press **Accept** on the camera when it asks to pair. This is needed only once.
5. When Android asks to join `YI_M1_xxxxxx`, tap **Connect**.

After that, the app connects by itself whenever it's open and the camera is switched on (turn off
**Connect automatically** on the connect screen if you'd rather tap).

## Troubleshooting

- **Camera not found:** check it's on and nearby, then turn the phone's Bluetooth off and on.
- **Camera asks to pair again:** another app paired with it since. The camera remembers only one phone.
- **Stuck joining Wi-Fi:** if `YI_M1_…` is saved in Android's Wi-Fi settings, forget it there and retry.
- **Live view freezes:** the app restarts it after a few seconds. If it stays frozen, disconnect and reconnect.

When reporting a bug, include your Android version, the camera firmware, and if possible
`adb logcat -s M1Ble M1Wifi M1Connect M1VM M1Live M1Http`.

## How it works

Pairing and session unlock go over Bluetooth LE. After that, the camera's Wi-Fi carries everything else: HTTP
commands to `192.168.0.10`, and live view as UDP on port 54321. The phone is bound to the camera's network, so
it works with mobile data on. The protocol is documented in [docs/PROTOCOL.md](docs/PROTOCOL.md).

## Building

```sh
./gradlew testDebugUnitTest assembleDebug
```

Requires JDK 17 and the Android SDK with platform 37.2. For release builds, set `M1_KEYSTORE`,
`M1_KEYSTORE_PASSWORD`, `M1_KEY_ALIAS` and `M1_KEY_PASSWORD`, as Gradle properties or environment variables.

## Credits

Built on reverse engineering by
[bullbin](https://github.com/bullbin/xiaoyi_m1_re_liveview) (BLE handshake, live view),
[Qgrade](https://gist.github.com/Qgrade/ad147a94043ec2319f0156031e0c6d48) (HTTP commands) and
[protyposis](https://github.com/protyposis/yi-mirrorless-firmware-tools) (firmware tools).

## License

MIT. Not affiliated with YI Technology or Xiaomi; the names are used only to identify the camera. Contains no
code from the original app.
