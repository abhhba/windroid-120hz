#include "app.hpp"
#include "xaml.gen.h"

IMPORT int EnumDisplaySettingsW(const char16_t*, u32, void*);
IMPORT HANDLE GetDC(HANDLE);
IMPORT int GetDeviceCaps(HANDLE, int);
IMPORT int ReleaseDC(HANDLE, HANDLE);
IMPORT HANDLE CreateThread(void*, size_t, u32 (*)(void*), void*, u32, u32*);
IMPORT int GetExitCodeThread(HANDLE, u32*);
IMPORT void RoUninitialize();
IMPORT HANDLE WinHttpOpen(const char16_t*, u32, const char16_t*, const char16_t*, u32);
IMPORT HANDLE WinHttpConnect(HANDLE, const char16_t*, u16, u32);
IMPORT HANDLE WinHttpOpenRequest(HANDLE, const char16_t*, const char16_t*, const char16_t*, const char16_t*, const char16_t**, u32);
IMPORT int WinHttpSetTimeouts(HANDLE, int, int, int, int);
IMPORT int WinHttpSendRequest(HANDLE, const char16_t*, u32, void*, u32, u32, u64);
IMPORT int WinHttpReceiveResponse(HANDLE, void*);
IMPORT int WinHttpQueryHeaders(HANDLE, u32, const char16_t*, void*, u32*, u32*);
IMPORT int WinHttpCloseHandle(HANDLE);

// WinHTTP inside Windows, independent of Android's validated status. No credentials,
// location, cookies or telemetry in the request. Leave all certificate checks enabled.
static u32 check_internet(void*) {
    HANDLE s = WinHttpOpen(u"Device+", 0, nullptr, nullptr, 0);
    if (!s) return 100000 + GetLastError();
    WinHttpSetTimeouts(s, 5000, 5000, 5000, 5000);
    HANDLE c = WinHttpConnect(s, u"www.microsoft.com", 443, 0);
    HANDLE r = c ? WinHttpOpenRequest(c, u"HEAD", u"/favicon.ico", nullptr, nullptr, nullptr, 0x00800000) : nullptr;
    u32 status = 0, n = sizeof status;
    if (!r || !WinHttpSendRequest(r, nullptr, 0, nullptr, 0, 0, 0) || !WinHttpReceiveResponse(r, nullptr) ||
        !WinHttpQueryHeaders(r, 19 | 0x20000000, nullptr, &status, &n, nullptr)) status = 100000 + GetLastError();
    if (r) WinHttpCloseHandle(r);
    if (c) WinHttpCloseHandle(c);
    WinHttpCloseHandle(s);
    // Avoid STILL_ACTIVE (259) even if the server returns an uncommon HTTP code.
    return status < 100000 ? 1000 + status : status;
}

static Text decimal(i64 x, int scale = 100) {
    const auto v = x < 0 ? -x : x;
    return (x < 0 ? u"−" : u"") + Text::of(v / scale) + u"." +
        Text::of(v % scale, scale == 1000 ? 3 : scale == 100 ? 2 : 1);
}

// The rotation vector uses magnetic north. The dial points north while the number
// describes the bearing of the top of the phone, increasing clockwise.
static Text bearing(i32 angle) {
    const char16_t* cardinal[] = {tr(u"N",u"北"), tr(u"NE",u"东北"), tr(u"E",u"东"), tr(u"SE",u"东南"),
                                  tr(u"S",u"南"), tr(u"SW",u"西南"), tr(u"W",u"西"), tr(u"NW",u"西北")};
    const int degrees = ((angle + 50) / 100) % 360;
    return Text::of(degrees) + u"°  " + cardinal[((angle + 2250) / 4500) % 8];
}

struct DeviceHub : App {
    Page p;
    Ref<IDispatcherTimer> timer;
    HANDLE device = (HANDLE)-1, test = nullptr;
    u64 next = 0;
    i32 info[32] = {};
    bool live = false, visible = true, access = false;
    Text mode, last[11];
    bool dial = false;
    i32 testedNetwork = -1;
    u64 networkExpiry = 0;

