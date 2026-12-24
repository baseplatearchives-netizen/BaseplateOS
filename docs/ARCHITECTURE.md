# BaseplateOS Mobile Architecture

## Product decision

BaseplateOS starts as an Android application that manages a Linux userspace. Android remains the host operating system and supplies the kernel. The app does not replace Android, modify the boot image, request root, or claim to be a bootable ROM.

## Layers

1. **Android shell** — Kotlin + Jetpack Compose; touch-first Home, Apps, Files, System, Terminal, App Center and Game Center.
2. **Runtime manager** — app-private storage, installation state, rootfs size, host resource information and native runtime availability.
3. **Linux userspace** — official Debian stable-slim ARM64 OCI image.
4. **Image installer** — OCI registry authentication, ARM64 manifest selection, digest verification, tar extraction, whiteout handling and staged rootfs activation.
5. **Native execution layer** — Termux-maintained PRoot, its unbundled loader, talloc and Android shared-memory library; prepared from pinned official Termux packages.
6. **Command layer** — bounded non-interactive Linux command runner, terminal UI and an APT package facade.
7. **Display bridge** — a separate display server and input bridge for graphical Linux applications. This remains future work.
8. **Compatibility layer** — device-specific testing for graphical apps and games. This remains future work.

## Runtime storage

```text
files/baseplate/
  rootfs/                 Active Debian filesystem
  rootfs.installing/      Temporary installation
  rootfs.previous/        Rollback copy during activation
  downloads/              Temporary OCI layers
  logs/
  config/
cache/baseplate-proot-tmp/

ApplicationInfo.nativeLibraryDir/
  libproot.so
  libproot-loader.so
  libtalloc.so
  libandroid-shmem.so
```

Modern Android storage can be mounted without executable permission. Native execution files are therefore packaged as native libraries and executed from Android's extracted native-library directory, not from ordinary writable app data.

See [Native Runtime Integration](NATIVE_RUNTIME.md).

## Debian installer safety

- Pull the official `library/debian:stable-slim` image through Docker Hub's OCI registry.
- Resolve the multi-architecture manifest and select only `linux/arm64`.
- Verify SHA-256 for registry metadata and every downloaded layer.
- Reject malformed digests, oversized layers, archive path traversal and symlinks that resolve outside the staging root.
- Apply OCI whiteouts when extracting layers.
- Never create device nodes, sockets or FIFOs in app storage.
- Extract into `rootfs.installing/` and activate only after Debian validation.
- Preserve the previous rootfs during replacement and restore it if activation fails.
- Keep the runtime in app-private storage; do not request Android root access.

## Native runtime

The pinned ARM64 runtime packages are declared in `scripts/proot/runtime.lock.json`. The preparation script:
- Downloads official Termux packages for the pinned versions.
- Checks archive size and SHA-256 against the official HTTPS package index.
- Extracts PRoot, its external ELF loader, talloc and Android shared-memory support.
- Verifies each extracted ELF file is AArch64.
- Prepares the runtime under `app/src/main/jniLibs/arm64-v8a/` for Android native-library extraction.
- Writes a provenance manifest into the build directory.

Generated native binaries are intentionally excluded from Git history. Package hashes taken from the same HTTPS package index detect transfer corruption and mismatch, but independent verification of signed repository metadata remains a hardening task before public distribution.

## Performance targets

- ARM64 first.
- Avoid background services when the Linux workspace is stopped.
- Stop Linux processes when the user explicitly closes the workspace.
- Keep the Compose shell lightweight and defer expensive UI work.
- Display measured memory and storage rather than invented quotas.
- Do not promise higher performance until measured on physical devices.
- Use bounded output and execution limits for non-interactive command operations.

## Feature status

- [x] Android Gradle project and Compose launcher shell.
- [x] Home, Apps, Files, System, Terminal, App Center and Game Center UI.
- [x] App-private runtime workspace manager.
- [x] Debian ARM64 OCI installer implementation.
- [x] Registry metadata and image layer digest verification.
- [x] Staged rootfs extraction, whiteouts and activation rollback.
- [x] Read-only rootfs browser with path containment checks.
- [x] Pinned native PRoot package preparation script.
- [x] Bounded command runner and APT package facade.
- [x] JVM tests for rootfs browser isolation.
- [ ] Validate Debian installation on physical ARM64 Android devices.
- [ ] Validate native PRoot startup and commands on physical devices.
- [ ] Implement a real PTY for interactive shells.
- [ ] Add terminal session lifecycle and process cleanup.
- [ ] Add package install/remove confirmations and progress details.
- [ ] Implement a graphical desktop bridge and touch/keyboard input.
- [ ] Test GPU and game compatibility per device.

## Honest compatibility boundary

A Debian ARM64 userspace can run many command-line Linux programs only with a working Android-compatible PRoot engine. It does not automatically provide desktop graphics, x86 compatibility, GPU acceleration, or support for PC games. Each additional layer requires its own implementation and device testing.

The GitHub workflow prepares and verifies the native runtime inputs, compiles Kotlin sources and runs JVM tests without building or publishing a distributable APK. APK packaging is intentionally postponed.
