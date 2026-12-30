# Security

## What to expect

Windows' programs run with the rights of the Android app that hosts them, and nothing more: Android's sandbox is the boundary.
A Windows camera request can prompt for Android camera permission. Device+ can request a single location fix
while the app is in the foreground. WinDroid uses the fix to estimate true north. It does not store, display, log or send coordinates
to the Windows guest. The guest sees a generic Wi-Fi name. Android handles Wi-Fi selection.

Motion and environmental sensor sharing is optional and retains previous defaults on the original test device. Programs running inside Windows
can retain samples they receive. Switch off Windows sensor access under Phone and connections to revoke it.
Android's Files app can access the Windows folders through WinDroid's document provider.

Inside, the boundaries of Windows are only partly there:

- Apps cannot change `C:\Windows` and `C:\Programs`, and protected processes, tokens and capabilities are kept and checked. But the
  processes share memory with the kernel's state, so a program that means harm and avoids the kernel's system calls gets past all of
  it. An app container is no protection against such a program.
- Rights on registry keys are not checked yet.
- Windows' developer mode is on, so packages install without a signature that anybody vouches for.
- All installations have the same machine identity and the same boot key.
- Windows 10 Mobile has had no security updates for years, its browser engine included.

So do not sign in to accounts, type passwords, open pages or install packages that you do not trust.

## Reporting

Keep sensitive details private. If GitHub offers *Report a vulnerability* on this repository's Security page,
use it. Otherwise ask the maintainer for a private contact channel before sharing any technical details.
Never attach private system drives, signing keys, location data or unredacted device logs.

Reports of the following issues are particularly helpful.

- A Windows program obtains rights beyond those of its Android host.
- Another Android app accesses WinDroid programs or files without user consent.
- The unpacker (`crates/w10m-pack`) writes outside its destination directory.

The limitations above also apply to this independent edition. Please include the affected commit or version in a private report.
