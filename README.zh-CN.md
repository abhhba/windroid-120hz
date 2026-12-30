# windroid-120hz

[English](README.md) · [手机使用与实测](docs/phone-plk110.zh-CN.md) · [构建说明](docs/build-120hz.zh-CN.md) · [上游 WinDroid](https://github.com/WindySha/WinDroid)

[![Android](https://github.com/abhhba/windroid-120hz/actions/workflows/apk.yml/badge.svg?branch=main)](https://github.com/abhhba/windroid-120hz/actions/workflows/apk.yml)
[![Tests](https://github.com/abhhba/windroid-120hz/actions/workflows/test.yml/badge.svg?branch=main)](https://github.com/abhhba/windroid-120hz/actions/workflows/test.yml)
[![GPLv3](https://img.shields.io/badge/license-GPLv3-285C86)](LICENSE)

WinDroid 120Hz 可以在 Android 应用中运行 Windows 10 Mobile，无需 root 或刷机。适用于采用 4 KB 内存页的 ARM64 设备，要求 Android 12 及以上。

首次设置 Windows 使用 60 Hz。设置完成后，应用会根据当前分辨率下 Android 报告的显示模式提供 90 Hz 和 120 Hz 选项。重启 Windows 后，Android 显示请求、Windows 显示模式和 PocketNT 画面输出时钟同步切换。实际帧率受设备性能和节电策略影响。

## 真机滑动表现

![一台 Android 16 手机 的实际呈现帧率。phone.7 版开始屏幕、应用列表和设置页分别为 120.0、120.3 和 119.8 FPS。](phone/benchmarks/fps.svg)

| phone.7 的滑动场景 | 平均 FPS | 帧间隔 P95 | 间隔数 |
|---|---:|---:|---:|
| 开始屏幕与应用列表切换 | 120.0 | 8.32 毫秒 | 1,226 |
| 滚动应用列表 | 120.3 | 8.31 毫秒 | 1,230 |
| 滚动 Windows 设置页 | 119.8 | 8.32 毫秒 | 1,225 |

测量依据为 Android SurfaceFlinger 在滑动期间的实际呈现时间戳。Windows 分辨率为 1272 × 2596。静止时屏幕回落到 60 Hz。短时间测量可能略高于 120 FPS。两组早期构建的采样时间窗不同。以上结果仅覆盖这台设备上的三个场景，未验证其他机型、所有第三方应用或长期续航。

使用 Python 3.9 及以上版本运行 `python scripts/phone_benchmarks.py`，无需连接手机即可从[逐帧记录](phone/benchmarks/intervals-ms.json)复算数据。详见[采样方法与限制](docs/phone-plk110.zh-CN.md)。

## 下载与语言

[下载已签名的 ARM64 APK 和校验文件](https://github.com/abhhba/windroid-120hz/releases/latest)。更新或切换语言前请先正常关闭 Windows。只有签名相同的版本才能覆盖安装。

WinDroid 和设备+ 面板支持简体中文、英语、日语、韩语、法语和德语。Android 13 及以上可在系统的应用语言设置里选 WinDroid，Android 12 跟随系统。切换后重新打开设备+，应用列表中的名称仍由 Windows 决定。

Windows 系统界面、内置应用和输入法取决于镜像。本次检查的镜像（索引 ID 以 `ed7c0edb` 开头）会按内核规则回退到英文。零散的语音资源不能提供完整的显示语言。APK 不含 Windows 镜像，也不提供 Windows 语言包安装功能。

## 从构建到开启高刷

1. 按照[构建说明](docs/build-120hz.zh-CN.md)在 Linux、macOS 或 Windows 上构建。常规构建使用仓库内的开源 Device+ 和无线驱动，无需 Windows 系统文件。仓库不包含 Windows 镜像或私人签名密钥。
2. 在自己的 ARM64 手机上安装生成的 APK。运行 Windows 需要另行准备兼容镜像。应用使用上游的 `v0.7.6` 镜像通道。首次设置由使用者本人完成。
3. 点击齿轮，进入**系统 → 刷新率**。选择档位、保存工作并重启 Windows。温度和节电策略可能限制实际刷新率，应用不会更改全局刷新率上限。

**保管好签名密钥。** 覆盖更新需要相同签名。卸载或清除应用数据会删除私有 Windows 系统盘。上游原版使用独立的包名和系统盘。

## 手机功能

- **显示与触控**。默认保持画面比例。匹配 1272 × 2772 屏幕时可用 1272 × 2596 原生绘制，顶部让出 176 像素避开圆角。也可选择 1272 × 2772 原生贴边全屏，部分内容会被挖孔遮挡。左侧内滑返回，右侧内滑打开开始屏幕。
- **电源与固定**。开关机时保留 Windows 自己输出的画面，可从系统页重启。在「设备与连接」里可使用 Android 系统固定和手动解除。
- **Windows 里的设备+**。查看网络状态、通过 Android 面板切换网络、读取运动和环境传感器。可在设置中开启或关闭 Windows 传感器访问。应用失焦时暂停硬件监听。
- **定位隐私**。在前台主动点击单次定位后可估算真北。设备+ 可显示精度和采样时间。经纬度不会显示、保存或传入 Windows。Windows 应用没有全局 GPS 服务。

## 源码与致谢

从[设置页](app/src/main/kotlin/run/w10m/app/SettingsActivity.kt)可以追踪到 [Android 显示请求](app/src/main/kotlin/run/w10m/app/MainActivity.kt)、[Windows 启动参数](app/src/main/kotlin/run/w10m/app/Windows.kt)和 [PocketNT 输出时钟](kernel/src/win32k/scanout.cpp)。[显示测试](kernel/tests/src/displayrate.c)核对 Windows 显示模式与 GDI 的 VREFRESH 读数。

[实测源码快照](https://github.com/abhhba/windroid-120hz/commit/452244d97a9f3f9f4d19d91ead1d8742973ffdcb)基于 [WindySha/WinDroid 0.7.8](https://github.com/WindySha/WinDroid/tree/6d3cf469dfa3d4a08d39155e03884c5de5085da1)。保留上游历史并引入其 [Windows 构建改进](https://github.com/WindySha/WinDroid/commit/612036407dbafe4a50af412c813eb4bd60a4fb6e)。触控、传感器和网络设计参考了 [iDroid 的 Android 面板](https://github.com/tiann/iDroid/tree/0aeaf78132070154a90404559d60b801a3abaa22/app/src/dev/idroid/panel)。OpenAI Codex 参与实现、验证与文档编写。

[GPLv3](LICENSE) · [第三方声明](THIRD-PARTY.md) · [架构](docs/architecture.md) · [已知问题](KNOWN-ISSUES.md) · [参与贡献](CONTRIBUTING.md)
