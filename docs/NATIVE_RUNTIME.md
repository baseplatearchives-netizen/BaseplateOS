# Native Linux Runtime Integration

## Why native packaging is separate

The Debian installer creates a filesystem, not a virtual machine. Android supplies the kernel. Debian ARM64 programs need an Android-compatible userspace tracer to run without Android root access.

The selected command runtime is the Termux-maintained PRoot fork. BaseplateOS consumes its official ARM64 packages rather than silently substituting an unrelated build.

## Pinned runtime set

See `scripts/proot/runtime.lock.json` for the package versions, upstream locations and pinned signing keys.

| Package | Version | Purpose | License |
|---|---:|---|---|
| `proot` | 5.1.107.105 | Linux userspace path translation and tracing | GPL-2.0 |
| `libtalloc` | 2.6.0 | PRoot memory allocation dependency | GPL-3.0 |
| `libandroid-shmem` | 0.7 | Android shared-memory compatibility | BSD-3-Clause |
| `terminal-view` | 0.118.0 | Android terminal drawing, input and gestures | Apache-2.0 upstream exception |
| `terminal-emulator` | 0.118.0 | ANSI/VT terminal state and PTY session | Apache-2.0 upstream exception |

The Termux PRoot package recipe identifies the fork, Android build flags, external loader and runtime dependencies:
- https://github.com/termux/proot/tree/v5.1.107.105
- https://github.com/termux/termux-packages/blob/718b6a7479d8961fc3f9fc444b29a996fbe460af/packages/proot/build.sh
- https://github.com/termux/termux-packages/blob/master/packages/libtalloc/build.sh
- https://github.com/termux/termux-packages/blob/master/packages/libandroid-shmem/build.sh

The terminal-view and terminal-emulator modules are imported through the published Termux library artifact. The Termux repository license identifies these modules as an Apache-2.0 exception; BaseplateOS does not import the GPL-only Termux app or termux-shared modules. See the third-party notices in app assets.

## Reproducible PRoot preparation

Run on a Linux development machine or CI runner with Bash, curl, Python 3, dpkg-deb, readelf, patchelf, gpgv, xz and sha256sum:

```bash
bash scripts/proot/fetch-termux-engine.sh
```

The script:
1. Reads package versions and pinned Termux keyring metadata from `runtime.lock.json`.
2. Downloads the official Termux keyring files from the pinned `termux/termux-packages` source commit.
3. Verifies each keyring file against its pinned Git blob object ID.
4. Downloads `InRelease` and verifies its OpenPGP signature with `gpgv` using only those pinned Termux keys.
5. Extracts the clear-signed `Release` payload only after signature verification succeeds.
6. Downloads the ARM64 `Packages` index and verifies size and SHA-256 against the signed `Release` metadata.
7. Reads pinned package filenames, sizes and SHA-256 values from that authenticated index.
8. Downloads and verifies the three native packages before extraction.
9. Extracts PRoot, its ARM64 loader, talloc and Android shared-memory library.
10. Verifies all extracted ELF files are AArch64.
11. Copies package-provided copyright notices into app assets and writes build provenance.

This separates repository authentication from transfer checks: the pinned keyring authenticates `InRelease`; the signed Release authenticates the package index; the authenticated package index authenticates the package archives. The pinned keyring requires review and rotation when upstream signing keys change.

Generated native PRoot files go to:

```text
app/src/main/jniLibs/arm64-v8a/
  libproot.so
  libproot-loader.so
  libtalloc.so
  libandroid-shmem.so
```

They are ignored by Git and are not committed as binary files. Android Gradle packaging extracts them into `ApplicationInfo.nativeLibraryDir`.

## Android execution rules

- Execute the PRoot binary and its loader from `nativeLibraryDir`; do not copy executables into writable app data.
- Set `PROOT_LOADER` to the packaged loader path.
- Set `LD_LIBRARY_PATH` to `nativeLibraryDir`.
- Keep Debian rootfs and temporary files in app-private writable storage.
- Do not request Android root access.
- BaseplateOS targets a pure ARM64 Debian userspace. It does not bundle a 32-bit guest loader or promise 32-bit compatibility.

## Interactive PTY terminal

The interactive shell uses Termux's Apache-2.0-exception `terminal-view` and `terminal-emulator` libraries. The terminal emulator creates a real pseudo-terminal (PTY) with its native helper; BaseplateOS starts PRoot as the PTY child and runs an interactive Debian `/bin/sh`.

The Android view supplies:
- terminal escape-sequence emulation and scrollback
- automatic row/column resize
- Android soft-keyboard and hardware-key input
- Ctrl/Alt modifier toggles and quick control-key actions
- a persistent shell session while the user navigates between BaseplateOS sections

The PTY is a real interactive shell, unlike the bounded one-command runner. It is long-lived and must be stopped explicitly when the user closes it or the ViewModel is cleared.

## Process supervision and cancellation

- App Center and non-interactive commands share a process lease. Concurrent package and command operations are rejected.
- Each non-interactive command has bounded command length, output capture and execution time. Streamed output is also capped in the UI.
- The interactive PTY child creates a new session. BaseplateOS signals its process group on Stop and falls back to the terminal library's own PID cleanup.
- A descendant that deliberately creates a new session can leave that process group. Full descendant cleanup is not claimed until verified on physical Android devices.
- This process manager is limited to Linux tasks started by BaseplateOS. It cannot terminate arbitrary Android applications.

## Runtime checks

Before enabling Linux terminal and package operations, BaseplateOS checks for:
- `libproot.so`
- `libproot-loader.so`
- `libtalloc.so`
- `libandroid-shmem.so`
- a validated Debian root filesystem at `files/baseplate/rootfs`

The terminal-emulator AAR contributes its own native PTY helper library and Java classes. Gradle packages it alongside the PRoot runtime for the app's ARM64 ABI.

## Remaining validation

CI verifies the Termux repository signature, package-index digest, native package checksums and ELF architecture, then compiles Kotlin, runs JVM tests and assembles a debug APK. These checks do not replace device testing.

Still required:
1. Validate Debian installation and PRoot startup on real ARM64 Android devices.
2. Check terminal keyboard input, escape sequences, resize and terminal programs on Android 15/OEM firmware.
3. Confirm process-group cleanup for real guest processes, including apps that spawn child sessions.
4. Test APT update, install, remove, interrupted operations and package-database recovery on the target phone.
5. Validate the experimental LXQt/X11 + TigerVNC + noVNC bridge on physical devices before promising Linux GUI application compatibility.
6. Test graphics, GPU acceleration, audio and game compatibility per device.
7. Review/rotate the pinned Termux repository keyring when upstream keys change.

## Graphics and games

PRoot and a PTY alone do not create a graphical Linux desktop. The engineering branch now includes an experimental X11-over-TigerVNC/noVNC path. It remains software-rendered and needs device validation for input, app windows, lifecycle and performance. A native Wayland/Surface bridge remains a possible later improvement.
