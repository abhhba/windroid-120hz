// The kernel's power manager (power.cpp).
#pragma once
#include "../nt.hpp"

namespace pn {

// When the states of wnf.cpp are there. The session's first process does it.
void power_init();
// The phone's battery, for the session's host. Below 0 percent: there is none.
void power_battery(i32 percent, bool plugged, bool charging);
// Return the last Android report. A negative percentage means no battery is known.
i32 power_charge(bool& charging);
// What the Power service sends to \PowerPort.
void power_message(u64 data, u32 size);

}  // namespace pn
