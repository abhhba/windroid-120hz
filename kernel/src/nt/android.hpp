// \Device\PntAndroid, by which our shell hands files to Android's programs.
#pragma once
#include "../nt.hpp"

namespace pn {

// The input is "open" or "share", a tab, and a Windows path or an address, in UTF-16. A file must be one that the caller may
// read.
NTSTATUS android_ioctl(u32 code, u64 in, u32 in_len);

bool device_hub();
NTSTATUS hub_write(u64 in, u32 in_len);
NTSTATUS hub_read(u64 out, u32 out_len);

}  // namespace pn
