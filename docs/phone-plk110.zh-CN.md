# WinDroid Mobile 使用与实测

[从源码构建公开版](build-120hz.zh-CN.md) · [项目首页](../README.zh-CN.md)

> 下文记录真机版和早期构建途径。当前标准 Gradle 构建无需参考系统盘，也无需上游 APK。

**一加 15（PLK110） · 0.7.8-phone.7 · 适用镜像 v0.7.6**

适配对象为 Android 16、ColorOS、1272 × 2772、560 dpi、三键导航的 PLK110。Windows 10 Mobile 在 WinDroid 应用里运行。保留 Android 作为宿主，无需刷机或 root。包名为 `run.w10m.app.phone`。

## 从哪里开始

1. 轻点屏幕顶部黑色区域里的齿轮。**系统** 管屏幕、手势、刷新率和 Windows 电源。**设备与连接** 管屏幕固定、网络和传感器。也可长按 Android 桌面应用图标，选择 **设置**。
2. 在 Windows 开始屏幕向左滑，在应用列表打开 **Device+ / 设备+**。顶部为 Windows 分辨率和刷新率、Android 显示读数与手机电量。英语系统用左边的英文按钮名。
3. 从左侧边缘向内滑返回，从右侧边缘向内滑回到开始屏幕。顶部下拉打开操作中心，底部上滑可收起。边缘手势可能短暂唤出 Android 系统栏。可选的 **边缘滑动触感** 默认关，遵循 Android 的触感设置。
4. 要重启或关闭 Windows，请保存工作后用 **系统 → 重启 / 关机**。启动标志和 Goodbye 来自 Windows 自己输出的画面。正常启动阶段齿轮暂时隐藏。下载、解包、出错时仍可查看 Android 的提示。

### 固定在 WinDroid

从 **齿轮 → 设备与连接 → 固定 WinDroid** 进入，按提示操作并在 ColorOS 确认。要离开，用同一页的 **解除固定**，或在本机的 Android 三键导航栏同时按住 **返回和概览**。如系统要求，需本人解锁。固定期间点击选择网络会提示先解除固定。此功能用 Android 的屏幕固定，不改默认桌面，也没有设备管理权限。

### 网络

- Windows 沿用 Android 当前网络。Device+ 可区分 Wi-Fi、移动数据、以太网、VPN、按流量计费、私人 DNS、登录认证和受限状态。Windows 里的无线名称统一为 `Wi-Fi`。连接、密码和切换由 Android 管理，定制版不主动扫描热点，不向 Windows 发送真实热点名称或地址。
- **Wi-Fi / 选择网络** 打开 Android 网络面板。**Test HTTPS / 测试 HTTPS** 由 Windows 的 WinHTTP 发出一次 `HEAD https://www.microsoft.com/favicon.ico`，使用正常的证书验证。状态码只表示该次请求的结果。切换网络、离开页面或等待约 30 秒会清掉结果。
- 如果某个 Windows 应用不适应无线网卡，可在 **设备与连接** 关闭 **Windows 无线网卡** 并重启 Windows，恢复虚拟以太网。这不会关闭手机的 Wi-Fi。

### 运动与定位

| Device+ 操作 | 会发生什么 |
| --- | --- |
| **Live data / 实时数据** | 显示实时磁方位、倾角和手机传感器数值。点击 **Stop / 停止** 可停止该页的实时读取。 |
| **Read Windows / 读取 Windows** | 停止实时面板，使用 Windows 自己的传感器接口读一次。结果保留约 30 秒。加速度以 g 显示，角速度为度/秒，实时面板分别为 m/s² 和 rad/s。 |
| **Locate once / 单次定位** | 仅主动点击时请求一次前台定位。可以拒绝，或按系统选项仅授权一次、选择大致位置。先尝试融合定位，必要时改用网络定位。只有精确授权后才会直接尝试 GPS。所有来源共用 20 秒时限。 |
| **Cancel / 取消**、**Clear fix / 清除定位** | 取消正在进行的请求或清空已有结果。离开前台也会清除。定位结果自采样起最多有效 30 秒。 |

单次定位可显示精度、距采样的时间和可用时的速度。位置只在 Android 端用于估算真北。WinDroid 先把经纬度取整到整度，用 Android 的地磁模型算出整度修正量。Device+ 的实时表盘在结果有效时显示 **True north · estimate / 真北方位角 · 估算**，清除后恢复磁北。坐标不交给 Windows，不写入日志、文件或界面。没有提供 Windows 全局 GPS 服务，地图等应用拿不到手机坐标。

