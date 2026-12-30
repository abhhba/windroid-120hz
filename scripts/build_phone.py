"""Build WinDroid Mobile on Windows with a locally compiled PocketNT kernel.

Needs an Android 36 SDK, JDK 21, a Gradle 8.14.3 distribution (for its Kotlin compiler),
and the matching upstream APK in work/phone. Run build_phone_kernel.py first.
The default APK does not include a Windows image.
"""
import hashlib
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main"
OUT = ROOT / "work/phone"
BASE = OUT / "WinDroid-0.7.8.apk"
SHA = "3deba8c3f9c831a30df89dd2eedf662e156703306d8d1e34779e1c75120a3cce"
APP = "run.w10m.app.phone"
SDK = Path(os.environ["ANDROID_HOME"])
TOOLS = SDK / "build-tools/36.0.0"
ANDROID = SDK / "platforms/android-36/android.jar"
GRADLE = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
LIB = next(GRADLE.glob("wrapper/dists/gradle-8.14.3-bin/*/gradle-8.14.3/lib"))
STDLIB = LIB / "kotlin-stdlib-2.0.21.jar"


def run(*args):
    subprocess.run([str(a) for a in args], check=True)


def edit(path, old, new):
    s = path.read_text(encoding="utf-8")
    if old not in s:
        raise ValueError(f"Missing {old} in {path}")
    path.write_text(s.replace(old, new), encoding="utf-8")


def guest_overlay(base, apk):
    guest = OUT / "guest"
    items = json.loads((guest / "manifest.json").read_text("utf-8"))
    manifest = base.read("assets/overlay-manifest.tsv").rstrip(b"\n") + b"\n"
    for name, digest in sorted(items.items()):
        if name == "Windows/System32/pntwifi.dll":
            src = guest / "pntwifi.dll"
        elif name.startswith("Programs/W10M/W10M.Device/") and ".." not in name:
            src = guest / "packages" / name.removeprefix("Programs/W10M/")
        else:
            raise ValueError("Unknown guest file " + name)
        data = src.read_bytes()
        if hashlib.sha256(data).hexdigest() != digest or "assets/overlay/" + name in base.namelist():
            raise ValueError("Unexpected overlay content " + name)
        apk.writestr("assets/overlay/" + name, data)
        manifest += f"{name}\t{digest}\t{len(data)}\n".encode()
    apk.writestr("assets/overlay-manifest.tsv", manifest)
    apk.writestr("assets/overlay-manifest.sha256", hashlib.sha256(manifest).hexdigest())


