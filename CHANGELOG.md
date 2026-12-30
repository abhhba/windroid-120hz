# Changelog

## 0.7.8-phone.9

- Offer 90 and 120 Hz on compatible Android displays at the active resolution.
- Open Device+ controls, screen pinning and restart controls to all phone edition users.
- Keep the fixed native modes specific to 1272 × 2772 displays.

## 0.7.8-phone.8

- Localize WinDroid and Device+ in English, Simplified Chinese, Japanese, Korean, French and German.

## 0.7.8-phone.7

- Select 60, 90 or 120 Hz across Android and the Windows display stack. See the [presentation measurements](phone/benchmarks/summary.json).
- Fit the screen around the top corners, use edge gestures, pin the Android task and restart Windows from Settings.
- Read sensors and connection status in Device+ and request a one-time foreground location check.
- Build from a clean checkout using [Gradle](docs/build-120hz.md) without including the system image.

## Upstream history

Versions before 0.7.3 were never published; they are listed so that the numbers make sense.

## 0.7.8

- **The app's own pages look and work like Windows 10 Mobile's Settings**: a list of pages with the back and Start buttons at the bottom, the same switches, buttons, dialogs, dots and page changes, for Settings, the download, "Windows is off", errors, and the page about Android's process limit. They are light or dark and in the accent colour as chosen in Windows (Settings > Personalization), and follow a change there at once. The fonts are Windows' own, read from its installed drive; before that they are Android's.
- The **Menu** button is a plain gear now, beside Windows where the screen has room for it.
- Windows starts in black from the first moment, without a flash of blue.
- **Settings**: "Download & update" and "Import local image file" act at once, without a page in between. A running Windows is shut down in order first, after a question. A file that is no Windows image is refused before anything is stopped.
- **Downloads** find the fastest mirror by themselves; the setting for it is gone, and an earlier choice no longer counts. The page shows the time that is left, and a download can be cancelled and resumed later.
- Coming back from Settings no longer starts a Windows that was turned off.

## 0.7.7

- **Settings menu & launcher shortcut**: long-press the WinDroid launcher icon (patterned after iDroid) or tap the top-right **Menu** button (replacing the old Log button) to open Settings with live log viewer, app version & update controls, download mirror selector, Windows image info, GPU toggle, and shutdown.
- **In-app self-update**: automatically checks GitHub Releases every 12 hours on cold start (and manually from Settings), downloads with mirror acceleration and resume, verifies SHA-256 and APK signing certificate lineage, and prompts to install with release notes. Respects the user's selected download mirror and preserves existing/local Windows images.
- **Bundled small Windows overlay updates**: small Windows drivers (`pntd3d.dll`, `pntspeaker.dll`, 64/32-bit `pntcamera.dll`), ARM32 forwarders, `VideoSinkOTA.dll`, and built-in W10M apps (~1.2 MB total) are now bundled inside the APK and synced incrementally on boot, avoiding frequent re-downloads of the ~670 MB `windows.w10p` image.

## 0.7.6

- **Office Mobile (Word, Excel, PowerPoint, OneNote)** no longer crashes on startup with `0xC0000602` due to expired embedded
  2020-01-01 offline licensing tokens and certificates, and Word, Excel, and PowerPoint can now create and edit documents locally
  without signing in.
- **Word & Excel no longer hang indefinitely on "Creating..."**: fixed `NtLockFile` / `NtUnlockFile` so distinct byte-range locks
  near `2^64` (used by Office's `CsiImm.dll` / `ByteStorageOnFS`) map 1-to-1 instead of colliding on the top clamped host offset.
- **Windows' own Camera** no longer says "Can't start your camera", `0xA00F4246(0x80040154)`. It is a 32-bit program, and our
  camera component existed only for 64-bit ones. The image has both now, and an APK built beside an image brings the new one to a
  Windows that is installed already.
- **Windows' own Camera no longer ends by itself** (`0x505`) a second or two after it has opened the camera. `VideoSinkOTA.dll`,
  which Windows loads before it shows a video, was left out of the image by mistake. New images have it; for a Windows that is
  installed already, see `w10m.add` in `docs/research/09-camera.md`, section 12. In virtual machines it takes photos with both
  cameras; the result on a phone is not known yet.
- Windows' sensor service starts when a program asks for it. Without it Camera worked with a value that nobody had set.
- When a program dies, the log names the error, the library and the callers once more at its end.
- A 32-bit program no longer loses its number and date formats shortly after its start, which could end it (Camera at the shutter).

## 0.7.5

- Auto-download `windows.w10p` directly from GitHub Releases with China mirror acceleration and SHA-256 verification.
- Keep full bundles for preinstalled Store stub apps and upgrade them automatically in `W10MApps`.

## 0.7.4

- All 28 preinstalled Microsoft Store apps now open and render cleanly (Alarms & Clock, Calculator, Camera, Excel, Feedback Hub,
  Groove Music, Maps, Messaging, Money, Movies & TV, News, OneDrive, OneNote, Outlook Calendar, Outlook Mail, People, Phone,
  Photos, PowerPoint, Skype, Store, Tips, View 3D Preview, Voice Recorder, Wallet, Weather, Word, Xbox).
- Registry: enable Store `ApiBypass` (ARM64 and `WowAA32Node`), restore `MapsBroker` to demand-start, and populate
  `DeviceTargetingInfo` defaults at boot and in `full.toml`.
- Kernel: add virtual no-SIM RIL device (`\Device\PntRil`) for Phone, handle `ProcessMemoryExhaustionInfo` (`0x3E`) for Outlook
  Mail/Calendar (`HxTsr.exe`), map `\BaseNamedObjects\AppContainerNamedObjects` for OneNote (`RuntimeBroker`), and allow
  single-register Thumb-2 `LDM`/`STM` in `dynarmic` for Skype.
- App: strip the expired `SGSignature` trailer from Xbox SmartGlass `7.rsrc` before boot so Xbox opens past 2024.

## 0.7.3

- The app can be built without Windows files. Such a build starts a Windows that is installed already, or asks for a pack
  (`windows.w10p`) that you made yourself.
- The source is a repository now, with a licence (GPL-3.0), documentation in English, and builds by GitHub Actions.
- Releases are signed with the project's own key. Android accepts it as an update of the earlier versions.

## 0.7.2

- The project is called WinDroid, and has a new icon. Files and settings of Windows stay.

## 0.7.1

- **Camera+** no longer fails with 80004005 on a new or updated installation: the cameras are now entered in Windows' list by its own
  service, once, when they are missing there.
- Camera+ waits while the cameras are being set up, and names the step at which an error happened.
- The app no longer ends when Android's camera service restarts.

## 0.7

- Sound, camera, battery, time zone.
- Six apps of the project's own: Calculator+, Photos+, Notes+, Clock+, Camera+, Browser+.
- System apps whose installation was cut off come back at the next start.
- Turning Windows off from the notification.
- Apps cannot change `C:\Windows` and `C:\Programs`.
- Processor features are reported as the phone has them.

## 0.6 and before

- 0.6.1: the guide for Android's child process limit.
- 0.6: packs that unpack in seconds, Windows' folders in Android's Files app, no drive Z: any more.
- Earlier: from `cmd.exe` over services, the compositor and the setup wizard to Start and the first apps; ARM32 programs.
