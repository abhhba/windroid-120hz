"""Run PocketNT's small ARM64 tests in a private, temporary directory on PLK110.

Requires a local, unmodified v0.7.6 reference tree and build_phone_guest.py's
import libraries. Only the named runtime files and tests enter the temporary
drive. No user hives, installed app data, location or Android settings are read.
"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shlex
import shutil
import struct
import subprocess
import tempfile
import zipfile

from build_phone_kernel import ROOT, OUT, install

RUNTIME = ("apisetschema.dll", "C_1252.NLS", "C_437.NLS", "l_intl.nls", "locale.nls", "KernelBase.dll",
           "MinUser.dll", "ntdll.dll", "gdi32.dll", "gdi32min.dll", "win32u.dll", "msvcrt.dll")
TESTS = ("displayrate", "motionsensor", "motionread")


# Timings are supplied by the test itself. Android uses SI units and [w, x, y, z]
# for the quaternion after getQuaternionFromVector. No physical sensors are used.
def bits(value):
    return struct.unpack("<i", struct.pack("<f", value))[0]


def fixture():
    absent = (0, 0, -1)
    sensors = [(bits(20), bits(.002), 10000), absent, absent, (bits(1), bits(.001), 10000)] + [absent]*5
    inventory = "M have " + " ".join(str(v) for s in sensors for v in s)

    def sample(i, values, age=0):
        return f"M {i} {age} 3 " + " ".join(str(bits(v)) for v in values)

    up = sample(0, [0, 0, 9.80665, 0])
    steps = {
        "stale": [sample(0, [0, 0, 1, 0], 1000001), sample(0, [0, 0, float("nan"), 0])],
        "faceup": [up],
        "resume": ["M clear", up],
        "identity": [sample(3, [1, 0, 0, 0])],
        "reverse": [sample(3, [-1, 0, 0, 0])],
        "turn": [sample(3, [2**-.5, 0, 0, 2**-.5])],
        "off": ["M off"],
    }
    cases = "\n".join(f'    "fixture {name}") printf "%s\\n" {shlex.join(rows)} >> input ;;'
                      for name, rows in steps.items())
    return inventory, cases


def prepare(folder):
    system = Path(os.environ.get("ROOT", OUT / "ref")) / "Windows/System32"
    tools = install("ANDROID_NDK_HOME", "android-ndk-r28c", "ndk/28.2.13676358")
    compiler = tools / "toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe"
    guest = OUT / "guest"
    imports = [guest / "lib" / (d + ".lib") for d in ("kernelbase.dll", "MinUser.dll", "gdi32.dll")]
    bundle = folder / "unit"
    files = bundle / "c/Windows/System32"
    files.mkdir(parents=True)
    for name in RUNTIME:
        shutil.copyfile(system / name, files / name)
    with zipfile.ZipFile(OUT / "WinDroid-Mobile.apk") as apk:
        kernel = apk.read("lib/arm64-v8a/libpocketnt.so")
    if kernel != (OUT / "libpocketnt.so").read_bytes():
        raise ValueError("Kernel and APK disagree. Build the app first.")
    (bundle / "unitcheck").write_bytes(kernel)
    for name in TESTS:
        obj = folder / (name + ".obj")
        subprocess.run([compiler, "--target=aarch64-pc-windows-msvc", "-O2", "-ffreestanding", "-fno-builtin",
                        "-fshort-wchar", "-fms-extensions", "-Wall", "-Werror", "-c", "-o", obj,
                        ROOT / "kernel/tests/src" / (name + ".c")], check=True)
        subprocess.run([guest / "lld-link.exe", "/nologo", "/machine:arm64", "/entry:start",
                        "/subsystem:console", "/nodefaultlib", "/opt:ref", "/Brepro",
                        f"/out:{bundle / 'c' / (name + '.exe')}", obj, *imports], check=True)
    return bundle, hashlib.sha256(kernel).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="ADB serial of the attached PLK110")
    args = parser.parse_args()

    def adb(*command):
        return subprocess.check_output(["adb", "-s", args.serial, *command], encoding="utf-8",
                                       errors="replace", timeout=60).strip()

    if adb("shell", "getprop ro.product.model") != "PLK110":
        raise SystemExit("Only for the PLK110")
    with tempfile.TemporaryDirectory(dir=OUT) as folder:
        bundle, digest = prepare(Path(folder))
        remote = adb("shell", "umask 077; mktemp -d /data/local/tmp/wd-verify.XXXXXXXX")
        if not re.fullmatch(r"/data/local/tmp/wd-verify\.[a-zA-Z0-9]{8}", remote):
            raise RuntimeError("Unexpected temporary directory")
        guard = f'cd {remote} && test "$(pwd -P)" = "{remote}" || exit 9; '
        try:
            adb("push", str(bundle) + "/.", remote + "/")
            if adb("shell", guard + "chmod 700 unitcheck && sha256sum unitcheck").split()[0] != digest:
                raise RuntimeError("Unexpected test kernel")
            print("Kernel", digest)
            invocation = "timeout 15 ./unitcheck --root c --no-console --acp 1252 --log unit.log "
            for hz in (60, 90, 120, 165, 0, None):
                wanted = hz if hz in (90, 120) else 60
                size = "1272x2596" if hz is not None else "1272x2772"
                rate = f"POCKETNT_REFRESH_HZ={hz} " if hz is not None else ""
                result = adb("shell", guard + f"POCKETNT_SCREEN_SIZE={size} " + rate + invocation + "c/displayrate.exe")
                if result != f"display {size}, mode {wanted} Hz, VREFRESH {wanted} Hz":
                    raise RuntimeError(f"Unexpected display for {hz}: {result}")
                print(hz, result)
            inventory, cases = fixture()
            setup = f'printf "%s\\n" "{inventory}" > input; export POCKETNT_INPUT="$PWD/input"; '
            result = adb("shell", guard + setup + invocation + "c/motionsensor.exe")
            if result != "motion sensor ok":
                raise RuntimeError(result)
            print(result)
            # Coordinate the synthetic samples with the guest through the display
            # host's existing test input. Never execute text received from the guest.
            read = f"""
( {invocation}c/motionread.exe; echo $? > result ) |
while IFS= read -r line; do
    case "$line" in
{cases}
    *) printf "%s\\n" "$line" ;;
    esac
done
test "$(cat result)" = 0
"""
            result = adb("shell", guard + setup + read)
            if result != "motion I/O ok":
                raise RuntimeError(result)
            print(result)
        finally:
            # mktemp created this directory exclusively for this run.
            adb("shell", guard + "find . -depth -mindepth 1 -delete && cd .. && rmdir " + remote)
            if adb("shell", f"test ! -e {remote} && echo removed") != "removed":
                raise RuntimeError("Test directory still present")


if __name__ == "__main__":
    main()
