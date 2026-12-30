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
// Android sends its selected app language in bits 24..26 of the status word.
// The WinRT sensor probe also formats readings on a worker thread.
static unsigned language;
static const char16_t* ui(const char16_t* en, const char16_t* zh, const char16_t* ja,
                          const char16_t* ko, const char16_t* fr, const char16_t* de) {
    const char16_t* values[] = {en, zh, ja, ko, fr, de};
    return values[__atomic_load_n(&language, __ATOMIC_RELAXED)];
}

static Text bearing(i32 angle) {
    const char16_t* cardinal[] = {ui(u"N", u"北", u"北", u"북", u"N", u"N"), ui(u"NE", u"东北", u"北東", u"북동", u"NE", u"NO"), ui(u"E", u"东", u"東", u"동", u"E", u"O"), ui(u"SE", u"东南", u"南東", u"남동", u"SE", u"SO"),
                                  ui(u"S", u"南", u"南", u"남", u"S", u"S"), ui(u"SW", u"西南", u"南西", u"남서", u"SO", u"SW"), ui(u"W", u"西", u"西", u"서", u"O", u"W"), ui(u"NW", u"西北", u"北西", u"북서", u"NO", u"NW")};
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
        accel(ui(u"Accel", u"加速度", u"加速度", u"가속도", u"Accél.", u"Beschl."), ask(statics<IAccelerometerStatics>(a), &IAccelerometerStatics::GetDefault));
        if (auto s = ask(statics<IGyrometerStatics>(u"Windows.Devices.Sensors.Gyrometer"), &IGyrometerStatics::GetDefault)) {
            auto r = ask(s, &IGyrometer::GetCurrentReading);
            if (r) add(ui(u"Gyro", u"陀螺仪", u"ジャイロ", u"자이로", u"Gyro", u"Gyro"), num(ask(r,&IGyrometerReading::get_AngularVelocityX)) + u"   " +
                num(ask(r,&IGyrometerReading::get_AngularVelocityY)) + u"   " +
                num(ask(r,&IGyrometerReading::get_AngularVelocityZ)) + u" °/s");
        }
        if (auto s = ask(statics<IMagnetometerStatics>(u"Windows.Devices.Sensors.Magnetometer"), &IMagnetometerStatics::GetDefault)) {
            auto r = ask(s, &IMagnetometer::GetCurrentReading);
            if (r) add(ui(u"Field", u"磁场", u"磁場", u"자기장", u"Champ", u"Magnetfeld"), num(ask(r,&IMagnetometerReading::get_MagneticFieldX)) + u"   " +
                num(ask(r,&IMagnetometerReading::get_MagneticFieldY)) + u"   " +
                num(ask(r,&IMagnetometerReading::get_MagneticFieldZ)) + u" µT");
        }
        if (auto s = ask(statics<ILightSensorStatics>(u"Windows.Devices.Sensors.LightSensor"), &ILightSensorStatics::GetDefault)) {
            auto r = ask(s, &ILightSensor::GetCurrentReading);
            if (r) add(ui(u"Light", u"光照", u"照度", u"조도", u"Lumière", u"Licht"), num(ask(r,&ILightSensorReading::get_IlluminanceInLux)) + u" lx");
        }
        if (auto s = ask(statics<IOrientationSensorStatics>(u"Windows.Devices.Sensors.OrientationSensor"), &IOrientationSensorStatics::GetDefault)) {
            auto r = ask(s, &IOrientationSensor::GetCurrentReading);
            if (r) if (auto q = ask(r, &IOrientationSensorReading::get_Quaternion))
                add(ui(u"Rotation WXYZ", u"旋转 WXYZ", u"回転 WXYZ", u"회전 WXYZ", u"Rotation WXYZ", u"Drehung WXYZ"), num(ask(q,&ISensorQuaternion::get_W)) + u"   " +
                    num(ask(q,&ISensorQuaternion::get_X)) + u"   " + num(ask(q,&ISensorQuaternion::get_Y)) + u"   " +
                    num(ask(q,&ISensorQuaternion::get_Z)));
        }
        if (auto s = ask(statics<IInclinometerStatics>(u"Windows.Devices.Sensors.Inclinometer"), &IInclinometerStatics::GetDefault)) {
            auto r = ask(s, &IInclinometer::GetCurrentReading);
            if (r) add(ui(u"Pitch / roll / yaw", u"俯仰 / 横滚 / 偏航", u"ピッチ / ロール / ヨー", u"피치 / 롤 / 요", u"Tangage / roulis / lacet", u"Nicken / Rollen / Gieren"), num(ask(r, &IInclinometerReading::get_PitchDegrees)) +
                u"° / " + num(ask(r, &IInclinometerReading::get_RollDegrees)) + u"° / " +
                num(ask(r, &IInclinometerReading::get_YawDegrees)) + u"°");
        }
        if (auto s = ask(statics<ICompassStatics>(u"Windows.Devices.Sensors.Compass"), &ICompassStatics::GetDefault)) {
            auto r = ask(s, &ICompass::GetCurrentReading);
            if (r) {
                double heading = ask(r, &ICompassReading::get_HeadingMagneticNorth);
                if (heading >= 0 && heading <= 360)
                    add(ui(u"Magnetic north", u"磁方位角", u"磁北", u"자북", u"Nord magnétique", u"Magnetisch Nord"), bearing((i32)(heading*100 + 0.5) % 36000));
            }
        }
        if (auto s = ask(statics<IBarometerStatics>(u"Windows.Devices.Sensors.Barometer"), &IBarometerStatics::GetDefault)) {
            auto r = ask(s, &IBarometer::GetCurrentReading);
            if (r) add(ui(u"Pressure", u"气压", u"気圧", u"기압", u"Pression", u"Druck"), num(ask(r, &IBarometerReading::get_StationPressureInHectopascals)) + u" hPa");
        }
        auto types = statics<IAccelerometerStatics2>(a);
        accel(ui(u"Linear", u"线性", u"線形加速度", u"선형 가속도", u"Linéaire", u"Linear"), ask(types, &IAccelerometerStatics2::GetDefaultWithAccelerometerReadingType, AccelerometerReadingType::Linear));
        accel(ui(u"Gravity", u"重力", u"重力", u"중력", u"Gravité", u"Schwerkraft"), ask(types, &IAccelerometerStatics2::GetDefaultWithAccelerometerReadingType, AccelerometerReadingType::Gravity));
        const Text id = u"\\\\?\\ROOT#PNTMOTION#0006#{5220dae9-3179-4430-9f90-06266d2a34de}\\0";
        if (auto s = ask(statics<IProximitySensorStatics>(u"Windows.Devices.Sensors.ProximitySensor"), &IProximitySensorStatics::FromId, id.h)) {
            auto r = ask(s, &IProximitySensor::GetCurrentReading);
            if (r) add(ui(u"Proximity", u"接近", u"近接", u"근접", u"Proximité", u"Nähe"), ask(r, &IProximitySensorReading::get_IsDetected) ? ui(u"Near", u"近", u"近い", u"가까움", u"Proche", u"Nah") : ui(u"Far", u"远", u"遠い", u"멀리", u"Loin", u"Fern"));
        }
        if (auto s = ask(statics<ISimpleOrientationSensorStatics>(u"Windows.Devices.Sensors.SimpleOrientationSensor"), &ISimpleOrientationSensorStatics::GetDefault)) {
            SimpleOrientation o{};
            const char16_t* names[] = {ui(u"Upright", u"竖直", u"縦", u"세로", u"Vertical", u"Aufrecht"), ui(u"Left 90°", u"左转 90°", u"左 90°", u"왼쪽 90°", u"Gauche 90°", u"Links 90°"),
                ui(u"Upside down", u"倒置", u"逆さ", u"거꾸로", u"Inversé", u"Kopfstehend"), ui(u"Right 90°", u"右转 90°", u"右 90°", u"오른쪽 90°", u"Droite 90°", u"Rechts 90°"), ui(u"Face up", u"平放朝上", u"上向き", u"위로", u"Face en haut", u"Nach oben"), ui(u"Face down", u"平放朝下", u"下向き", u"아래로", u"Face en bas", u"Nach unten")};
            if (s->GetCurrentOrientation(&o) >= 0 && (u32)o < 6) add(ui(u"Orientation", u"屏幕方向", u"向き", u"방향", u"Orientation", u"Ausrichtung"), names[(u32)o]);
        }
        page.winrtResult = count ? u"Windows · " + Text::of(count) + ui(u" readings", u" 项读数", u" 件", u"개", u" mesures", u" Messwerte") + text :
            Text(ui(u"No Windows readings. Check sensor access in WinDroid settings.", u"无 Windows 读数。请检查 WinDroid 设置中的传感器访问开关。", u"測定値なし。WinDroid でセンサー設定を確認してください。", u"측정값 없음. WinDroid 센서 설정을 확인하세요.", u"Aucune mesure. Vérifiez les capteurs dans WinDroid.", u"Keine Messwerte. Sensorzugriff in WinDroid prüfen."));
        return 0;
    }

    void native_probe() {
        if (!access || winrt) return;
        if (live) live_data(false);
        discard = false;
        expiry = 0;
        winrt = CreateThread(nullptr, 0, windows_sensors, this, 0, nullptr);
        label(5, u"nativeResult", winrt ? ui(u"Reading Windows sensors…", u"正在读取 Windows 传感器…", u"センサーを読み取り中…", u"센서 읽는 중…", u"Lecture des capteurs…", u"Sensoren werden gelesen…") :
            ui(u"Sensor check unavailable", u"传感器检查不可用", u"確認できません", u"확인 불가", u"Test indisponible", u"Test nicht verfügbar"));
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
        write(p.find<ITextBlock>(u"readLabel"), live ? ui(u"Stop", u"停止读取", u"停止", u"중지", u"Arrêter", u"Stopp") : ui(u"Live data", u"实时数据", u"ライブデータ", u"실시간 데이터", u"En direct", u"Live-Daten"));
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
        write(p.find<ITextBlock>(u"readLabel"), ui(u"Live data", u"实时数据", u"ライブデータ", u"실시간 데이터", u"En direct", u"Live-Daten"));
    }

    void compass(bool yes) {
        if (yes != dial) {
            dial = yes;
            show(p.find<IGrid>(u"compass"), yes);
        }
        if (yes) {
            const int azimuth = info[15] >= 0 && info[15] < 36000 ? info[15] : 0;
            label(9, u"reference", info[5] & 512 ? ui(u"True north · estimate", u"真北方位角 · 估算", u"真北 · 推定", u"진북 · 추정", u"Nord vrai estimé", u"Geogr. Nord geschätzt") :
                ui(u"Magnetic heading", u"磁方位角", u"磁気方位", u"자기 방위", u"Cap magnétique", u"Magnetkurs"));
            set(p.find<IRotateTransform>(u"needle"), &IRotateTransform::put_Angle, -azimuth / 100.0);
            label(6, u"heading", bearing(azimuth));
            label(7, u"tilt", ui(u"Tilt  ", u"倾角  ", u"傾き  ", u"기울기  ", u"Inclinaison  ", u"Neigung  ") + decimal(info[16]) + u"° / " + decimal(info[17]) + u"°");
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

    unsigned displayedLanguage = ~0u;

    Page start() override {
        displayedLanguage = ~0u;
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
            label(4, u"result", test ? ui(u"Contacting www.microsoft.com…", u"正在连接 www.microsoft.com…", u"www.microsoft.com に接続中…", u"www.microsoft.com 연결 중…", u"Connexion à www.microsoft.com…", u"Verbindung mit www.microsoft.com…") :
                                      ui(u"Cannot start the check", u"无法启动测试", u"テスト開始失敗", u"테스트 시작 실패", u"Test impossible", u"Teststart fehlgeschlagen"));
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
            label(2, u"motion", ui(u"Stopped", u"已停止", u"停止済み", u"중지됨", u"Arrêté", u"Gestoppt"));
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
                if (networkExpiry) label(4, u"result", code >= 100000 ? ui(u"WinHTTP error ", u"WinHTTP 错误 ", u"WinHTTP エラー ", u"WinHTTP 오류 ", u"Erreur WinHTTP ", u"WinHTTP-Fehler ") + Text::of(code - 100000) :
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
                    label(5, u"nativeResult", status ? Text(ui(u"Unavailable", u"不可用", u"利用不可", u"사용 불가", u"Indisponible", u"Nicht verfügbar")) : winrtResult);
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
            label(1, u"net", ui(u"Storage unavailable · ", u"存储不可用 · ", u"ストレージ利用不可 · ", u"저장소 사용 불가 · ", u"Stockage indisponible · ", u"Speicher nicht verfügbar · ") + Text::of(e));
            return;
        }
        if ((command && (!WriteFile(device, &command, sizeof command, &bytes, nullptr) || bytes != sizeof command)) ||
            !ReadFile(device, info, sizeof info, &bytes, nullptr) || bytes != sizeof info) {
            auto e = GetLastError();
            sensor_access(false);
            label(1, u"net", ui(u"Phone unavailable · ", u"设备未连接 · ", u"端末に接続不可 · ", u"휴대전화 연결 불가 · ", u"Téléphone indisponible · ", u"Telefon nicht verfügbar · ") + Text::of(e) + u" / " + Text::of(bytes));
            return;
        }
        if (command == 4) return;
        if (info[0] != 1) {
            sensor_access(false);
            label(1, u"net", ui(u"Waiting for the phone…", u"正在等待手机…", u"端末を待機中…", u"휴대전화 대기 중…", u"En attente du téléphone…", u"Warten auf Telefon…"));
            label(2, u"motion", Text());
            location();
            compass(false);
            return;
        }
        const int f = info[1];
        unsigned selected = (f >> 24) & 7;
        if (selected >= 6) selected = 0;
        if (selected != displayedLanguage) {
            displayedLanguage = selected;
            __atomic_store_n(&language, selected, __ATOMIC_RELAXED);
            write(p.find<ITextBlock>(u"titleLabel"), ui(u"Device+", u"设备+", u"デバイス+", u"기기+", u"Appareil+", u"Gerät+"));
            write(p.find<ITextBlock>(u"networkTitle"), ui(u"Network", u"网络", u"ネットワーク", u"네트워크", u"Réseau", u"Netzwerk"));
            write(p.find<ITextBlock>(u"connectLabel"), ui(u"Wi-Fi", u"选择网络", u"Wi-Fi", u"Wi-Fi", u"Wi-Fi", u"WLAN"));
            write(p.find<ITextBlock>(u"checkLabel"), ui(u"Test HTTPS", u"测试 HTTPS", u"HTTPS テスト", u"HTTPS 테스트", u"Test HTTPS", u"HTTPS-Test"));
            write(p.find<ITextBlock>(u"locationTitle"), ui(u"Location", u"定位", u"位置情報", u"위치", u"Position", u"Standort"));
            write(p.find<ITextBlock>(u"privacyLabel"), ui(u"One fix lets Live data estimate true north for 30 s. Coordinates stay on Android and are never saved or shown by Device+.", u"单次定位后，实时数据可估算真北方向，最长 30 秒。仅限前台，坐标不传入 Windows，也不保存或显示。", u"1 回の測位で最長 30 秒間、真北を推定します。座標は Android 内に留まり、保存・表示されません。", u"위치 확인 후 최대 30초간 진북을 추정합니다. 좌표는 Android에만 남고 저장하거나 표시하지 않습니다.", u"Une position permet d’estimer le nord vrai pendant 30 s. Les coordonnées restent sur Android, sans affichage ni enregistrement.", u"Eine Ortung erlaubt 30 Sekunden lang die Schätzung von geografisch Nord. Koordinaten bleiben auf Android und werden weder gespeichert noch angezeigt."));
            write(p.find<ITextBlock>(u"sensorTitle"), ui(u"Sensors", u"传感器", u"センサー", u"센서", u"Capteurs", u"Sensoren"));
            write(p.find<ITextBlock>(u"nativeLabel"), ui(u"Read Windows", u"读取 Windows", u"Windows を確認", u"Windows 확인", u"Test Windows", u"Windows-Test"));
            write(p.find<ITextBlock>(u"readLabel"), live ? ui(u"Stop", u"停止读取", u"停止", u"중지", u"Arrêter", u"Stopp") : ui(u"Live data", u"实时数据", u"ライブデータ", u"실시간 데이터", u"En direct", u"Live-Daten"));
        }
        const int percent = ((f >> 16) & 127) - 1;
        const auto title = (f & (1 << 23)) ? ui(u"Charging ", u"充电中 ", u"充電中 ", u"충전 중 ", u"Charge ", u"Lädt ") : ui(u"Battery ", u"电量 ", u"電池 ", u"배터리 ", u"Batterie ", u"Akku ");
        label(8, u"battery", percent >= 0 && percent <= 100 ? title + Text::of(percent) + u"%" : Text());
        label(0, u"rate", mode + u"  ·  Android " + Text::of(info[2]) + u" Hz");
        const char16_t* links[] = {ui(u"Offline", u"未连接", u"オフライン", u"오프라인", u"Hors ligne", u"Offline"), u"Wi-Fi", ui(u"Mobile data", u"移动数据", u"モバイルデータ", u"모바일 데이터", u"Données mobiles", u"Mobile Daten"),
            ui(u"Ethernet", u"以太网", u"イーサネット", u"이더넷", u"Ethernet", u"Ethernet"), ui(u"Other", u"其他网络", u"その他", u"기타", u"Autre", u"Andere")};
        Text net = links[(f & 7) > 4 ? 4 : f & 7];
        if (f & 8) net += u" · VPN";
        if (f & 7) net += f & 64 ? ui(u" · Blocked", u" · 受限", u" · ブロック中", u" · 차단됨", u" · Bloqué", u" · Gesperrt") : f & 128 ? ui(u" · Sign in", u" · 需登录", u" · ログイン必須", u" · 로그인 필요", u" · Connexion requise", u" · Anmeldung nötig") :
            f & 16 ? ui(u" · Online", u" · 互联网可用", u" · オンライン", u" · 온라인", u" · En ligne", u" · Online") : ui(u" · Unverified", u" · 未验证", u" · 未確認", u" · 미확인", u" · Non vérifié", u" · Ungeprüft");
        if (f & 32) net += ui(u" · Metered", u" · 按流量计费", u" · 従量制", u" · 데이터 요금제", u" · Limité", u" · Getaktet");
        if (f & 256) net += ui(u" · Private DNS", u" · 私人 DNS", u" · プライベート DNS", u" · 비공개 DNS", u" · DNS privé", u" · Privates DNS");
        if (f & 7) net += (f & 512) && (f & 7) == 1 ? ui(u"\nWindows · Wi-Fi", u"\nWindows · 无线网卡", u"\nWindows · Wi-Fi", u"\nWindows · Wi-Fi", u"\nWindows · Wi-Fi", u"\nWindows · WLAN") :
            ui(u"\nWindows · Virtual Ethernet", u"\nWindows · 虚拟以太网", u"\nWindows · 仮想イーサネット", u"\nWindows · 가상 이더넷", u"\nWindows · Ethernet virtuel", u"\nWindows · Virtuelles Ethernet");
        label(1, u"net", net);
        motion();
        location();
    }

    void motion() {
        sensor_access(info[4] >= 0);
        if (!access) {
            label(2, u"motion", ui(u"Sensor access is off. Enable it in WinDroid settings and restart Windows.", u"传感器访问已关闭。可在 WinDroid 设置中开启，然后重启 Windows。", u"WinDroid の設定でセンサーを有効にし、Windows を再起動してください。", u"WinDroid 설정에서 센서를 켜고 Windows를 다시 시작하세요.", u"Activez les capteurs dans WinDroid et redémarrez Windows.", u"Sensorzugriff in WinDroid aktivieren und Windows neu starten."));
            return;
        }
        int available = 0;
        for (int i = 0; i < 9; ++i) if (info[4] & (1 << i)) ++available;
        compass(live && (info[5] & 8));
        Text text = ui(u"Phone · ", u"手机 · ", u"端末 · ", u"휴대전화 · ", u"Téléphone · ", u"Telefon · ") + Text::of(available) + ui(u" available", u" 类可用", u" 種類利用可能", u"종 사용 가능", u" disponibles", u" verfügbar");
        if (!live) text += ui(u" · Live data off", u" · 实时数据已关闭", u" · ライブ停止中", u" · 실시간 꺼짐", u" · Direct désactivé", u" · Live-Daten aus");
        else {
            text += info[31] < 0 ? ui(u" · Waiting", u" · 等待数据", u" · 待機中", u" · 대기 중", u" · En attente", u" · Warten") : ui(u" · ", u" · ", u" · ", u" · ", u" · ", u" · ") + Text::of(info[31]) + ui(u" ms ago", u" 毫秒前", u" ミリ秒前", u" ms 전", u" ms écoulées", u" ms alt");
            auto vector = [&](int bit, int i, const char16_t* title, const char16_t* unit, int scale = 100) {
                if (!(info[5] & (1 << bit))) return;
                text += u"\n" + Text(title) + u"  " + decimal(info[i], scale) + u"   " + decimal(info[i+1], scale) +
                    u"   " + decimal(info[i+2], scale) + u" " + unit;
            };
            vector(0, 6, ui(u"Accel", u"加速度", u"加速度", u"가속도", u"Accél.", u"Beschl."), u"m/s²");
            vector(1, 9, ui(u"Gyro", u"陀螺仪", u"ジャイロ", u"자이로", u"Gyro", u"Gyro"), u"rad/s", 1000);
            vector(2, 12, ui(u"Field", u"磁场", u"磁場", u"자기장", u"Champ", u"Magnetfeld"), u"µT");
            vector(7, 21, ui(u"Linear", u"线性", u"線形加速度", u"선형 가속도", u"Linéaire", u"Linear"), u"m/s²");
            vector(8, 24, ui(u"Gravity", u"重力", u"重力", u"중력", u"Gravité", u"Schwerkraft"), u"m/s²");
            if (info[5] & 16) text += ui(u"\nLight  ", u"\n光照  ", u"\n照度  ", u"\n조도  ", u"\nLumière  ", u"\nLicht  ") + Text::of(info[18]) + u" lx";
            if (info[5] & 32) text += ui(u"\nPressure  ", u"\n气压  ", u"\n気圧  ", u"\n기압  ", u"\nPression  ", u"\nDruck  ") + decimal(info[19], 10) + u" hPa";
            if (info[5] & 64) text += ui(u"\nProximity  ", u"\n接近  ", u"\n近接  ", u"\n근접  ", u"\nProximité  ", u"\nNähe  ") + decimal(info[20], 10) + u" cm";
        }
        label(2, u"motion", text);
    }

    void location() {
        Text s;
        label(10, u"locateLabel", info[27] == 1 ? ui(u"Cancel", u"取消", u"キャンセル", u"취소", u"Annuler", u"Abbrechen") :
            info[27] == 2 ? ui(u"Clear fix", u"清除定位", u"測位結果を消去", u"위치 지우기", u"Effacer", u"Löschen") : ui(u"Locate once", u"单次定位", u"1 回測位", u"한 번 찾기", u"Localiser", u"Einmal orten"));
        switch (info[27]) {
            case 1: s = ui(u"Locating…", u"正在定位…", u"測位中…", u"위치 확인 중…", u"Localisation…", u"Ortung…"); break;
            case 2:
                s = ui(u"Fix · ±", u"定位成功 · ±", u"測位 · ±", u"위치 · ±", u"Position · ±", u"Position · ±") + Text::of(info[28]) + u" m · " + Text::of(info[29]) + ui(u" s ago", u" 秒前", u" 秒前", u"초 전", u" s écoulées", u" s alt");
                if (info[30] >= 0) s += u" · " + decimal(info[30]) + u" m/s";
                break;
            case 3: s = ui(u"Location permission denied", u"未获得定位授权", u"位置情報が拒否されました", u"위치 권한 거부됨", u"Localisation refusée", u"Ortung abgelehnt"); break;
            case 4: s = ui(u"Android location is off", u"Android 定位已关闭", u"Android の位置情報がオフです", u"Android 위치 꺼짐", u"Localisation Android désactivée", u"Android-Ortung aus"); break;
            case 5: s = ui(u"No provider available", u"没有可用的定位服务", u"測位サービスなし", u"위치 서비스 없음", u"Aucun service disponible", u"Kein Dienst verfügbar"); break;
            case 6: s = ui(u"No recent fix. Try again.", u"没有获取到新位置，请重试。", u"測位できません。再試行してください。", u"위치 없음. 다시 시도하세요.", u"Aucune position récente. Réessayez.", u"Keine aktuelle Position. Erneut versuchen."); break;
            case 7: s = ui(u"Fix expired", u"定位已过期", u"有効期限切れ", u"위치 만료", u"Position expirée", u"Position abgelaufen"); break;
            default: s = ui(u"Off", u"未开启", u"オフ", u"꺼짐", u"Désactivé", u"Aus");
        }
        label(3, u"location", s);
    }
};
APP(DeviceHub)