    HANDLE winrt = nullptr;
    Text winrtResult;
    bool discard = false;
    u64 expiry = 0;

    // Exercise the public Mobile APIs, independently of DevicePlus.live. A driver may need
    // to wait for the first measurement. Keep the XAML dispatcher free during that wait.
    static u32 windows_sensors(void* context) {
        auto& page = *static_cast<DeviceHub*>(context);
        using namespace Windows::Devices::Sensors;
        if (RoInitialize(1) < 0) return 1;
        struct Apartment { ~Apartment() { RoUninitialize(); } } apartment;
        Text text;
        int count = 0;
        auto add = [&](const char16_t* name, const Text& value) {
            text += Text(u"\n") + name + u"  " + value;
            ++count;
        };
        auto num = [](double n) { return decimal((i64)(100*n + (n < 0 ? -0.5 : 0.5))); };
        auto accel = [&](const char16_t* name, Ref<IAccelerometer> sensor) {
            if (!sensor) return;
            auto r = ask(sensor, &IAccelerometer::GetCurrentReading);
            if (r) add(name, num(ask(r,&IAccelerometerReading::get_AccelerationX)) + u"   " +
                num(ask(r,&IAccelerometerReading::get_AccelerationY)) + u"   " +
                num(ask(r,&IAccelerometerReading::get_AccelerationZ)) + u" g");
        };
        constexpr auto a = u"Windows.Devices.Sensors.Accelerometer";
        accel(tr(u"Accel", u"加速度"), ask(statics<IAccelerometerStatics>(a), &IAccelerometerStatics::GetDefault));
        if (auto s = ask(statics<IGyrometerStatics>(u"Windows.Devices.Sensors.Gyrometer"), &IGyrometerStatics::GetDefault)) {
            auto r = ask(s, &IGyrometer::GetCurrentReading);
            if (r) add(tr(u"Gyro", u"陀螺仪"), num(ask(r,&IGyrometerReading::get_AngularVelocityX)) + u"   " +
                num(ask(r,&IGyrometerReading::get_AngularVelocityY)) + u"   " +
                num(ask(r,&IGyrometerReading::get_AngularVelocityZ)) + u" °/s");
        }
        if (auto s = ask(statics<IMagnetometerStatics>(u"Windows.Devices.Sensors.Magnetometer"), &IMagnetometerStatics::GetDefault)) {
            auto r = ask(s, &IMagnetometer::GetCurrentReading);
            if (r) add(tr(u"Field", u"磁场"), num(ask(r,&IMagnetometerReading::get_MagneticFieldX)) + u"   " +
                num(ask(r,&IMagnetometerReading::get_MagneticFieldY)) + u"   " +
                num(ask(r,&IMagnetometerReading::get_MagneticFieldZ)) + u" µT");
        }
        if (auto s = ask(statics<ILightSensorStatics>(u"Windows.Devices.Sensors.LightSensor"), &ILightSensorStatics::GetDefault)) {
            auto r = ask(s, &ILightSensor::GetCurrentReading);
            if (r) add(tr(u"Light", u"光照"), num(ask(r,&ILightSensorReading::get_IlluminanceInLux)) + u" lx");
        }
        if (auto s = ask(statics<IOrientationSensorStatics>(u"Windows.Devices.Sensors.OrientationSensor"), &IOrientationSensorStatics::GetDefault)) {
            auto r = ask(s, &IOrientationSensor::GetCurrentReading);
            if (r) if (auto q = ask(r, &IOrientationSensorReading::get_Quaternion))
                add(tr(u"Rotation WXYZ", u"旋转 WXYZ"), num(ask(q,&ISensorQuaternion::get_W)) + u"   " +
                    num(ask(q,&ISensorQuaternion::get_X)) + u"   " + num(ask(q,&ISensorQuaternion::get_Y)) + u"   " +
                    num(ask(q,&ISensorQuaternion::get_Z)));
        }
        if (auto s = ask(statics<IInclinometerStatics>(u"Windows.Devices.Sensors.Inclinometer"), &IInclinometerStatics::GetDefault)) {
            auto r = ask(s, &IInclinometer::GetCurrentReading);
            if (r) add(tr(u"Pitch / roll / yaw", u"俯仰 / 横滚 / 偏航"), num(ask(r, &IInclinometerReading::get_PitchDegrees)) +
                u"° / " + num(ask(r, &IInclinometerReading::get_RollDegrees)) + u"° / " +
                num(ask(r, &IInclinometerReading::get_YawDegrees)) + u"°");
        }
        if (auto s = ask(statics<ICompassStatics>(u"Windows.Devices.Sensors.Compass"), &ICompassStatics::GetDefault)) {
            auto r = ask(s, &ICompass::GetCurrentReading);
            if (r) {
                double heading = ask(r, &ICompassReading::get_HeadingMagneticNorth);
                if (heading >= 0 && heading <= 360)
                    add(tr(u"Magnetic north", u"磁方位角"), bearing((i32)(heading*100 + 0.5) % 36000));
            }
        }
        if (auto s = ask(statics<IBarometerStatics>(u"Windows.Devices.Sensors.Barometer"), &IBarometerStatics::GetDefault)) {
            auto r = ask(s, &IBarometer::GetCurrentReading);
            if (r) add(tr(u"Pressure", u"气压"), num(ask(r, &IBarometerReading::get_StationPressureInHectopascals)) + u" hPa");
        }
        auto types = statics<IAccelerometerStatics2>(a);
        accel(tr(u"Linear", u"线性"), ask(types, &IAccelerometerStatics2::GetDefaultWithAccelerometerReadingType, AccelerometerReadingType::Linear));
        accel(tr(u"Gravity", u"重力"), ask(types, &IAccelerometerStatics2::GetDefaultWithAccelerometerReadingType, AccelerometerReadingType::Gravity));
        const Text id = u"\\\\?\\ROOT#PNTMOTION#0006#{5220dae9-3179-4430-9f90-06266d2a34de}\\0";
        if (auto s = ask(statics<IProximitySensorStatics>(u"Windows.Devices.Sensors.ProximitySensor"), &IProximitySensorStatics::FromId, id.h)) {
            auto r = ask(s, &IProximitySensor::GetCurrentReading);
            if (r) add(tr(u"Proximity", u"接近"), ask(r, &IProximitySensorReading::get_IsDetected) ? tr(u"Near",u"近") : tr(u"Far",u"远"));
        }
        if (auto s = ask(statics<ISimpleOrientationSensorStatics>(u"Windows.Devices.Sensors.SimpleOrientationSensor"), &ISimpleOrientationSensorStatics::GetDefault)) {
            SimpleOrientation o{};
            const char16_t* names[] = {tr(u"Upright", u"竖直"), tr(u"Left 90°", u"左转 90°"),
                tr(u"Upside down", u"倒置"), tr(u"Right 90°", u"右转 90°"), tr(u"Face up", u"平放朝上"), tr(u"Face down", u"平放朝下")};
            if (s->GetCurrentOrientation(&o) >= 0 && (u32)o < 6) add(tr(u"Orientation", u"屏幕方向"), names[(u32)o]);
        }
        page.winrtResult = count ? u"Windows · " + Text::of(count) + tr(u" readings", u" 项读数") + text :
            Text(tr(u"No Windows readings. Check sensor access in WinDroid settings.", u"无 Windows 读数。请检查 WinDroid 设置中的传感器访问开关。"));
        return 0;
    }

