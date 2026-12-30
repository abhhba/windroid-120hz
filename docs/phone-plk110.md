# WinDroid Mobile on PLK110

[Build from a fresh checkout](build-120hz.md) · [Project home](../README.md)

> These are field notes for the original phone build. The current Gradle build needs neither a Windows reference drive nor a previous APK.

**OnePlus 15 (PLK110) · 0.7.8-phone.7 · Image v0.7.6**

This local build targets a PLK110 running Android 16 and ColorOS at 1272 × 2772 and 560 dpi with three-button navigation. Windows 10 Mobile runs inside WinDroid. Android remains the host. No root access or firmware change is required. The package name is `run.w10m.app.phone`.

## Getting started

1. Tap the gear in the black strip above Windows. **System** contains the display, gesture, refresh rate and Windows power controls. **Phone and connections** contains pinning, network and sensor controls. The Android launcher shortcut also opens **Settings**.
2. Swipe left on Start and open **Device+** in the Windows app list. The top of the page shows the Windows mode, Android display rate and phone battery.
3. Swipe inward from the left edge for Back and from the right edge for Start. Pull down from the top for Action Center and swipe up from the bottom to dismiss it. Android may briefly reveal its system bars. Optional feedback for the two side gestures is off by default and respects Android's haptic preference.
4. Save open work before choosing **System → Restart / Turn off**. Windows draws the startup logo and Goodbye screen. The gear stays out of the way during normal startup. Android still shows download, unpacking and error messages.

### Stay in WinDroid

Select **Gear → Phone and connections → Pin WinDroid** and confirm in ColorOS. To leave, choose **Unpin WinDroid** on the same page or hold **Back and Recents** together on this phone's Android navigation bar. Android may ask you to unlock the phone. Unpin before opening the network panel. This uses ordinary screen pinning, leaves the default launcher unchanged and requires no device administrator privileges.

### Network

- Windows follows the default Android route. Device+ can show Wi-Fi, mobile data, Ethernet, VPN, metering, private DNS, sign-in and blocked status. The Wi-Fi profile in Windows is always named `Wi-Fi`. Android handles connections, passwords and switching. This build does not initiate hotspot scans or share access point names and addresses with Windows.
- **Wi-Fi** opens the Android network panel. **Test HTTPS** makes a single WinHTTP `HEAD https://www.microsoft.com/favicon.ico` request inside Windows with normal certificate validation. The status describes that request only. It clears on network change, when leaving the page, or after about 30 seconds.
- If a Windows app has trouble with the wireless adapter, disable **Windows Wi-Fi adapter** under **Phone and connections** and restart Windows to use virtual Ethernet. Phone Wi-Fi stays on.

### Motion and location

| Device+ action | Behaviour |
| --- | --- |
| **Live data** | Shows magnetic heading, tilt and current phone measurements. **Stop** ends the live view. |
| **Read Windows** | Stops the live view and takes a snapshot through Windows sensor APIs. Results last about 30 seconds. Windows reports acceleration in g and angular velocity in degrees per second. The live view uses m/s² and rad/s. |
| **Locate once** | Requests one foreground fix only on a tap. You can decline, grant once or choose approximate location where Android offers it. It tries the fused provider first, then network location if needed. Direct GPS is considered only with precise permission. All sources share one 20-second deadline. |
| **Cancel** and **Clear fix** | Cancel a pending request or discard the result. Losing foreground focus clears it too. A fix is valid for at most 30 seconds from sampling. |

A single fix supplies accuracy, age and speed when available. The phone estimates true north locally. WinDroid rounds latitude and longitude to whole degrees before using Android's magnetic field model and rounds the correction to a whole degree. The live dial temporarily says **True north · estimate**. Clearing the fix restores magnetic heading. WinDroid does not pass coordinates to Windows, log, save or display them. There is no system-wide GPS provider for Windows maps or other apps.

**Windows sensor access** is independent of location permission. Turning it off stops sharing motion and environment data immediately. Restart Windows to re-enable it. WinDroid releases hardware listeners and clears readings on loss of foreground focus. Windows itself may use the accelerometer for orientation in the foreground. Previously read data can remain in a Windows app's own cache. The system compass uses magnetic north with no location input. Magnetic interference and calibration affect accuracy.

### Display and performance

