// The mode and the GDI device caps must agree, including when POCKETNT_REFRESH_HZ is absent.
// link: KernelBase.dll MinUser.dll gdi32.dll
#include "test.h"

IMPORT int EnumDisplaySettingsW(const u16*, u32, void*);
IMPORT HANDLE GetDC(HANDLE);
IMPORT int GetDeviceCaps(HANDLE, int);
IMPORT int ReleaseDC(HANDLE, HANDLE);

void start(void) {
    u32 dm[55] = {0};
    dm[0x44 / 4] = sizeof dm;
    if (!EnumDisplaySettingsW(0, 0xffffffff, dm)) {
        say("no display mode, error %d\n", GetLastError());
        ExitProcess(1);
    }
    HANDLE dc = GetDC(0);
    u32 gdi = dc ? (u32)GetDeviceCaps(dc, 116) : 0, hz = dm[0xb8 / 4];
    if (dc) ReleaseDC(0, dc);
    say("display %dx%d, mode %d Hz, VREFRESH %d Hz\n", dm[0xac / 4], dm[0xb0 / 4], hz, gdi);
    ExitProcess(!gdi || gdi != hz || !(hz == 60 || hz == 90 || hz == 120));
}