    void native_probe() {
        if (!access || winrt) return;
        if (live) live_data(false);
        discard = false;
        expiry = 0;
        winrt = CreateThread(nullptr, 0, windows_sensors, this, 0, nullptr);
        label(5, u"nativeResult", winrt ? tr(u"Reading Windows sensors…", u"正在读取 Windows 传感器…") :
            tr(u"Sensor check unavailable", u"传感器检查不可用"));
    }

    void live_data(bool yes) {
        if (!access) return;
        live = yes;
        if (live) {
            discard = true;
            expiry = 0;
            label(5, u"nativeResult", Text());
        } else {
            compass(false);
        }
        write(p.find<ITextBlock>(u"readLabel"), live ? tr(u"Stop", u"停止读取") : tr(u"Live data", u"实时数据"));
        poll(live ? 2 : 1);
    }

    void sensor_access(bool allowed) {
        if (access == allowed) return;
        access = allowed;
        enable(p.find<IButtonBase>(u"read"), allowed);
        enable(p.find<IButtonBase>(u"native"), allowed);
        if (allowed) return;
        // SimpleOrientationSensor can retain a previous answer after the hardware
        // has gone away. Never query or show that value when access is off.
        live = false;
        discard = true;
        expiry = 0;
        label(5, u"nativeResult", Text());
        label(2, u"motion", Text());
        compass(false);
        write(p.find<ITextBlock>(u"readLabel"), tr(u"Live data", u"实时数据"));
    }

