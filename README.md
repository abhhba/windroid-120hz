# windroid-120hz

[简体中文](README.zh-CN.md) · [Phone guide](docs/phone-plk110.md) · [Build](docs/build-120hz.md) · [Upstream WinDroid](https://github.com/WindySha/WinDroid)

[![Android](https://github.com/abhhba/windroid-120hz/actions/workflows/apk.yml/badge.svg?branch=main)](https://github.com/abhhba/windroid-120hz/actions/workflows/apk.yml)
[![Tests](https://github.com/abhhba/windroid-120hz/actions/workflows/test.yml/badge.svg?branch=main)](https://github.com/abhhba/windroid-120hz/actions/workflows/test.yml)
[![GPLv3](https://img.shields.io/badge/license-GPLv3-285C86)](LICENSE)

An independent edition of WinDroid for the **OnePlus 15 (PLK110)**. It runs Windows 10 Mobile inside an Android app. Choose 60, 90 or 120 Hz in Settings. The Android display request, Windows display mode and PocketNT scanout clock use the same rate. No root or firmware changes are needed.

The 120 Hz profile was measured on one PLK110 with Android 16, ColorOS and an Adreno 840. It is enabled only for that model and the `run.w10m.app.phone` package. Other devices keep the 60 Hz guest default. First setup always uses 60 Hz.

## What ran at 120 Hz?

![Presented FPS during swipes on the PLK110. The phone.7 build averaged 120.0 in Start, 120.3 in the app list and 119.8 in Settings.](phone/benchmarks/fps.svg)

| Swipe on the phone.7 build | Mean FPS | P95 frame time | Intervals |
|---|---:|---:|---:|
| Start ↔ app list | 120.0 | 8.32 ms | 1,226 |
| Scrolling the app list | 120.3 | 8.31 ms | 1,230 |
| Scrolling Windows Settings | 119.8 | 8.32 ms | 1,225 |

These are actual presentation intervals from Android SurfaceFlinger during swipes at 1272 × 2596. The panel returned to 60 Hz at rest. Short windows can measure just above 120 FPS. The two earlier builds used a different sampling window. These tests cover the three scenes above, with no prediction for other phones, third-party apps or battery life.

Recompute the [published data](phone/benchmarks/intervals-ms.json) with `python scripts/phone_benchmarks.py` using Python 3.9+ and no phone. See the [measurements and limitations](docs/phone-plk110.md) for the method.

## Languages and download

[Download the signed ARM64 APK and checksum](https://github.com/abhhba/windroid-120hz/releases/latest). Shut Windows down before changing languages or updating. Install over an existing copy only if the signing identity matches.

WinDroid and the Device+ panel support English, Simplified Chinese, Japanese, Korean, French and German. On Android 13 or later choose the language in Android’s per-app language settings. Android 12 follows the system. Reopen Device+ after switching. Its launcher name follows Windows.

The Windows shell, built-in apps and keyboards depend on the image. In the tested pack (index ID starting with `ed7c0edb`), the kernel falls back to English. Speech resources do not provide a full display language. This APK includes neither Windows nor a Windows language pack installer.

## Build and use

1. Follow the [build guide](docs/build-120hz.md) for Linux, macOS or Windows. A regular source build needs no Windows files. It packages the open-source Device+ app and WLAN driver from the checked-in overlay. Windows system files and private signing keys are excluded.
2. Use the resulting APK on your own ARM64 phone. Running Windows requires a separate compatible image. The app uses the upstream `v0.7.6` image channel. Complete Windows setup yourself.
3. Open the gear → **System → Refresh rate**. Choose a rate, save your work and restart Windows. Android may lower its rate because of thermal or power limits. The app does not change the global refresh cap.

**Keep your signing key.** An existing installation requires the same identity to update. Uninstalling or clearing storage removes its private Windows drive. The original WinDroid app has a separate package and drive.

## Phone features

- **Display and touch.** The default 1272 × 2596 panel clears the 176 px top corners. A native 1272 × 2772 mode fills the screen and can hide content under the camera. Swipe inward from the left for Back or from the right for Start.
- **Power and pinning.** Watch the frames Windows sends on startup and shutdown. Restart from System. Android screen pinning is available under **Phone and connections** with manual unpinning.
- **Device+ in Windows.** Inspect network status, switch networks using Android's panel, and read motion and environmental sensors. On this phone profile Windows sensor access starts enabled and can be disabled. Hardware listeners pause when the app loses focus.
- **Location.** A foreground, one-time request can estimate true north. Device+ can show accuracy and age. Latitude and longitude are never displayed, saved or passed to Windows. Windows apps do not get a global GPS provider.

## Code and provenance

Follow the rate from [Settings](app/src/main/kotlin/run/w10m/app/SettingsActivity.kt) through [Android’s display request](app/src/main/kotlin/run/w10m/app/MainActivity.kt) and [Windows launch](app/src/main/kotlin/run/w10m/app/Windows.kt) to [PocketNT scanout](kernel/src/win32k/scanout.cpp). The [display test](kernel/tests/src/displayrate.c) compares the Windows mode and GDI's VREFRESH.

The [measured source snapshot](https://github.com/abhhba/windroid-120hz/commit/452244d97a9f3f9f4d19d91ead1d8742973ffdcb) builds on [WindySha/WinDroid 0.7.8](https://github.com/WindySha/WinDroid/tree/6d3cf469dfa3d4a08d39155e03884c5de5085da1). This repository retains upstream history and includes the [upstream Windows build fix](https://github.com/WindySha/WinDroid/commit/612036407dbafe4a50af412c813eb4bd60a4fb6e). The [iDroid panel](https://github.com/tiann/iDroid/tree/0aeaf78132070154a90404559d60b801a3abaa22/app/src/dev/idroid/panel) informed touch, sensor and connectivity design. OpenAI Codex assisted with implementation, testing and documentation.

[GPLv3](LICENSE) · [Third-party notices](THIRD-PARTY.md) · [Architecture](docs/architecture.md) · [Known issues](KNOWN-ISSUES.md) · [Contributing](CONTRIBUTING.md)
