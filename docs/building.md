# Building

See the phone edition's [build instructions](build-120hz.md) or [中文构建说明](build-120hz.zh-CN.md) for a fresh checkout on Windows, Linux or macOS.

## Additional Gradle properties

The defaults build the phone package without a Windows image. Paths are relative to the repository root.

| Property | Meaning |
| --- | --- |
| `w10m.pack` | Empty by default. Never distribute an APK containing a private Windows pack. |
| `w10m.kernel` | Directory with both `pocketnt` and `pntgpu`. Defaults to `work/build/kernel`. |
| `w10m.suffix` | Adds a package suffix for parallel testing. This changes the ID and disables the PLK110 hardware profile. |
| `w10m.build` | Override the build output folder. |

## Tests

```
for c in crates/*/; do cargo test --locked --manifest-path "$c/Cargo.toml"; done     # no device
kernel/tests/run.sh                                                                  # an Android device and a drive of Windows
```

`kernel/tests/run.sh` runs small Windows programs on the kernel and compares what they print with `kernel/tests/expected`. Its head and
that of `kernel/scripts/vm.sh` say how the device is prepared.

## Signing and CI

Local Gradle builds use the developer's own debug identity. Protect it to preserve the ability to update an installation. The signing lineage and release scripts from upstream do not provide an update key for this edition.

- [Android](../.github/workflows/apk.yml) builds the kernel, GPU helper and phone APK and checks its contents. It leaves no public APK or automatic update feed.
- [Tests](../.github/workflows/test.yml) runs Rust unit tests, checks scripts and source files, verifies the overlay and reproduces the benchmark report on both standard and Windows-style checkouts.