    void compass(bool yes) {
        if (yes != dial) {
            dial = yes;
            show(p.find<IGrid>(u"compass"), yes);
        }
        if (yes) {
            const int azimuth = info[15] >= 0 && info[15] < 36000 ? info[15] : 0;
            label(9, u"reference", info[5] & 512 ? tr(u"True north · estimate", u"真北方位角 · 估算") :
                tr(u"Magnetic heading", u"磁方位角"));
            set(p.find<IRotateTransform>(u"needle"), &IRotateTransform::put_Angle, -azimuth / 100.0);
            label(6, u"heading", bearing(azimuth));
            label(7, u"tilt", tr(u"Tilt  ", u"倾角  ") + decimal(info[16]) + u"° / " + decimal(info[17]) + u"°");
        } else {
            label(6, u"heading", Text());
            label(7, u"tilt", Text());
        }
    }

    void label(int i, const char16_t* name, const Text& value) {
        if (last[i] == value) return;
        last[i] = value;
        auto block = p.find<ITextBlock>(name);
        write(block, value);
        if (i == 4 || i == 5) show(block, !!value);
    }

    Page start() override {
        p = page(xaml_main);
        u32 dm[55] = {};
        dm[0x44 / 4] = sizeof dm;
        if (EnumDisplaySettingsW(nullptr, ~0u, dm))
            mode = Text::of(dm[0xac / 4]) + u" × " + Text::of(dm[0xb0 / 4]) + u"  ·  " + Text::of(dm[0xb8 / 4]) + u" Hz";
        HANDLE dc = GetDC(nullptr);
        if (dc) {
            int hz = GetDeviceCaps(dc, 116);
            if (!mode) mode = Text::of(hz) + u" Hz";
            ReleaseDC(nullptr, dc);
        }
        label(0, u"rate", mode);
        on(p.find<IButtonBase>(u"connect"), &IButtonBase::add_Click, [this] { poll(5); });
        on(p.find<IButtonBase>(u"check"), &IButtonBase::add_Click, [this] {
            if (test) return;
            testedNetwork = info[3];
            networkExpiry = GetTickCount64() + 30000;
            test = CreateThread(nullptr, 0, check_internet, nullptr, 0, nullptr);
            label(4, u"result", test ? tr(u"Contacting www.microsoft.com…", u"正在连接 www.microsoft.com…") :
                                      tr(u"Cannot start the check", u"无法启动测试"));
        });
        on(p.find<IButtonBase>(u"read"), &IButtonBase::add_Click, [this] { live_data(!live); });
        on(p.find<IButtonBase>(u"locate"), &IButtonBase::add_Click, [this] {
            poll(info[27] == 1 || info[27] == 2 ? 6 : 3);
        });
        on(p.find<IButtonBase>(u"native"), &IButtonBase::add_Click, [this] { native_probe(); });
        timer = every(160, [this] { tick(); });
        poll(1);
        return p;
    }