def build(d, probe=False, local_image=False):
    package = APP + ".probe" if probe else APP
    os.environ["TMP"] = os.environ["TEMP"] = str(d)
    if hashlib.sha256(BASE.read_bytes()).hexdigest() != SHA:
        raise ValueError("Unexpected upstream APK")
    signer = TOOLS / "lib/apksigner.jar"
    run("java", "-jar", signer, "verify", BASE)
    res = d / "res"
    shutil.copytree(SRC / "res", res)
    shutil.copytree(SRC.parent / "phone/res", res, dirs_exist_ok=True)
    edit(res / "values/ic_launcher_background.xml", "#2B73B8", "#123663")
    edit(res / "xml/shortcuts.xml", 'targetPackage="run.w10m.app"', f'targetPackage="{package}"')
    edit(res / "values/strings.xml", ">WinDroid</string>", ">WinDroid Mobile</string>")
    manifest = d / "AndroidManifest.xml"
    shutil.copyfile(SRC / "AndroidManifest.xml", manifest)
    edit(manifest, "<manifest ", '<manifest package="run.w10m.app" ')
    edit(manifest, "${applicationId}", package)
    if probe:
        edit(manifest, "</manifest>", f'<instrumentation android:name="run.w10m.app.DisplayCheck" android:targetPackage="{package}" /></manifest>')
        edit(res / "values/strings.xml", ">WinDroid Mobile</string>", ">Display Check</string>")
    edit(manifest, '<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />', "")
    # Wi-Fi selection is delegated to Android. This variant never starts an AP scan.
    edit(manifest, '<uses-permission android:name="android.permission.CHANGE_WIFI_STATE" />', "")
    edit(manifest, "<application", '<application android:extractNativeLibs="true"')
    aapt = TOOLS / "aapt2.exe"
    run(aapt, "compile", "--dir", res, "-o", d / "compiled.zip")
    unsigned = d / "unsigned.apk"
    run(aapt, "link", "-I", ANDROID, "--manifest", manifest, "--rename-manifest-package", package,
        "--min-sdk-version", 31, "--target-sdk-version", 36, "--version-code", 20,
        "--version-name", "0.7.8-phone.7", "--java", d, "-o", unsigned, d / "compiled.zip")
    classes = d / "classes"
    classes.mkdir()
    run("javac", "--release", 11, "-d", classes, d / "run/w10m/app/R.java")
    cfg = d / "BuildConfig.kt"
    cfg.write_text("""package run.w10m.app
internal object BuildConfig {
    const val DEBUG = false
    const val VERSION_NAME = "0.7.8-phone.7"
    const val IMAGE_REPO = "WindySha/WinDroid"
    const val UPDATE_REPO = IMAGE_REPO
    const val IMAGE_TAG = "v0.7.6"
    const val IMAGE_ASSET = "windows.w10p"
}
""", encoding="utf-8")
    run("java", "-Xmx2g", "-cp", LIB / "*", "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
        "-no-stdlib", "-no-reflect", "-jvm-target", 11, "-classpath",
        os.pathsep.join(map(str, [ANDROID, STDLIB, classes])), "-d", classes, cfg, SRC / "kotlin",
        *([SRC.parent / "phoneTest"] if probe else []))
    run("jar", "cf", d / "app.jar", "-C", classes, ".")
    run("java", "-Xmx2g", "-cp", TOOLS / "lib/d8.jar", "com.android.tools.r8.D8", "--release",
        "--min-api", 31, "--lib", ANDROID, "--output", d, d / "app.jar", STDLIB)
    with zipfile.ZipFile(BASE) as base, zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as apk:
        for name in base.namelist():
            if name == "lib/arm64-v8a/libpocketnt.so":
                apk.write(OUT / "libpocketnt.so", name)
            elif name.startswith(("lib/arm64-v8a/", "assets/overlay/")):
                apk.writestr(name, base.read(name))
        if not probe:
            guest_overlay(base, apk)
        for dex in d.glob("classes*.dex"):
            apk.write(dex, dex.name)
        if local_image:
            # Private first install only. Replace with the small signed build after setup.
            pack = OUT / "windows.w10p"
            digest = hashlib.sha256()
            with pack.open("rb") as stream:
                for block in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(block)
            if digest.hexdigest() != "699642fe3120616318868dd790d2729b856e0faeaf6e6513431a5ec1a80624f9":
                raise ValueError("Wrong image for v0.7.6")
            apk.write(pack, "assets/windows.w10p", zipfile.ZIP_STORED)
    aligned = d / "aligned.apk"
    run(TOOLS / "zipalign.exe", "-f", 4, unsigned, aligned)
    key = Path.home() / ".android/debug.keystore"
    signed = d / ("private-install.apk" if local_image else "DisplayCheck.apk" if probe else "WinDroid-Mobile.apk")
    run("java", "-jar", signer, "sign", "--ks", key, "--ks-key-alias", "androiddebugkey",
        "--ks-pass", "pass:android", "--out", signed, aligned)
    run("java", "-jar", signer, "verify", "--print-certs", signed)
    signed.replace(OUT / signed.name)
    print(OUT / signed.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--probe", action="store_true", help="Build only the isolated display test app")
    mode.add_argument("--local-image", action="store_true", help="For this phone only, never distribute")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(dir=OUT) as folder:
        build(Path(folder), args.probe, args.local_image)