**Windows 传感器访问** 与定位权限分开。关闭后立即停止提供运动和环境读数，开启后需重启 Windows。WinDroid 失去焦点时停止硬件监听并清除样本。WinDroid 在前台时，Windows 自身可能为屏幕方向请求加速度计。已读取的数据可能由使用它的 Windows 应用自行缓存。系统级指南针使用磁北，未给它提供位置。读数受磁场干扰和设备校准影响。

### 显示与流畅度

- **避让上方圆角** 是这台设备的默认值。Windows 直接输出 1272 × 2596，顶部让出 176 像素，左右和底部贴边。上方齿轮位于让出的区域内。
- **原生贴边全屏** 直接输出 1272 × 2772，保持比例。挖孔和圆角会挡住画面的边角。**原始比例** 将镜像默认的 1440 × 2560 等比缩小。只有名称带“拉伸”的两项会分别缩放横纵轴。
- **系统 → 刷新率** 可选 60、90、120 Hz，本机默认 120 Hz。更在意续航时可选 60 或 90 Hz。切换原生面板、刷新率、GPU、无线网卡后，保存工作并重启 Windows。首次配置阶段用镜像默认面板和 60 Hz。
- **用 GPU 绘制开始屏幕** 开启时，系统页通常显示 Adreno (TM) 840。WARP 表示 CPU 在绘制。该开关针对开始屏幕与应用列表。ColorOS 可因节电、温度或应用策略降低实际刷新率，未强制修改系统上限。

## 真机结果与范围

在此 PLK110 上用 SurfaceFlinger 的实际呈现时间戳测量。单位为滑动过程中的平均 FPS 和毫秒，表中后三列只针对 0.7.8-phone.7。测试期间 Windows 分辨率均为 1272 × 2596。

| 场景 | 早期 CPU / 60 Hz | 早期 GPU / 60 Hz | 最终版 GPU / 120 Hz | 最终版帧间隔 P95 | 最终版样本数 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 开始屏幕与列表切换 | 38.5 | 60.2 | 120.0 | 8.32 ms | 1,226 |
| 应用列表滚动 | 51.6 | 60.2 | 120.3 | 8.31 ms | 1,230 |
| Windows 设置页滚动 | 60.2 | 60.0 | 119.8 | 8.32 ms | 1,225 |

早期对照每页 3 组往返，统计最后一帧前 1,000 至 200 毫秒。最终版每页 8 组往返，每次 1,030 毫秒，取最后一帧前 850 至 200 毫秒，以适应系统的时间戳环形缓冲。三个场景共 3,681 个帧间隔，最大 16.63 毫秒。120.3 是短窗口测量值，屏幕档位仍为 120 Hz。取消固定提示后另测 6 组往返，平均 120.3 FPS。应用内重启后再测 6 组，920 个间隔平均 120.0 FPS，P95 为 8.31 毫秒。实时查看合成器时，静止 60 Hz、正反向滑动均为 120 Hz、停下后 60 Hz。看到 Device+ 的 Android 读数为 60 Hz 并不一定说明高刷失效。未测所有第三方应用、冷启动帧率、长时间发热或续航。

系统报告了 60、90、120、144 和 165 Hz 五个刷新率。本机测试时，DisplayModeDirector 的用户峰值设置和 SurfaceFlinger 的应用请求范围都以 120 Hz 为上限。因此这版只提供 60、90 和 120 Hz。未修改手机全局刷新率。

开始屏幕的两次额外测试采用同一 Windows 会话。

- 静置 60 秒，每 10 秒采样。7 个时间点的显示合成器均报告 60 Hz。按相同应用 UID 下的 24 个进程统计用户态和内核态的时钟计数差，平均占一个逻辑核心的 4.97%。它不能换算成电池续航。
- 接着连续运行 8 组，每组 5 次往返。含采样共 121.3 秒，80 次滑动、6,137 个帧间隔，平均 120.0 FPS，前后半段分别为 120.0 和 120.1 FPS。帧间隔 P95 为 8.32 毫秒，最长 16.64 毫秒。开始前和每组结束时的系统热状态均为 0，充电时测得的电池温度在 30.4 至 31.2 °C 之间。未测芯片结温。

