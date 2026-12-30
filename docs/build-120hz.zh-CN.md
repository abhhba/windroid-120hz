# 构建 windroid-120hz

[English](build-120hz.md) · [手机使用与实测](phone-plk110.zh-CN.md) · [项目首页](../README.zh-CN.md)

## 常规构建

准备 Git、JDK 21、Android 命令行工具、Rust 稳定版及 rustup、CMake 3.20 以上版本、Ninja 和 Python 3.9 以上版本。设置 `JAVA_HOME` 和 `ANDROID_HOME`。建议选择较短且不包含空格的源码路径，确保 PATH 中可以直接运行 `cmake`、`ninja` 和 `cargo`。仓库提供 Gradle Wrapper。此流程无需 Windows 镜像、私有元数据、旧 APK 或项目发布私钥。

### Linux 或 macOS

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

### Windows、PowerShell 与 Git for Windows

使用原生 Windows Rust 工具链，通过 Git Bash 调用内核构建脚本。若 SDK 工具或 Git 安装在其他目录，请替换相应路径。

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

### 产物与更新

生成的应用位于 `app/build/outputs/apk/release/WinDroid-release.apk`，包名为 `run.w10m.app.phone`，版本 0.7.8-phone.7，版本号 20。默认使用本机 Android 调试证书签名，应用关闭调试。不同电脑生成的签名通常不同。更新前先正常关闭 Windows。遇到签名冲突时不要直接卸载或清除数据，这会删除私有 Windows 系统盘。

[校验脚本](../scripts/check_phone.py)检查应用包名、权限、六个 ARM64 组件、签名及全部内置文件。GitHub 构建使用临时密钥，只运行检查，不发布 APK 或自动更新清单。运行 Windows 需要另行准备兼容镜像，可查看上游的[镜像说明](windows-image.md)。首次设置的各项选择由设备使用者自行完成。

## 仓库里的代码和组件

Gradle 负责编译 Android 前端、PocketNT、GPU 辅助程序和四个 Rust 组件。打包时会加入上游已有的 72 项内置文件和[本版新增的 9 项](../phone/overlay.json)。设备+ 的源码在 [phone/hub](../phone/hub)，无线网卡驱动的源码在 [kernel/driver/wifi](../kernel/driver/wifi)。两者都使用上游的内置文件目录。仓库只提供这些项目组件，不包含 Windows 系统镜像、SDK 文件、导入库、注册表、PDB 文件或签名私钥。

需要在 Windows 上独立重建这 9 个文件时，使用 NDK r28c 和 Python 3.9 以上版本。将 `ROOT` 指向本地 v0.7.6 参考镜像的 C 盘目录。构建只在本地使用 `Windows/System32` 下的公开导出和 WinRT 元数据。不要让另一个 Windows 会话同时访问此参考目录。

```powershell
python scripts/build_phone_guest.py
python scripts/check_phone.py
```

第一条命令将构建结果与固定的摘要对比，第二条核对仓库内的文件。若主动修改了 Windows 端源码，使用 `python scripts/build_phone_guest.py --stage` 可重新生成指定的 9 项及摘要清单。检查并测试变更，切勿提交参考系统盘或个人系统盘。

## 测试与复算

- 运行 `python scripts/phone_benchmarks.py` 可离线复算帧率。JSON 中每次滑动对应一组以毫秒为单位的间隔，不含触摸位置或绝对时间戳。帧率按 1,000 除以平均帧间隔计算，P95 使用包含端点的分位数。
- 运行 `python -X utf8 scripts/check_tree.py` 检查 Git 跟踪的文件。早期构建途径、模拟器与 ARM64 测试见[手机实测说明](phone-plk110.zh-CN.md)。
- 真机数据对应 [phone.7 快照](https://github.com/abhhba/windroid-120hz/commit/452244d97a9f3f9f4d19d91ead1d8742973ffdcb)。Gradle 构建支持全新检出。编译器、打包和签名变化会影响 APK 的文件摘要。
