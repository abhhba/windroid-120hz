"""Run DisplayCheck and the sensor round trips on a disposable Android SDK AVD.

Uses the probe package only. The emulator is identified by serial, QEMU and AVD
name before setting temporary display overrides or injecting a synthetic fix.
"""
import argparse
import json
from pathlib import Path
import re
import subprocess
import threading
import time

OUT = Path(__file__).resolve().parents[1] / "work/phone"
APP = "run.w10m.app.phone.probe"
CUTOUT = "com.android.internal.display.cutout.emulation."
CASES = [
    ("1080x2400", 420, "hole", True), ("1080x2400", 420, "hole", False),
    ("1080x2400", 420, "corner", True), ("1080x2400", 420, "double", True),
    ("1080x2400", 420, "tall", True), ("720x1600", 320, "hole", True),
    ("1080x1920", 420, None, True), ("1440x3200", 560, None, True),
    ("1440x1800", 420, None, True), ("1080x2860", 420, None, True),
]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5582")
    parser.add_argument("--avd", default="WinDroidUi35")
    parser.add_argument("--network-changes", action="store_true",
                        help="On disposable WinDroidUi35 only, cycle the emulator's cellular radio and restore it")
    parser.add_argument("--approximate", action="store_true",
                        help="On disposable WinDroidUi35 only, test coarse access with mock providers and no GPS")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        raise SystemExit("Tests only run on the Android emulator")

    def adb(*command):
        return subprocess.check_output(["adb", "-s", args.serial, *command], timeout=145,
                                       encoding="utf-8", errors="replace").strip()

    def shell(command):
        return adb("shell", command)

    if shell("getprop ro.kernel.qemu") != "1" or shell("getprop ro.boot.qemu.avd_name") != args.avd:
        raise SystemExit("Wrong AVD")
    if "Success" not in adb("install", "-r", str(OUT / "DisplayCheck.apk")):
        raise RuntimeError("Cannot install probe")
    shell(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")

    def current(name):
        match = re.search(r"Override \w+: ([0-9x]+)", shell("wm " + name))
        return match[1] if match else "reset"

    def cutouts():
        return [s[4:] for s in shell("cmd overlay list").splitlines() if s.startswith("[x] " + CUTOUT)]

    def configure(size, density, cut=None):
        shell(f"wm size {size}; wm density {density}")
        if cut:
            shell("cmd overlay enable-exclusive --category " + CUTOUT + cut)
        else:
            for overlay in cutouts():
                shell("cmd overlay disable " + overlay)
        time.sleep(1.5)

    report = []

    def check(size, profile, mode, cut=None, expect=None):
        result = shell(f"am instrument -w -e profile {profile} {mode} {APP}/run.w10m.app.DisplayCheck")
        ok = f"result=PASS {size} profile={profile} " in result and "INSTRUMENTATION_CODE: -1" in result
        if cut and "top=0," in result or expect and expect not in result:
            ok = False
        print(size, profile, mode, "passed" if ok else result[:550], flush=True)
        report.append(dict(size=size, profile=profile, mode=mode, cutout=cut, ok=ok, result=result))
        (OUT / "phone-tests.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    def permission(verb):
        levels = ("COARSE", "FINE") if verb == "grant" else ("FINE", "COARSE")
        for level in levels:
            shell(f"pm {verb} {APP} android.permission.ACCESS_{level}_LOCATION")

    stop = threading.Event()

    def mock_gps():
        while not stop.wait(0.8):
            # The emulator console receives a fixed, public SDK test location.
            adb("emu", "geo", "fix", "-122.084", "37.422", "15", "9", "0")

    def approximate(size):
        if args.avd != "WinDroidUi35":
            raise RuntimeError("Mock providers need the disposable WinDroidUi35 emulator")
        mode = shell("cmd appops get com.android.shell MOCK_LOCATION")
        if "MOCK_LOCATION: default" not in mode and "No operations" not in mode:
            raise RuntimeError("Expected the emulator's original mock location app-op")
        permission("revoke")
        shell(f"pm grant {APP} android.permission.ACCESS_COARSE_LOCATION")
        fine = shell(f"dumpsys package {APP} | grep 'ACCESS_FINE_LOCATION: granted='")
        if "granted=false" not in fine:
            raise RuntimeError("Unexpected precise access")
        prefix = "cmd location providers "
        registered = []

        def feed(name, done):
            while not done.wait(.7):
                shell(prefix + f"set-test-provider-location {name} --location 37.422,-122.084 --accuracy 650")

        try:
            shell("cmd appops set com.android.shell android:mock_location allow")
            for name in ("network", "fused"):
                shell(prefix + f"add-test-provider {name} --requiresNetwork --powerRequirement 1")
                registered.append(name)
                shell(prefix + f"set-test-provider-enabled {name} true")
            mode = "-e round true -e devices true"
            check(size, "device", mode + " -e noFix true", expect="devices=pass gps=timeout")
            # First keep the preferred provider silent, then supply a fused fix.
            for name in ("network", "fused"):
                done = threading.Event()
                thread = threading.Thread(target=feed, args=(name, done), daemon=True)
                thread.start()
                try:
                    check(size, "device", mode + " -e gps true -e approximate " + name, expect="devices=pass gps=mock")
                finally:
                    done.set()
                    thread.join()
        finally:
            try:
                for name in reversed(registered):
                    shell(prefix + "remove-test-provider " + name)
            finally:
                shell("cmd appops set com.android.shell android:mock_location default")
                permission("revoke")

    previous = (current("size"), current("density"), cutouts())
    try:
        for size, density, cut, fill in CASES:
            configure(size, density, cut)
            check(size, "device" if cut == "hole" else cut or "none",
                  "-e fill " + str(fill).lower(), cut, None if cut else "top=0,")
        size = "1272x2772"
        configure(size, 560)
        for mode in ["full", "native", "round"]:
            for shape in ["device", "none", "corner", "tall", "double"]:
                # Round mode keeps its aspect ratio when a taller notch or a second
                # cutout leaves less than the PLK110's normal 2596 pixels of height.
                round_view = {"tall": "9,212..1263,2772", "double": "30,176..1242,2650"}
                expected = round_view.get(shape, "0,176..1272,2772") if mode == "round" else "0,0..1272,2772"
                check(size, shape, f"-e {mode} true", expect="view=" + expected)
        permission("revoke")
        check(size, "device", "-e round true -e devices true", expect="devices=pass gps=disabled")
        permission("grant")
        thread = threading.Thread(target=mock_gps, daemon=True)
        thread.start()
        try:
            check(size, "device", "-e round true -e devices true -e gps true", expect="devices=pass gps=mock")
        finally:
            stop.set()
            thread.join()
        if args.approximate:
            approximate(size)
        if args.network_changes:
            if args.avd != "WinDroidUi35" or shell("settings get global mobile_data") != "1":
                raise RuntimeError("Radio test needs WinDroidUi35 with mobile data enabled")
            wifi = shell("settings get global wifi_on")
            try:
                check(size, "device", "-e round true -e networkChanges true", expect="network=cell-offline-cell")
            finally:
                shell("svc data enable")
                if wifi == "1":
                    shell("svc wifi enable")
    finally:
        permission("revoke")
        configure(*previous[:2])
        for overlay in previous[2]:
            shell("cmd overlay enable " + overlay)
    if not all(test["ok"] for test in report):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
