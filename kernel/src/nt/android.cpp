#include "android.hpp"

#include <sys/stat.h>

#include <algorithm>
#include <cstring>
#include <string>

#include "../boot.hpp"
#include "../fs.hpp"
#include "../phone.hpp"
#include "../thread.hpp"
#include "../win32k/host.hpp"
#include "power.hpp"
#include "security.hpp"
#include "wifi.hpp"

namespace pn {

// Device+ uses a private mailbox in ApplicationData.LocalFolder. Its file is opened
// through the normal ACL and sharing checks. Readings reside only in session memory.
bool device_hub() {
    static const bool hub = [] {
        auto path = upcase(process().image_path);
        if (path.starts_with(u"\\??\\")) path.erase(0, 4);
        return path == u"C:\\PROGRAMS\\W10M\\W10M.DEVICE\\DEVICEHUB.EXE";
    }();
    return hub;
}

NTSTATUS hub_write(u64 in, u32 in_len) {
    if (!device_hub()) return st::ACCESS_DENIED;
    if (in_len != sizeof(u32) || !in) return st::INVALID_PARAMETER;
    const auto command = *gp<u32>(in);
    constexpr const char* commands[] = {"", "H watch", "H motion", "H locate", "H stop", "H network", "H forget"};
    if (command >= std::size(commands)) return st::INVALID_PARAMETER;
    if (command && !win32k::tell_display(commands[command])) return 0xC00000A3;  // DEVICE_NOT_READY
    return st::SUCCESS;
}

NTSTATUS hub_read(u64 out, u32 out_len) {
    if (!device_hub()) return st::ACCESS_DENIED;
    if (!out || out_len != sizeof(phone().sample)) return st::INVALID_PARAMETER;
    decltype(phone().sample) data{};
    {
        win32k::UserGuard g;
        auto& p = phone();
        if (p.sampled_at && interrupt_time_100ns() - p.sampled_at < 25'000'000) data = p.sample;
    }
    if (has_wifi_adapter()) data[1] |= 1024;
    if (wifi_joined()) data[1] |= 512;
    // Pack the live power report above the network flags. Zero means no report.
    bool charging;
    const auto percent = power_charge(charging);
    if (percent >= 0) data[1] |= ((percent + 1) << 16) | (charging ? 1 << 23 : 0);
    data[3] = static_cast<i32>(phone().network.load());  // invalidate tests on a route or adapter change
    std::memcpy(gp<void>(out), data.data(), sizeof data);
    return st::SUCCESS;
}

NTSTATUS android_ioctl(u32 code, u64 in, u32 in_len) {
    if (code != 0x222000) return st::INVALID_DEVICE_REQUEST;
    const std::u16string text(gp<char16_t>(in), in_len / 2);
    const size_t tab = text.find(u'\t');
    if (tab == std::u16string::npos) return st::INVALID_PARAMETER;
    const std::u16string verb = text.substr(0, tab);
    std::string what = narrow(text.substr(tab + 1));
    if (verb != u"open" && verb != u"share") return st::INVALID_PARAMETER;
    if (what.compare(0, 7, "http://") != 0 && what.compare(0, 8, "https://") != 0) {
        ResolvedPath rp;
        NTSTATUS s = resolve_nt_path(dos_to_nt(text.substr(tab + 1)), rp);
        if (!nt_success(s)) return s;
        struct stat sb;
        if (!rp.exists || stat(rp.host.c_str(), &sb) != 0) return st::OBJECT_NAME_NOT_FOUND;
        if (!S_ISREG(sb.st_mode)) return st::FILE_IS_A_DIRECTORY;
        // Android's program reads it in the caller's place, who must be allowed to.
        if (u32 access = 0x80000000 /*GENERIC_READ*/; !nt_success(s = may_open_file(rp.host, false, access))) return s;
        what = rp.host;
    }
    if (std::any_of(what.begin(), what.end(), [](char c) { return c == '\n'; })) return st::INVALID_PARAMETER;
    return win32k::tell_display(narrow(verb) + " " + what) ? st::SUCCESS : 0xC00000A3 /* STATUS_DEVICE_NOT_READY */;
}

}  // namespace pn
