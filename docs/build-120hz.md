# Build windroid-120hz

[简体中文](build-120hz.zh-CN.md) · [Phone guide](phone-plk110.md) · [Project](../README.md)

## Standard build

Install Git, JDK 21, Android command-line tools, Rust stable with rustup, CMake 3.20+, Ninja and Python 3.9+. Set `JAVA_HOME` and `ANDROID_HOME`. Use a short checkout path without spaces. Make sure `cmake`, `ninja` and `cargo` are on PATH. The Gradle wrapper is included. No external Windows image, private metadata, prior APK or release key is needed for this build.

### Linux or macOS

```bash
git clone https://github.com/abhhba/windroid-120hz.git
cd windroid-120hz
sdkmanager "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
rustup target add aarch64-linux-android
kernel/scripts/build.sh
(cd app && ./gradlew assembleRelease)
python3 scripts/check_phone.py app/build/outputs/apk/release/WinDroid-release.apk
```

### Windows with PowerShell and Git for Windows

Use a native Windows Rust toolchain and Git Bash for the kernel script. Adjust the SDK tools or Git installation path if necessary.

```powershell
git clone https://github.com/abhhba/windroid-120hz.git
Set-Location windroid-120hz
& "$env:ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager.bat" "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358"
$env:ANDROID_NDK_HOME = "$env:ANDROID_HOME/ndk/28.2.13676358"
$env:OUT = (Join-Path (Get-Location) 'work/build/kernel').Replace('\','/')
rustup target add aarch64-linux-android
& "$env:ProgramFiles/Git/bin/bash.exe" kernel/scripts/build.sh
if ($LASTEXITCODE) { throw "Kernel build failed" }
Push-Location app
try {
    ./gradlew.bat assembleRelease
    if ($LASTEXITCODE) { throw "APK build failed" }
} finally {
    Pop-Location
}
python scripts/check_phone.py app/build/outputs/apk/release/WinDroid-release.apk
```

### Output and updates

The APK is `app/build/outputs/apk/release/WinDroid-release.apk`. Its package is `run.w10m.app.phone` (version 0.7.8-phone.7, code 20). The regular release task uses your local Android debug identity and disables debugging in the app. A build on another computer will normally have a different signature. Shut Windows down before updating. Never uninstall or clear the app just to resolve a signature conflict. This erases the private Windows drive.

The [verifier](../scripts/check_phone.py) checks the package and permissions, six ARM64 components, signature and every overlay entry. The release workflow deliberately publishes no APK or update feed. It uses a temporary runner key. Windows setup is separate and requires a compatible image. See the upstream [image notes](windows-image.md). Every first-run choice belongs to the person using the phone.

## What the checkout includes

Gradle builds the Android frontend, PocketNT, its GPU helper and four Rust components. It packages 72 existing upstream overlay entries and [nine additional entries](../phone/overlay.json). Device+ is built from [phone/hub](../phone/hub) and the wireless adapter from [kernel/driver/wifi](../kernel/driver/wifi). Both use the upstream overlay layout. The compiled helpers are project code. The system image, Windows SDK files, import libraries, registry hives, PDB files and signing keys stay outside Git.

To independently reproduce the nine additional files on Windows, use NDK r28c, Python 3.9+ and `ROOT` pointing at the C-drive directory of a matching, offline v0.7.6 reference tree. Public exports and WinRT metadata under `Windows/System32` are used locally. Do not run another Windows session on that tree.

```powershell
python scripts/build_phone_guest.py
python scripts/check_phone.py
```

The first command compares the rebuild to the pinned digests. The second checks the tracked files. When intentionally changing guest code, `python scripts/build_phone_guest.py --stage` regenerates only the nine allowlisted overlay entries and their manifest. Inspect and test the result. Never commit a reference tree or a private drive.

## Measurements and testing

- Run `python scripts/phone_benchmarks.py` for offline statistics. The JSON contains arrays of presentation intervals in milliseconds, one array per swipe, without input coordinates or absolute timestamps. Each result uses 1,000 divided by the mean interval. P95 uses inclusive quantiles.
- Run `python -X utf8 scripts/check_tree.py` to check tracked files. See [the phone guide](phone-plk110.md) for the separate historical build, emulator probe and ARM64 tests.
- The hardware measurements refer to the [phone.7 snapshot](https://github.com/abhhba/windroid-120hz/commit/452244d97a9f3f9f4d19d91ead1d8742973ffdcb). The standard Gradle build supports a fresh checkout. Compiler, packaging and signing differences can change its APK hash.
