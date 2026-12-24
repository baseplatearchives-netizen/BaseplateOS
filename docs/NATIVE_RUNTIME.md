# Native Linux Runtime Integration

## Why native packaging is separate

The Debian installer creates a filesystem, not a virtual machine. Android supplies the Linux kernel. Debian ARM64 commands need an Android-compatible userspace tracer/runtime to execute without root.

The selected runtime is the Termux-maintained PRoot fork. BaseplateOS consumes the official ARM64 Termux packages rather than silently substituting an unrelated PRoot build.

## Pinned runtime set

See `scripts/proot/runtime.lock.json` for the package versions and upstream sources.

| Package | Version | Purpose | License declared by upstream package |
|---|---:|---|---|
| `proot` | 5.1.107.105 | Linux userspace tracing / path translation | GPL-2.0 |
| `libtalloc` | 2.6.0 | PRoot memory allocation dependency | GPL-3.0 |
| `libandroid-shmem` | 0.7 | Android System V shared-memory compatibility | BSD-3-Clause |

The Termux PRoot package recipe identifies the PRoot fork, its Android-specific build flags, the unbundled loader, and the two runtime dependencies:
- https://github.com/termux/proot/tree/v5.1.107.105
- https://github.com/termux/termux-packages/blob/master/packages/proot/build.sh
- https://github.com/termux/termux-packages/blob/master/packages/libtalloc/build.sh
- https://github.com/termux/termux-packages/blob/master/packages/libandroid-shmem/build.sh

## Reproducible preparation

Run on a Linux development machine or CI runner with Bash, curl, Python 3, dpkg-deb, readelf, patchelf, gpgv, xz and sha256sum:

```bash
bash scripts/proot/fetch-termux-engine.sh
```

The script:
1. Reads the pinned package versions from `runtime.lock.json`.
2. Downloads the official Termux ARM64 package index over HTTPS.
3. Selects the exact pinned versions and reads each package's filename, size and SHA-256 from that index.
4. Downloads the three packages and checks the downloaded size and SHA-256 before extracting them.
5. Extracts the PRoot executable, its ARM64 loader and both runtime libraries.
6. Makes the package's versioned talloc dependency resolvable under the Android native-library filename.
7. Verifies all four extracted ELF files are AArch64.
8. Copies the package-provided copyright notices into app assets.
9. Writes a provenance manifest to `app/build/proot-runtime/provenance.json`.

The package checksum is taken from the same official HTTPS repository index as the package. This detects transfer corruption and a package/index mismatch; it is not an independent signature verification of the repository metadata. Signed repository metadata verification remains a hardening task before public release.

Generated native files go to:

```text
app/src/main/jniLibs/arm64-v8a/
  libproot.so
  libproot-loader.so
  libtalloc.so
  libandroid-shmem.so
```

They are ignored by Git and are not committed as binary files. Android Gradle packaging extracts them into `ApplicationInfo.nativeLibraryDir`.

## Android execution rules

- Do not copy PRoot executables into app-writable `filesDir` and try to execute them there. Modern Android devices may mount writable app-data paths without executable permission.
- Execute the PRoot binary and its loader from `nativeLibraryDir`.
- Set `PROOT_LOADER` to the packaged loader path.
- Set `LD_LIBRARY_PATH` to `nativeLibraryDir` so PRoot can resolve its packaged dependencies.
- Keep the Debian rootfs in app-private writable storage.
- Do not request Android root access.
- BaseplateOS initially targets a pure ARM64 Debian userspace. It does not bundle a 32-bit guest loader or promise 32-bit compatibility.

## Process supervision

Terminal and App Center use one shared command runner. It reserves a single process slot, caps captured output, applies a per-command timeout and exposes a cancellation request for the tracked PRoot process. A process lease is reserved before process creation so a cancellation request cannot be lost while `ProcessBuilder` is starting.

The current implementation terminates the tracked PRoot process. It has not yet proven that all guest descendants are cleaned up on every Android version or OEM build. Do not treat this as a complete process-group/PTY implementation, and do not claim that it can terminate arbitrary Android apps. Physical-device process-tree tests remain required.

## Runtime checks

Before enabling terminal and package operations, BaseplateOS checks for:
- `libproot.so`
- `libproot-loader.so`
- `libtalloc.so`
- `libandroid-shmem.so`
- a validated Debian root filesystem at `files/baseplate/rootfs`

The command runner uses a clean host environment, sets the native loader paths, then starts a non-interactive shell inside Debian. It has bounded command length, a maximum execution timeout and a capped output buffer.

## Remaining validation

The build pipeline checks the runtime package index and ELF architecture, and compiles Kotlin/JVM tests without packaging an APK. These checks do not replace physical-device testing.

Still required:
1. Verify package repository metadata signatures, not just package hashes from its HTTPS index.
2. Validate PRoot process creation and loader execution on real ARM64 Android devices.
3. Check the Debian bootstrap and basic commands on Android 13, 14 and 15.
4. Run longer-lived processes and verify clean termination when BaseplateOS stops.
5. Add a real PTY for interactive shells, readline and full-screen terminal programs.
6. Add APT transaction progress, cancellation and recovery.
7. Add a display server and input bridge before promising graphical Linux applications.
8. Test GPU and game compatibility per device.

## Graphics and games

PRoot does not provide a graphical desktop or GPU acceleration by itself. A separate display server and input bridge are required. Game compatibility also depends on CPU architecture, graphics API, Android driver, memory use, input handling and any compatibility layer. BaseplateOS will report only compatibility that has actually been verified.