- **真机上**完成正常关机、同签名覆盖安装、Windows 重启、齿轮与边缘手势、无线面板往返和 Wi-Fi + VPN 上的 HTTPS 200 测试。Windows 可见匿名无线网卡，网络面板返回后同一 Windows 进程仍在运行。Device+ 的 50% 充电读数与手机一致。Windows 原为手动 UTC−08:00，本机已在 Windows 设置中选用自动时区和 24 小时制，跟随手机到 UTC+08:00，重启后保持。没有强制修改 Android 时钟。
- **真机传感器**的测试中，手机提供加速度计、陀螺仪、磁场、旋转向量、光照、接近、线性加速度和重力。Windows 读到这 8 类数据及倾角、指南针和屏幕方向，共 11 项。某一组连续测试中 Windows 指南针和实时表盘都显示 254° 西。PLK110 未报告气压计。关闭传感器开关的实机测试在前一构建完成。未测试所有传感器类应用或触感强弱。
- **屏幕固定**在真机仅验证到 ColorOS 屏幕固定确认框并取消，保持未固定。设备的精确及大致定位权限均未授予，无真实位置或卫星定位精度测试。屏幕固定后按 Home 保持在应用、阻止打开外部网络面板、应用内解除固定的完整流程在 Android 15 模拟器验证。
- **模拟器自动测试**通过了 31 项，包括 25 组画面与触摸、拒绝定位、模拟精确定位、超时、大致位置的融合及网络来源、蜂窝网络断开与恢复。验证取消、清除、过期和失焦。真机临时测试盘执行了三个 Windows 程序，验证 GDI 与模式在 60/90/120 Hz 一致、无效刷新率回退、多读者独立阈值、重叠读取、取消与权限关闭。未切换真机的移动数据或 VPN。

应用 APK 为 4,974,605 字节，SHA-256 为 `8a67957115d3b8ea224ce8dc0e84d3817e3b415bee10ca873712736c59440a8d`。手机已安装的 APK 与交付副本逐字节一致。

## 设计与依据

