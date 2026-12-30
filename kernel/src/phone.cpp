#include "phone.hpp"

#include <cstdio>
#include <cstring>
#include <charconv>

#include "boot.hpp"
#include "log.hpp"
#include "nt/power.hpp"
#include "nt/motion.hpp"
#include "nt/wifi.hpp"

namespace pn {

bool phone_line(const std::string& line) {
    if (line.size() < 2 || line[1] != ' ') return false;
    const char* text = line.c_str() + 2;
    Phone& p = phone();
    switch (line[0]) {
        case 'M':
            motion_line(line);
            return true;
        case 'H': {
            // Exactly 32 signed decimal fields. A missing field invalidates the entire update.
            // Do not let samples reach the general device log below.
            decltype(p.sample) next{};
            if (line == "H clear") {
                win32k::UserGuard g;
                p.sample = {};
                p.sampled_at = 0;
                return true;
            }
            const char* end = line.data() + line.size();
            for (auto& item : next) {
                const auto got = std::from_chars(text, end, item);
                if (got.ec != std::errc{} || (got.ptr != end && *got.ptr != ' ')) return true;
                text = got.ptr == end ? end : got.ptr + 1;
            }
            if (text != end || next[0] != 1) return true;
            win32k::UserGuard g;
            p.sample = next;
            p.sampled_at = interrupt_time_100ns();
            return true;
        }
        case 'B': {
            i32 percent, plugged, charging;
            if (std::sscanf(text, "%d %d %d", &percent, &plugged, &charging) == 3) power_battery(percent, plugged, charging);
            return true;
        }
        case 'N': {
            win32k::UserGuard g;
            if (line.size() - 2 >= sizeof p.network_line || std::strcmp(p.network_line, text) == 0) return true;
            std::strcpy(p.network_line, text);
            ++p.network;
            break;
        }
        case 'Z': {
            win32k::UserGuard g;
            if (line.size() - 2 >= sizeof p.place) return true;
            std::strcpy(p.place, text);
            ++p.zone;
            break;
        }
        case 'W':  // it logs what may be said of it
            if (wifi_line(text)) p.changed.notify_all();
            return true;
        default: return false;
    }
    PN_INFO("[phone] %s", line.c_str());
    p.changed.notify_all();
    return true;
}

}  // namespace pn
