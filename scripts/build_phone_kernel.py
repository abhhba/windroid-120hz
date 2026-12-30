"""Cross-compile the ARM64 kernel on Windows. Uses the SDK NDK or a local installation."""
import os
from pathlib import Path
import subprocess
import hashlib

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "work/phone"
SDK = Path(os.environ["ANDROID_HOME"])


def install(variable, local, sdk):
    path = Path(os.environ.get(variable, OUT / local if (OUT / local).exists() else SDK / sdk))
    return path.resolve(strict=True)


def build():
    OUT.mkdir(parents=True, exist_ok=True)
    ndk = install("ANDROID_NDK_HOME", "android-ndk-r28c", "ndk/28.2.13676358")
    tools = install("ANDROID_CMAKE_HOME", "cmake", "cmake/3.31.0") / "bin"
    build_dir = OUT / "kbuild"
    os.environ["TMP"] = os.environ["TEMP"] = str(OUT)
    cmake = tools / "cmake.exe"
    subprocess.run([cmake, "-S", ROOT / "kernel", "-B", build_dir, "-G", "Ninja",
                    f"-DCMAKE_MAKE_PROGRAM={tools.as_posix()}/ninja.exe",
                    f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake",
                    "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-31",
                    "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_CXX_FLAGS_RELEASE=-O3 -DNDEBUG"], check=True)
    subprocess.run([cmake, "--build", build_dir, "--target", "pocketnt", "-j",
                    str(min(10, os.cpu_count() or 1))], check=True)
    dest = OUT / "libpocketnt.so"
    subprocess.run([ndk / "toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe",
                    "-o", dest, build_dir / "pocketnt"], check=True)
    print(hashlib.sha256(dest.read_bytes()).hexdigest(), dest)


if __name__ == "__main__":
    build()