    void seen(bool yes) override {
        visible = yes;
        if (!timer) return;
        if (yes) {
            set(timer, &IDispatcherTimer::Start);
            poll(1);
        } else {
            set(timer, &IDispatcherTimer::Stop);
            networkExpiry = 0;
            label(4, u"result", Text());
            sensor_access(false);
            if (device != (HANDLE)-1) {
                poll(4);
                CloseHandle(device);
                device = (HANDLE)-1;
            }
            for (auto& i : info) i = 0;
            label(2, u"motion", tr(u"Stopped", u"已停止"));
            location();
        }
    }

    void tick() {
        if (!visible) return;
        const u64 now = GetTickCount64();
        if (networkExpiry && (now >= networkExpiry || info[3] != testedNetwork)) {
            networkExpiry = 0;
            label(4, u"result", Text());
        }
        if (test) {
            u32 code = 259;
            if (!GetExitCodeThread(test, &code)) code = 100000 + GetLastError();
            if (code != 259) {
                CloseHandle(test);
                test = nullptr;
                if (networkExpiry) label(4, u"result", code >= 100000 ? tr(u"WinHTTP error ", u"WinHTTP 错误 ") + Text::of(code - 100000) :
                    u"www.microsoft.com  ·  HTTPS " + Text::of(code - 1000));
            }
        }
        if (winrt) {
            u32 status = 259;
            if (!GetExitCodeThread(winrt, &status)) status = 1;
            if (status != 259) {
                CloseHandle(winrt);
                winrt = nullptr;
                if (!discard) {
                    label(5, u"nativeResult", status ? Text(tr(u"Unavailable", u"不可用")) : winrtResult);
                    expiry = now + 30000;
                }
                winrtResult = Text();
            }
        }
        if (expiry && now >= expiry) { expiry = 0; label(5, u"nativeResult", Text()); }
        if (now >= next) poll(live ? 2 : 1);
        else if (live || !info[0] || info[27] == 1) poll(0);
    }

    void poll(u32 command) {
        if (command) next = GetTickCount64() + 750;
        if (device == (HANDLE)-1)
            device = CreateFile2((own_folder() + u"DevicePlus.live").data(), 0xc0000000, 0, 2, nullptr);
        u32 bytes = 0;
        if (device == (HANDLE)-1) {
            auto e = GetLastError();
            sensor_access(false);
            label(1, u"net", tr(u"Storage unavailable · ", u"存储不可用 · ") + Text::of(e));
            return;
        }
        if ((command && (!WriteFile(device, &command, sizeof command, &bytes, nullptr) || bytes != sizeof command)) ||
            !ReadFile(device, info, sizeof info, &bytes, nullptr) || bytes != sizeof info) {
            auto e = GetLastError();
            sensor_access(false);
            label(1, u"net", tr(u"Phone unavailable · ", u"设备未连接 · ") + Text::of(e) + u" / " + Text::of(bytes));
            return;
        }
        if (command == 4) return;
        if (info[0] != 1) {
            sensor_access(false);
            label(1, u"net", tr(u"Waiting for the phone…", u"正在等待手机…"));
            label(2, u"motion", Text());
            location();
            compass(false);
            return;
        }
        const int f = info[1];
        const int percent = ((f >> 16) & 127) - 1;
        const auto title = (f & (1 << 23)) ? tr(u"Charging ", u"充电中 ") : tr(u"Battery ", u"电量 ");
        label(8, u"battery", percent >= 0 && percent <= 100 ? title + Text::of(percent) + u"%" : Text());
        label(0, u"rate", mode + u"  ·  Android " + Text::of(info[2]) + u" Hz");
        const char16_t* links[] = {tr(u"Offline", u"未连接"), u"Wi-Fi", tr(u"Mobile data", u"移动数据"),
            tr(u"Ethernet", u"以太网"), tr(u"Other", u"其他网络")};
        Text net = links[(f & 7) > 4 ? 4 : f & 7];
        if (f & 8) net += u" · VPN";
        if (f & 7) net += f & 64 ? tr(u" · Blocked", u" · 受限") : f & 128 ? tr(u" · Sign in", u" · 需登录") :
            f & 16 ? tr(u" · Online", u" · 互联网可用") : tr(u" · Unverified", u" · 未验证");
        if (f & 32) net += tr(u" · Metered", u" · 按流量计费");
        if (f & 256) net += tr(u" · Private DNS", u" · 私人 DNS");
        if (f & 7) net += (f & 512) && (f & 7) == 1 ? tr(u"\nWindows · Wi-Fi", u"\nWindows · 无线网卡") :
            tr(u"\nWindows · Virtual Ethernet", u"\nWindows · 虚拟以太网");
        label(1, u"net", net);
        motion();
        location();
    }

