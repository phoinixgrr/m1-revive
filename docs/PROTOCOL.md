# YI M1 wireless protocol

This is how the YI M1 talks to a phone, as far as the community has worked it out. It applies to firmware 2.2 and
later; 3.2-int is the last release. M1 Revive implements everything on this page.

Sources and thanks:
- [bullbin/xiaoyi_m1_re_liveview](https://github.com/bullbin/xiaoyi_m1_re_liveview): BLE handshake and UDP live
  view (MIT).
- [Qgrade's command notes](https://gist.github.com/Qgrade/ad147a94043ec2319f0156031e0c6d48): HTTP commands and
  replies.
- [protyposis/yi-mirrorless-firmware-tools](https://github.com/protyposis/yi-mirrorless-firmware-tools): firmware
  format.

## 1. Bluetooth LE: pairing and unlocking Wi-Fi

Every value is plain ASCII. Characteristics are under service `41106dd9-25ad-477b-a884-5038b6de4649`, and all share
the suffix `-25ad-477b-a884-5038b6de4649`.

| UUID prefix | Op | Purpose |
|---|---|---|
| `41106da0` | write | Pairing request: `"<protocol>,<key>,android"`, where key is a random number from 0 to 99998 |
| `41106da2` | read | Firmware info: `"<protocol>,<body fw>,<variant>[,<lens fw>]"`, e.g. variant `M1INT` / `M1CN` |
| `41106da4` | write | Start session: `"<protocol>,<key>,<crc32("1"+key+token)>"`. Write status 0 means accepted |
| `41106da5` | write | Wi-Fi switch: `"ON"` |
| `41106da6` | read | Wi-Fi credentials: `"<SSID>,<8-digit passphrase>"` (needs an unlocked session) |
| `41106da7` | notify | Pairing result: a token, or empty if the user declined on the camera |
| `41106da9` | write | Forget pairing |
| `41106dac` | write | Set clock: local wall-clock seconds (UTC epoch plus zone offset) |
| `41106dad` | write | `"3"` after the session starts (remote-control mode) |
| `41106dae` | notify | Lens info, e.g. `"3,1,1.1,LUMIX G 25/F1.7"` |
| `41106daf` | notify | Camera events `"ac,<n>"`: 3, 7, 8 and 9 end the remote session |

**First time:** enable notifications on `a7`, then write `a0`. The camera shows *Accept / Decline*. On Accept, `a7`
notifies a token. Keep the key and token: the camera stores **one** pairing, so pairing another phone or app
replaces it.

**Every time:** write `a4` with the stored key and token. If the write is rejected (non-zero status), pair again.
Then, if `af` exists, subscribe to `af` and `ae` and write `"3"` to `ad`. Read `a6` for the Wi-Fi details, write
`"ON"` to `a5`, and optionally sync the clock on `ac`.

## 2. Wi-Fi

The camera becomes an access point: WPA2, 2.4 GHz 802.11n, SSID `YI_M1_xxxxxx`. The 8-digit passphrase can change
between sessions. The camera is at **192.168.0.10** and only gives an IP address to the **first** client.

On Android 10 and later, apps can't add Wi-Fi networks any more: that is why the old YI app fails with
"WifiManager add network failed". The fix is `WifiNetworkSpecifier`, then binding the app's traffic to that network
so it isn't routed to mobile data.

## 3. HTTP commands

`GET http://192.168.0.10/?data=<json>`. The original app only percent-encoded `"`, space, `'`, `<`, `>` and `#`,
leaving `{}`, `:` and `,` as they are. Replies are JSON with `"code": 200` on success. The camera's web server
handles one request at a time.

| Command | Parameters | Notes |
|---|---|---|
| `GetCameraStatus` | – | `{"batteryLevel","SurplusPhotoCnts","lenVer","lenType"}` |
| `GetFileList` | `range_start`, `range_end` (1-based, inclusive), `filetype` (`all`/`JPG`/`DNG`) | `data: [{path, date, filetype, protectStatus}]`, newest first on firmware 3.2 |
| `GetFileInfo` | `path` | EXIF-ish: `shutter_speed`, `FNumber`, `ISO`, `FocalLength`, `width`, `height`… |
| `GetFile` | `path`, `date`, `resulotion` (sic): `Thumbnail` / `MidThumb` / `Original` | returns the bytes |
| `DeleteFile` | `file_list`: array of paths | |
| `RCStartRemoteCtl` / `RCStopRemoteCtl` | – | starts/stops live view + remote control |
| `RCDoShooting` | – | shutter |
| `RCDoFocus` | `Mode`: `Auto`, or `Manual` with `Posx`, `Posy` on a 720×480 grid | refused with code 1000 while in MF. See the note on the lens ring below |
| `RCSwitchDialMode` | `DialMode`: `Auto P A S M` | |
| `RCShutterSpeedSet` | `ShutterSpeed`: `60s` … `1/4000s`, `BULB`, `TIME` | |
| `RCFNSet` | `Fnumber`: `1.0` … `32` | |
| `RCISOSet` | `ISO`: `Auto 100 … 25600` | |
| `RCEVSet` | `EV`: `-5.0` … `5.0` in thirds | |
| `RCWBSet` | `WB`: `Auto Sunny Cloudy Shadow Incandescent` or `2000`…`11500` K | |
| `RCFocusModeSet` | `FocusMode`: `S-AF C-AF MF` | |
| `RCMFAdjust` | `Operation`: `NearS NearF FarS FarF` (slow/fast) | For lenses with no focus ring only: the original app shows its near/far control when the status block has `FocusSupport` = `2`. On the LUMIX G 25/F1.7 (`FocusSupport` 0) the camera answers 200 and does nothing |
| `RCDriveModeSet` | `DriveMode`: `Single Continuous 2SDelay 10SDelay` | |
| `RCMeteringModeSet` | `MeteringMode`: `Multi CenterWeighted Spot` | |
| `RCFileFormatSet` | `FileFormat`: `JPG-S/M/L RAW RAWJ-S/M/L` | |
| `RCImageQualitySet` | `ImageQuality`: `50 20 16 8 3 VGA` | |
| `RCImageAspect` | `ImageAspect`: `4:3 3:2 16:9 1:1` | |
| `RCChooseColorMode` | `ColorMode`: `Standard Portrait Vivid NaturalBW HContrastBW` | |

Firmware upload commands (`UpdateFW`, `UpdateLenFW`) exist. **Don't use them.**

**The lens ring dies after autofocus.** With the LUMIX G 25/F1.7 the focus ring works in MF, until the camera has
autofocused while connected. After that the ring (and `RCMFAdjust`) does nothing in MF until the camera is power-cycled.
Switching modes alone is safe. Found by testing on firmware 3.2-int, and the original YI app (3.1.6) behaves the same,
so this is a firmware bug. None of these brought the ring back: re-selecting MF, going through C-AF, `RCMFAdjust`,
`RCCancelShooting`/`RCCancelShooting1`, the shutter, changing aperture or dial mode, or stopping and restarting remote
control. The firmware's command table has no other focus command (only `RCDoFocus`, `RCFocusModeSet`, `RCMFAdjust`),
and `RCFocusModeSet` rejects the fourth focus mode it lists, `MF+PF` (HTTP 404). `RCGetCameraCfg`, which the original
app sends, is not in the firmware's table: once it hung the camera into a restart (which revived the ring), once it
returned 404. Sent from a screen where remote control is stopped (`RCStopRemoteCtl`, wait 1 s, `RCGetCameraCfg`), it
made the camera hang, drop its Wi-Fi about 6 s later and come back within a minute, with the ring working again, on
2 of 3 tries (the other answered 404). M1 Revive offers this as "Restart camera" when MF follows autofocus. Otherwise: set MF before any
autofocus, or power-cycle the camera.

## 4. Live view (UDP 54321)

While remote control is on, the camera sends frames to UDP port 54321. On firmware 3.2 and later, each frame is
split into datagrams with a 12-byte big-endian header: `frame id`, `packet count`, `packet index`. Older firmware
sends one RTP-framed datagram per frame.

A reassembled frame is a **2048-byte NUL-padded JSON status block**, then an **800×600 JPEG** (baseline, 4:2:2, about 55 KB in ~39 datagrams, no restart markers: after a lost datagram only the part of the picture before the gap can be decoded). The status keys are
`BatteryLevel`, `SurplusPhotoCnts`, `ExposureMode`, `ShutterSpeed`, `Fnumber`, `FnumberMin`, `FnumberMax`,
`ISOSetting`, `ISOAutoValue`, `EV`, `WB`, `FocusMode`, `FocusSupport`, `DriveMode`, `DelayShootCnt`,
`MeteringMode`, `FileFormat`, `ImageQuality`, `ImageAspect`, `ColorMode` and `LensStatus`.
