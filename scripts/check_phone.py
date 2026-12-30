#!/usr/bin/env python3
"""Check the public phone overlay and optionally a built, image-free APK."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import re
import xml.etree.ElementTree as ET
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "app/overlay"
LIBS = {"libpocketnt.so", "libpntgpu.so", "libw10mcamera.so", "libw10mpack.so",
        "libw10mscreen.so", "libw10msound.so"}
DEVICE = "Programs/W10M/W10M.Device/"
GUEST = {"Windows/System32/pntwifi.dll", DEVICE + "devicehub.exe",
         DEVICE + "AppxManifest.xml", DEVICE + "resources.pri"}
GUEST.update(DEVICE + "Assets/" + x + ".png" for x in ("Small", "Splash", "Store", "Tile", "Tile71"))


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def check_locales():
    res = ROOT / "app/src/main/res"
    locales = [el.attrib["{http://schemas.android.com/apk/res/android}name"]
               for el in ET.parse(res / "xml/locales_config.xml").getroot()]
    require(locales == ["en", "zh-CN", "ja", "ko", "fr", "de"], "Unexpected app locales")

    def messages(folder):
        result = {}
        for el in ET.parse(res / folder / "strings.xml").getroot():
            if el.get("translatable") == "false":
                continue
            key = el.attrib["name"]
            require(key not in result and el.text and el.text.strip(), f"{folder}: empty or duplicate {key}")
            result[key] = sorted(re.findall(r"%[0-9]+\$[sd]", el.text))
        return result

    baseline = messages("values")
    for locale in locales[1:]:
        folder = "values-" + locale.replace("-", "-r")
        require(messages(folder) == baseline, f"{folder}: missing messages or mismatched placeholders")
    print(f"Verified {len(baseline)} messages in {len(locales)} languages.")


def check_files():
    expected = json.loads((ROOT / "phone/overlay.json").read_text("utf-8"))
    require(set(expected) == GUEST, "Unexpected entries in phone/overlay.json")
    files = {p.relative_to(OVERLAY).as_posix(): p for p in OVERLAY.rglob("*")
             if p.is_file() and p.name != ".DS_Store"}
    require({k for k in files if k.startswith(DEVICE)} == GUEST - {"Windows/System32/pntwifi.dll"},
            "Unexpected file in the Device+ package")
    for name, digest in expected.items():
        require(name in files and sha(files[name].read_bytes()) == digest, "Wrong guest binary: " + name)
    print(f"Verified {len(expected)} phone files in {len(files)} overlay entries.")
    return files


def check_apk(apk, files):
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools/36.0.0"
    aapt = tools / ("aapt2.exe" if os.name == "nt" else "aapt2")
    info = subprocess.check_output([aapt, "dump", "badging", apk], encoding="utf-8")
    for token in ("package: name='run.w10m.app.phone'", "launchable-activity: name='run.w10m.app.MainActivity'",
                  "application-label:'WinDroid Mobile'", "native-code: 'arm64-v8a'"):
        require(token in info, "Expected " + token)
    for perm in ("ACCESS_BACKGROUND_LOCATION", "CHANGE_WIFI_STATE", "REQUEST_INSTALL_PACKAGES"):
        require("android.permission." + perm not in info, "Unexpected permission " + perm)
    subprocess.run(["java", "-jar", tools / "lib/apksigner.jar", "verify", apk], check=True)
    with ZipFile(apk) as z:
        names = set(z.namelist())
        require(len(names) == len(z.infolist()), "Duplicate APK entries")
        require(not any(n.lower().endswith((".w10p", ".winmd", ".cab", ".pdb", ".keystore", ".jks"))
                        for n in names), "The APK must not contain a system image, SDK inputs or keys")
        require(apk.stat().st_size < 32 * 1024 * 1024, "Unexpectedly large APK")
        libs = {n for n in names if n.startswith("lib/")}
        require(libs == {"lib/arm64-v8a/" + f for f in LIBS}, "Unexpected native library set")
        for n in libs:
            data = z.read(n)
            require(data[:6] == b"\x7fELF\x02\x01" and int.from_bytes(data[18:20], "little") == 183,
                    "Expected an ARM64 executable: " + n)
        manifest = z.read("assets/overlay-manifest.tsv")
        require(sha(manifest) == z.read("assets/overlay-manifest.sha256").decode().strip(), "Manifest hash mismatch")
        prefix = "assets/overlay/"
        require({n[len(prefix):] for n in names if n.startswith(prefix)} == files.keys(), "Overlay content mismatch")
        seen = set()
        for line in manifest.decode().splitlines():
            name, digest, size = line.split("\t")
            require(name in files and name not in seen, "Unexpected manifest entry " + name)
            data = z.read(prefix + name)
            require(len(data) == int(size) and sha(data) == digest and data == files[name].read_bytes(),
                    "Overlay entry differs: " + name)
            seen.add(name)
        require(seen == files.keys(), "Incomplete overlay manifest")
    print(f"{apk.name} verified. {len(libs)} ARM64 libraries, no Windows image.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", nargs="*", type=Path, help="Signed phone APKs to verify with Android SDK 36")
    args = parser.parse_args()
    check_locales()
    checked = check_files()
    for package in args.apk:
        check_apk(package, checked)