- **Clear top corners** is the default on this device. Windows draws 1272 × 2596 pixels at native scale, flush with the sides and bottom. The top 176 pixels accommodate the corners, camera and gear.
- **Native full screen** uses all 1272 × 2772 pixels without stretching. The camera and corners obscure part of the image. **Keep original proportions** scales the stock 1440 × 2560 mode uniformly. Only the two **Stretch** options use independent vertical and horizontal scaling.
- **System → Refresh rate** offers 60, 90 and 120 Hz. This phone defaults to 120 Hz. Choose 60 or 90 Hz to reduce power use. Save work and restart Windows after selecting a native panel, changing the refresh rate or switching the GPU or Wi-Fi adapter. Initial setup runs at the stock size and 60 Hz.
- With GPU rendering enabled for Start, System normally reports Adreno (TM) 840. WARP indicates CPU rendering. The setting covers Start and its app list. ColorOS can reduce refresh rates for power, temperature or application policy. The system limit is unchanged.

## Results and limits

The measurements below use actual presentation timestamps from SurfaceFlinger on this PLK110 at 1272 × 2596 guest resolution. FPS is the mean rate during the active part of a swipe. The last three columns apply to 0.7.8-phone.7.

| Scene | Earlier CPU / 60 Hz | Earlier GPU / 60 Hz | Final GPU / 120 Hz | Final P95 interval | Final intervals |
| --- | ---: | ---: | ---: | ---: | ---: |
| Start tiles to app list and back | 38.5 | 60.2 | 120.0 | 8.32 ms | 1,226 |
| Scrolling the app list | 51.6 | 60.2 | 120.3 | 8.31 ms | 1,230 |
| Scrolling Windows Settings | 60.2 | 60.0 | 119.8 | 8.32 ms | 1,225 |

The earlier runs used three pairs of swipes per scene and sampled 1,000 to 200 ms before the last frame. The final runs used eight pairs per scene with each swipe lasting 1,030 ms. They sampled 850 to 200 ms before the final frame to fit the timestamp ring buffer. The longest of the 3,681 intervals was 16.63 ms. A short measurement can report 120.3 FPS for a 120 Hz mode. Six more pairs after dismissing the pinning prompt averaged 120.3 FPS. Six pairs after restarting Windows yielded 920 intervals, 120.0 FPS and 8.31 ms at P95. Live compositor reports showed 60 Hz at rest, 120 Hz in both swipe directions and 60 Hz again after pausing. Device+ may therefore show Android at 60 Hz even with 120 Hz selected. These checks do not cover every app, cold start frame rates, sustained thermals or battery life.

The display reported 60, 90, 120, 144 and 165 Hz modes. The user peak votes in DisplayModeDirector and the app request range in SurfaceFlinger both topped out at 120 Hz during this test. The build therefore offers 60, 90 and 120 Hz and leaves the phone's global policy unchanged.

Two further Start checks used the same guest session.

- During 60 seconds without input, all seven compositor readings at ten-second intervals were 60 Hz. Deltas of user and system clock ticks for all 24 processes of this application UID averaged 4.97% of one logical CPU. This does not establish battery life.
- Eight consecutive groups of five round trips took 121.3 seconds including sampling. The 80 swipes yielded 6,137 intervals at 120.0 FPS overall, 120.0 in the first half and 120.1 in the second. P95 frame time was 8.32 ms and the longest interval was 16.64 ms. Thermal status was 0 before the run and after every group. Battery temperature while charging ranged from 30.4 to 31.2 °C. Chip temperature was not measured.

- **On the phone** we verified normal shutdown, installation over an earlier build with the same signing key, guest restart, gear and edge gestures, a round trip through the network panel, and HTTPS 200 over Wi-Fi with a VPN. Windows saw an anonymized Wi-Fi adapter. The guest process survived the trip to the network panel. Device+ and Android both showed 50% and charging. The guest was set to UTC−08:00 manually. Enabling automatic time zone and a 24-hour clock in Windows Settings matched the phone at UTC+08:00 and survived a restart. Android clock settings were unchanged.
- **Sensors on this device** include acceleration, angular velocity, magnetic field, rotation vector, light, proximity, linear acceleration and gravity. Windows returned those eight plus inclinometer, compass and simple orientation, 11 readings in all. In consecutive checks both the live dial and Windows reported 254° W. PLK110 exposed no barometer. The sensor switch was also tested on the phone with an earlier build. Haptic strength and other individual sensor apps were outside these tests.
- **Screen pinning** reached the ColorOS confirmation on the phone. We dismissed the prompt and left it unpinned. Both approximate and precise location remain ungranted. We did not test a real fix or satellite accuracy. An Android 15 emulator verified the full pinning sequence, staying in the app on Home, blocking the external network panel and unpinning in the app.
- **All 31 emulator checks passed**, including 25 geometry and input cases, denied location, mock precise fixes, timeouts, approximate fixes from the fused and network providers, and a cellular disconnect and reconnect. The tests cover cancellation, clearing, expiry and losing focus. Three Windows programs ran from a separate temporary test drive on the phone. They checked GDI and display modes at 60/90/120 Hz, fallback on invalid rates, independent reader thresholds, overlapped reads, cancellation and revocation. The phone's mobile data and VPN settings were unchanged.