- 基于 [WinDroid 0.7.8，提交 6d3cf46](https://github.com/WindySha/WinDroid/tree/6d3cf469dfa3d4a08d39155e03884c5de5085da1)，参考 [iDroid 的 Android 前端](https://github.com/tiann/iDroid/tree/0aeaf78132070154a90404559d60b801a3abaa22/app/src/dev/idroid/panel) 中的 MotionLink、MotionAxes、LocationLink、WifiScanGate、NetworkLink。借鉴会话尺寸固定、边缘输入、多指取消、按需订阅、坐标轴与单位转换和网络隐私处理。实现沿用 WinDroid 的 Kotlin、PocketNT 和 Windows 应用接口。
- **显示实测**。Android 上报两侧上角半径均为 176 像素，挖孔区域到第 141 像素。SurfaceFlinger 的源区域为 (0,0)–(1272,2596)，目标区域为 (0,176)–(1272,2772)。早期对照中 Groove 音乐的圆形图标从拉伸时的 129 × 158 变成原生模式的 128 × 128。
- **图形兼容**。窗口管理器在 1272 × 2772 下查找 `ShellChromeAssets480x800.DLL`。按照[图形研究第 13.12 节](https://github.com/WindySha/WinDroid/blob/6d3cf469dfa3d4a08d39155e03884c5de5085da1/docs/research/07-graphics.zh-CN.md) 的线索，`Windows.preparePanel` 在私有盘里按 480 × 800 的查找名称提供 1440 × 2560 资源的等内容副本，逐个核对 SHA-256，原文件不变。本机启动时核对了 80 项。若准备失败或再次发生相关 UIX 错误，使用原始比例回退。
- **刷新率实现**。本机的 GPU 探测在默认共享内存路径报告 `no such memory`，设置 `POCKETNT_GPU_MEMORY=copy` 后通过。只在本机型号、定制包和 GPU 启用时采用该设置。前台通过 [Android 帧率接口](https://developer.android.com/media/optimize/performance/frame-rate) 请求同分辨率的显示模式，失焦时释放请求。PocketNT 在会话内用同一刷新率驱动显示模式、GDI、图形内核和扫描输出。
- **连接**。Android 的默认网络回调提供可用性、传输类型和限制。Windows 端按会话启用已有无线服务和虚拟网络适配器。网络变化会使旧的连通性测试失效。这只接入数据网络，没有模拟蜂窝调制解调器、电话或短信。
- **传感器**。根据[微软传感器驱动模型](https://learn.microsoft.com/en-us/windows-hardware/drivers/sensors/overview-of-converged-sensor-driver-model)、公开 WDK 字段、[方向传感器数据](https://learn.microsoft.com/en-us/windows-hardware/drivers/sensors/device-orientation-sensor-data-fields)和[安卓传感器定义](https://source.android.com/docs/core/interaction/sensors/sensor-types)实现。通过本机观察的接口枚举和 I/O 请求确认，当前 Mobile 版本按传感器类型 GUID 打开接口，方向传感器启动前需要一次异步完成，读数也按重叠 I/O 交付。使用公开的 Windows 序列化辅助函数和合成值核对数据格式。每个打开的句柄独立维护间隔与阈值。同类设备按最快需求采集，限制为 20 至 10,000 毫秒。驱动会丢弃过旧或非有限的连续样本。
- **方向和隐私**。Android 的旋转向量转换为 WXYZ 四元数。该版本缺少磁偏角字段时，原生 Compass 读不到磁方位。按 [HeadingTrueNorth 的缺省规则](https://learn.microsoft.com/en-us/uwp/api/windows.devices.sensors.compassreading.headingtruenorth)在系统传感器中提供零磁偏角。因此第三方应用显示的真北可能与磁北相同。只有 Device+ 表盘在单次定位有效时采用 [GeomagneticField](https://developer.android.com/reference/android/hardware/GeomagneticField) 的临时修正。它通过前台的 [getCurrentLocation](https://developer.android.com/reference/android/location/LocationManager) 请求位置，不注册后台定位。Device+ 的私有 `DevicePlus.live` 仅作通信入口，读数保留在内存，未续期约 2.5 秒后清除。Android 与 PocketNT 之间的消息没有坐标字段。

## 更新与原始真机版构建

**不要卸载或清除数据**，否则会清除私有 Windows 系统盘。覆盖升级前先在应用内正常关机，等待结束，再安装同包名、同签名的 APK。官方包与此包签名和包名不同。本地包关闭了官方 APK 自更新，镜像仍可单独更新。交付包不含完整 Windows 镜像，空间有限时请避免重复安装或解包。

本机用 Windows、Python 3.9.5、JDK 21、Android SDK 36、Build Tools 36.0.0、NDK r28c、CMake 3.31、Ninja 及 Gradle 8.14.3 缓存中的 Kotlin 2.0.21。设置 `ANDROID_HOME`，按需要指定 `ANDROID_NDK_HOME`、`ANDROID_CMAKE_HOME`、`GRADLE_USER_HOME`。保留本机 Android 调试签名文件供后续更新，勿分发密钥。主包采用 release 编译，不可调试，使用本地调试证书签名。

1. 使用上述上游提交及本地补丁，或直接使用当前工作树。把[上游 APK](https://github.com/WindySha/WinDroid/releases/tag/v0.7.8) 放到 `work/phone/WinDroid-0.7.8.apk`，脚本核对签名和 SHA-256 `3deba8c3f9c831a30df89dd2eedf662e156703306d8d1e34779e1c75120a3cce`。
2. 将 `ROOT` 指向本地匹配镜像解包后的 C 盘目录，或使用 `work/phone/ref`。需有 `Windows/System32` 的 DLL 和 `WinMetadata/Windows.WinMD`。构建工具根据公开导出和元数据生成导入库。测试还需同版 NLS 和运行库。只用未运行的参考副本，一份系统盘只允许一个 Windows 会话。
3. 从仓库根目录执行下列命令，生成 `work/phone/WinDroid-Mobile.apk` 和独立的 `DisplayCheck.apk`。主包重建六个 ARM64 库中的 `libpocketnt.so`，其余五个与上游逐字节一致。覆盖清单含原有 72 项和新增 9 项，新增内容为本地编译的 Device+ 及已有的 pntwifi 驱动。逐项校验内容摘要。

```powershell
python scripts/build_phone_kernel.py
python scripts/build_phone_guest.py
python scripts/build_phone.py
python scripts/build_phone.py --probe
python -X utf8 scripts/check_tree.py
```

### 复测

- 仅在一次性 Android 15 SDK 模拟器 `WinDroidUi35` 上执行 `python scripts/test_phone.py --serial emulator-5582 --network-changes --approximate`。测试程序的包名以 `.probe` 结尾。它临时调整模拟器的分辨率、密度、挖孔、数据网络、模拟位置和测试权限，结束时恢复相关设置并撤销定位授权。测试里的固定位置是 Android SDK 示例，与用户手机无关。
- 真机可运行 `python scripts/test_phone_kernel.py --serial <USB序列号>`。脚本从本地参考副本中取需要的运行库和 NLS 文件，在手机独立的临时目录执行 displayrate、motionsensor、motionread 三个程序。使用合成传感器输入，结束时移除临时目录，无需安装测试应用。
- 在真机前台先打开相应 Windows 页面，再运行 `python scripts/measure_phone.py --serial <USB序列号> --scene start --pairs 8 --output work/phone/start.json`。场景名 `start`、`list`、`settings` 分别对应开始屏幕磁贴页、应用列表顶部、Windows 设置主页。脚本检查型号、分辨率、前台应用和 Windows 进程，会在当前页面实际滑动。不要在其他页面运行。

原始真机版的修改和测试由 OpenAI Codex 协助完成。以上实测只覆盖指定构建和场景。项目遵循 [GPLv3](https://github.com/WindySha/WinDroid/blob/6d3cf469dfa3d4a08d39155e03884c5de5085da1/LICENSE)，第三方组件保留各自许可。
