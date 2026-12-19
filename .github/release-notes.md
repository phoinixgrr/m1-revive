Android app for the YI M1 mirrorless camera. Requires Android 10 or newer.

**New in 0.0.2**
- Smoother live view: about 27-29 pictures a second when the camera's stream is steady, up from about 14. Frames are rebuilt from out-of-order packets, frames that lost a packet still update the top of the picture, and Bluetooth is closed once Wi-Fi is up (it shared the radio and caused stalls).
- Auto-connect: with the app open, switching the paired camera on is enough. Turn off **Connect automatically** on the connect screen if you'd rather tap.
- Installs as an update over 0.0.1.

**Install:** download `m1-revive-*.apk` below and open it on your phone. You may need to allow installing apps from your browser or file manager.

**First connection:** switch the camera on, tap **Connect**, press **Accept** on the camera, and tap **Connect** when Android asks to join `YI_M1_…`. See the [README](https://github.com/phoinixgrr/m1-revive#first-connection) for details and troubleshooting.

**Included:** live view, remote shutter, all exposure settings, self-timer, time-lapse, bracketing, grid and histogram, auto-save to phone, photo browsing by day, download, share (quick or original) and quick edits.

Tested on firmware 3.2-int with a Pixel 10 Pro XL (Android 17). Reports from other phones and firmware versions are welcome in Issues.

Verify the download: `sha256sum -c m1-revive-*.apk.sha256`
