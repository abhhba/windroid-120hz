"""Build the PLK110 companion package and the existing WLAN service without modifying the base image.

Set ROOT to the C: directory of a locally unpacked matching image (or put the required
DLLs and WinMetadata/Windows.WinMD in work/phone/ref/Windows/System32). Never package
the import sources. This script uses the same build helpers and tool flags as apps/build.py.
"""
import argparse
import hashlib
import tempfile
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

from build_phone_kernel import ROOT, OUT, install

sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "apps"))
import build


def compile_guest(work):
    tools = install("ANDROID_NDK_HOME", "android-ndk-r28c", "ndk/28.2.13676358") / "toolchains/llvm/prebuilt/windows-x86_64/bin"
    build.LLVM = str(tools) + os.sep
    build.SYSTEM32 = str(Path(os.environ.get("ROOT", OUT / "ref")) / "Windows/System32")
    build.OUT = str(work)
    build.LANGUAGES = ("en-US", "zh-CN", "ja-JP", "ko-KR", "fr-FR", "de-DE")
    build.HERE = str(Path(build.W) / "phone")
    os.environ["TMP"] = os.environ["TEMP"] = str(work)
    # LLD selects its COFF frontend by the executable's name.
    lld = work / "lld-link.exe"
    work.mkdir(parents=True, exist_ok=True)
    shutil.copy2(tools / "ld.lld.exe", lld)
    build.LLD = str(lld)
    # Recreate the import libraries with this image's public exports.
    for lib in (work / "lib").glob("*.lib"):
        lib.unlink()
    dlls = ["kernelbase", "sechost", "wlanapi"]
    imports = [build.library(d + ".dll") for d in dlls]
    wifi = work / "pntwifi.dll"
    subprocess.run([tools / "clang.exe", "--target=aarch64-pc-windows-msvc", "-O2", "-ffreestanding",
                    "-fno-builtin", "-fshort-wchar", "-fms-extensions", "-Wall", "-c", "-o",
                    work / "wifi.obj", ROOT / "kernel/driver/wifi/main.c"], check=True)
    subprocess.run([lld, "/nologo", "/machine:arm64", "/dll", "/entry:DllMain", "/nodefaultlib",
                    "/opt:ref", "/Brepro", f"/out:{wifi}", work / "wifi.obj", *imports], check=True)
    md = build.winmd.WinMD(os.path.join(build.SYSTEM32, "WinMetadata/Windows.WinMD"))
    _, result = build.build("hub", md)
    print(result)
    if ": program " not in result:
        raise SystemExit(1)
    # Only the outputs of the two open source targets are distributable.
    # An import library or a file from the reference image must not enter the APK.
    assets = ["Assets/" + name + ".png" for name in ("Small", "Splash", "Store", "Tile", "Tile71")]
    files = {"Windows/System32/pntwifi.dll": wifi}
    for name in ["AppxManifest.xml", "devicehub.exe", "resources.pri", *assets]:
        files["Programs/W10M/W10M.Device/" + name] = work / "packages/W10M.Device" / name
    return files


def write_manifest(path, entries):
    path.write_bytes((json.dumps(entries, indent=2, sort_keys=True) + "\n").encode("utf-8"))


def generate(work, stage):
    files = compile_guest(work)
    checksums = {name: hashlib.sha256(path.read_bytes()).hexdigest() for name, path in files.items()}
    if stage:
        for name, path in files.items():
            dest = ROOT / "app/overlay" / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(path.read_bytes())
        write_manifest(ROOT / "phone/overlay.json", checksums)
        print("Staged Device+ and pntwifi for review in app/overlay")
    else:
        write_manifest(work / "manifest.json", checksums)
        official = json.loads((ROOT / "phone/overlay.json").read_text(encoding="utf-8"))
        if official != checksums:
            raise SystemExit("Guest rebuild differs from phone/overlay.json. Inspect the build before staging it.")
        print("All 9 guest files match phone/overlay.json")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stage", action="store_true", help="Regenerate the tracked overlay after changing guest sources")
    args = parser.parse_args()
    if args.stage:
        # Staging always starts from fresh object files and a clean package folder.
        with tempfile.TemporaryDirectory(prefix="windroid-guest-") as tmp:
            # CodeView records relative paths. Use the same relative layout as a
            # normal rebuild, even if TEMP is outside the repository.
            src = Path(tmp)
            for subdir in ("apps/common", "phone/hub"):
                shutil.copytree(ROOT / subdir, src / subdir, ignore=shutil.ignore_patterns("__pycache__"))
            (src / "kernel/tools").mkdir(parents=True)
            shutil.copyfile(ROOT / "kernel/tools/pe.py", src / "kernel/tools/pe.py")
            build.W = str(src)
            build.COMMON = str(src / "apps/common")
            generate(src / "work/phone/guest", True)
    else:
        generate(OUT / "guest", False)


if __name__ == "__main__":
    main()
