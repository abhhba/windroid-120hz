"""Build the PLK110 companion package and the existing WLAN service without modifying the base image.

Set ROOT to the C: directory of a locally unpacked matching image (or put the required
DLLs and WinMetadata/Windows.WinMD in work/phone/ref/Windows/System32). Never package
the import sources. This script uses the same build helpers and tool flags as apps/build.py.
"""
import hashlib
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


def main():
    tools = install("ANDROID_NDK_HOME", "android-ndk-r28c", "ndk/28.2.13676358") / "toolchains/llvm/prebuilt/windows-x86_64/bin"
    build.LLVM = str(tools) + os.sep
    build.SYSTEM32 = str(Path(os.environ.get("ROOT", OUT / "ref")) / "Windows/System32")
    work = OUT / "guest"
    build.OUT = str(work)
    build.HERE = str(ROOT / "phone")
    os.environ["TMP"] = os.environ["TEMP"] = str(OUT)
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
    files = {"Windows/System32/pntwifi.dll": wifi}
    for path in sorted((work / "packages/W10M.Device").rglob("*")):
        if path.is_file():
            files["Programs/W10M/" + path.relative_to(work / "packages").as_posix()] = path
    checksums = {k: hashlib.sha256(v.read_bytes()).hexdigest() for k, v in files.items()}
    (work / "manifest.json").write_text(json.dumps(checksums, indent=2), encoding="utf-8")
    print(checksums["Windows/System32/pntwifi.dll"], wifi.name)


if __name__ == "__main__":
    main()