The 4,974,605-byte APK has SHA-256 `8a67957115d3b8ea224ce8dc0e84d3817e3b415bee10ca873712736c59440a8d`. The APK installed on the phone matched the delivered copy byte for byte.

## Implementation and evidence

- Based on [WinDroid 0.7.8 at 6d3cf46](https://github.com/WindySha/WinDroid/tree/6d3cf469dfa3d4a08d39155e03884c5de5085da1). The [iDroid Android panel](https://github.com/tiann/iDroid/tree/0aeaf78132070154a90404559d60b801a3abaa22/app/src/dev/idroid/panel) and its MotionLink, MotionAxes, LocationLink, WifiScanGate and NetworkLink informed the session sizing, edge input, multi-touch cancellation, subscription lifetimes, units and network privacy. The implementation uses WinDroid's Kotlin frontend, PocketNT and Windows app APIs.
- **Display measurements.** Android reported a radius of 176 pixels at each top corner. The camera region ended at pixel 141. SurfaceFlinger showed source (0,0)–(1272,2596) and destination (0,176)–(1272,2772). In an earlier comparison, Groove Music's circular icon measured 129 × 158 under stretch and 128 × 128 at native scale.
- **Graphics compatibility.** At 1272 × 2772 the window manager requested `ShellChromeAssets480x800.DLL`. Following [graphics note 13.12](https://github.com/WindySha/WinDroid/blob/6d3cf469dfa3d4a08d39155e03884c5de5085da1/docs/research/07-graphics.md), `Windows.preparePanel` supplies byte-identical copies of the 1440 × 2560 resources under the 480 × 800 lookup names in the private drive, verifying each by SHA-256 and keeping the originals intact. The phone checked 80 resources on startup. A preparation failure or recurrence of the corresponding UIX error falls back to the original proportions.
- **Refresh rate.** The default GPU memory probe reported `no such memory` on this phone. It passed with `POCKETNT_GPU_MEMORY=copy`. The build applies this only to the target model and package with the GPU enabled. While focused, the app requests a display mode at the same resolution through [Android's frame rate APIs](https://developer.android.com/media/optimize/performance/frame-rate). It releases the request on focus loss. PocketNT uses the session rate for display mode reporting, GDI, the graphics kernel and scanout.
- **Connectivity.** Callbacks for Android's default network drive transport, availability and restrictions. Windows activates its existing WLAN service and the appropriate virtual adapters per session. Route changes invalidate a previous connectivity result. This supplies data connectivity. It does not simulate a cellular modem, voice calls or SMS.
- **Sensors.** Implementation references include the [converged sensor driver model](https://learn.microsoft.com/en-us/windows-hardware/drivers/sensors/overview-of-converged-sensor-driver-model), public WDK fields, [orientation data fields](https://learn.microsoft.com/en-us/windows-hardware/drivers/sensors/device-orientation-sensor-data-fields) and [Android sensor types](https://source.android.com/docs/core/interaction/sensors/sensor-types). Enumeration and I/O observed on this Mobile build established that sensors open by sensor type GUID. Orientation needs an asynchronous completion before start. Reads complete through overlapped I/O. Public Windows serialization helpers and synthetic values were used to verify the collection encoding. Each open handle has its own reporting interval and thresholds. An active sensor runs at the fastest requested interval, bounded to 20–10,000 ms. The driver drops stale continuous readings and non-finite values.
- **Heading and privacy.** Android rotation vectors become WXYZ quaternions. On this Mobile edition the Compass API failed to return a magnetic reading without the declination field. The system sensor supplies zero declination following the [documented HeadingTrueNorth fallback](https://learn.microsoft.com/en-us/uwp/api/windows.devices.sensors.compassreading.headingtruenorth). Other Windows apps may therefore show magnetic heading as true north. Only the Device+ dial receives a temporary correction computed with [GeomagneticField](https://developer.android.com/reference/android/hardware/GeomagneticField) during a valid fix. The foreground request uses [getCurrentLocation](https://developer.android.com/reference/android/location/LocationManager) without a background location subscription. The private `DevicePlus.live` file serves as a communication endpoint. The snapshot resides in memory and clears after about 2.5 seconds without a renewal. No coordinate field exists in the Android–PocketNT protocol.

## Updates and the original phone build

**Keep the installed app and its data.** Uninstalling or clearing storage erases the private Windows drive. Shut down Windows normally, wait for it to finish and install an APK with the same package name and signing identity over the existing build. Upstream releases use a different package and signature. This build disables upstream APK self-updates while retaining independent image updates. The APK contains no full Windows image. With little storage left on the device, avoid redundant installs and extractions.

The build used Windows, Python 3.9.5, JDK 21, Android SDK 36, Build Tools 36.0.0, NDK r28c, CMake 3.31, Ninja and Kotlin 2.0.21 from the Gradle 8.14.3 wrapper cache. Set `ANDROID_HOME` and, where needed, `ANDROID_NDK_HOME`, `ANDROID_CMAKE_HOME` and `GRADLE_USER_HOME`. Keep the local Android debug keystore private and available for updates. The main APK is compiled in release mode, non-debuggable and signed with the local debug certificate.

1. Apply the local patch to the linked upstream commit or use the current working tree. Put the [upstream APK](https://github.com/WindySha/WinDroid/releases/tag/v0.7.8) at `work/phone/WinDroid-0.7.8.apk`. The build checks its signature and SHA-256 `3deba8c3f9c831a30df89dd2eedf662e156703306d8d1e34779e1c75120a3cce`.
2. Set `ROOT` to the C drive directory of a locally unpacked matching reference image, or use `work/phone/ref`. Supply DLLs and `WinMetadata/Windows.WinMD` under `Windows/System32`. Tools generate import libraries from public exports and metadata. The tests also need matching runtime and NLS files. Use an idle reference copy. Allow only one Windows session per drive.
3. Run the commands below from the repository root. They produce `work/phone/WinDroid-Mobile.apk` and a separate `DisplayCheck.apk`. Of the six ARM64 libraries in the main APK, `libpocketnt.so` is rebuilt and the other five match upstream byte for byte. The overlay manifest covers the 72 original entries plus nine entries for the locally built Device+ app and the existing pntwifi driver. Each entry is checked against its digest.

```powershell
python scripts/build_phone_kernel.py
python scripts/build_phone_guest.py
python scripts/build_phone.py
python scripts/build_phone.py --probe
python -X utf8 scripts/check_tree.py
```

### Repeating the checks

- Run `python scripts/test_phone.py --serial emulator-5582 --network-changes --approximate` only on a disposable Android 15 SDK emulator named `WinDroidUi35`. The test package ends in `.probe`. It temporarily changes size, density, cutouts, data connectivity, mock location and test permissions on the emulator. It restores the relevant settings and revokes location at the end. The fixed simulated location is a public Android SDK example unrelated to the phone.
- On this phone, run `python scripts/test_phone_kernel.py --serial <USB_SERIAL>`. It uses selected runtime and NLS files from the local reference copy to run displayrate, motionsensor and motionread in a separate temporary directory. It uses synthetic sensor input and removes the directory after testing. It does not require installing a test app.
- Open the corresponding Windows view on the phone before running `python scripts/measure_phone.py --serial <USB_SERIAL> --scene start --pairs 8 --output work/phone/start.json`. The scenes `start`, `list` and `settings` correspond to Start tiles, the top of the app list and the Windows Settings landing page. This script checks the model, resolution, foreground activity and Windows process. It sends swipes to the current view. Run it only in the intended scene.

OpenAI Codex assisted with implementation and testing. These field measurements apply only to the builds and tests identified here. The project is licensed under [GPLv3](https://github.com/WindySha/WinDroid/blob/6d3cf469dfa3d4a08d39155e03884c5de5085da1/LICENSE). Third-party components retain their own licences.