    void motion() {
        sensor_access(info[4] >= 0);
        if (!access) {
            label(2, u"motion", tr(u"Sensor access is off. Enable it in WinDroid settings and restart Windows.",
                u"传感器访问已关闭。可在 WinDroid 设置中开启，然后重启 Windows。"));
            return;
        }
        int available = 0;
        for (int i = 0; i < 9; ++i) if (info[4] & (1 << i)) ++available;
        compass(live && (info[5] & 8));
        Text text = tr(u"Phone · ",u"手机 · ") + Text::of(available) + tr(u" available",u" 类可用");
        if (!live) text += tr(u" · Live data off", u" · 实时数据已关闭");
        else {
            text += info[31] < 0 ? tr(u" · Waiting", u" · 等待数据") : tr(u" · ",u" · ") + Text::of(info[31]) + tr(u" ms ago", u" 毫秒前");
            auto vector = [&](int bit, int i, const char16_t* title, const char16_t* unit, int scale = 100) {
                if (!(info[5] & (1 << bit))) return;
                text += u"\n" + Text(title) + u"  " + decimal(info[i], scale) + u"   " + decimal(info[i+1], scale) +
                    u"   " + decimal(info[i+2], scale) + u" " + unit;
            };
            vector(0, 6, tr(u"Accel", u"加速度"), u"m/s²");
            vector(1, 9, tr(u"Gyro", u"陀螺仪"), u"rad/s", 1000);
            vector(2, 12, tr(u"Field", u"磁场"), u"µT");
            vector(7, 21, tr(u"Linear", u"线性"), u"m/s²");
            vector(8, 24, tr(u"Gravity", u"重力"), u"m/s²");
            if (info[5] & 16) text += tr(u"\nLight  ", u"\n光照  ") + Text::of(info[18]) + u" lx";
            if (info[5] & 32) text += tr(u"\nPressure  ", u"\n气压  ") + decimal(info[19], 10) + u" hPa";
            if (info[5] & 64) text += tr(u"\nProximity  ", u"\n接近  ") + decimal(info[20], 10) + u" cm";
        }
        label(2, u"motion", text);
    }

    void location() {
        Text s;
        label(10, u"locateLabel", info[27] == 1 ? tr(u"Cancel", u"取消") :
            info[27] == 2 ? tr(u"Clear fix", u"清除定位") : tr(u"Locate once", u"单次定位"));
        switch (info[27]) {
            case 1: s = tr(u"Locating…", u"正在定位…"); break;
            case 2:
                s = tr(u"Fix · ±", u"定位成功 · ±") + Text::of(info[28]) + u" m · " + Text::of(info[29]) + tr(u" s ago", u" 秒前");
                if (info[30] >= 0) s += u" · " + decimal(info[30]) + u" m/s";
                break;
            case 3: s = tr(u"Location permission denied", u"未获得定位授权"); break;
            case 4: s = tr(u"Android location is off", u"Android 定位已关闭"); break;
            case 5: s = tr(u"No provider available", u"没有可用的定位服务"); break;
            case 6: s = tr(u"No recent fix. Try again.", u"没有获取到新位置，请重试。"); break;
            case 7: s = tr(u"Fix expired", u"定位已过期"); break;
            default: s = tr(u"Off", u"未开启");
        }
        label(3, u"location", s);
    }
};
APP(DeviceHub)
