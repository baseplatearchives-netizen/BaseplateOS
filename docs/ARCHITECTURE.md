# BaseplateOS Architecture

## Product identity and first platform

BaseplateOS is an operating system project with its own system identity. Its first implementation target is Android, where BaseplateOS runs as a system environment and manages a real Linux userspace. Android remains the host and supplies the kernel.

The current build does not replace Android, modify the boot image, request root, or claim to be a bootable ROM. This platform limitation does not change the product identity: BaseplateOS is being developed as an OS, not as a visual launcher or desktop simulation.

## Layers

1. **BaseplateOS system shell** — Kotlin + Jetpack Compose; touch-first Home, Apps, Files, System, Terminal, App Center and Game Center.
2. **Runtime manager** — app-private storage, installation state, rootfs size, host resource information and native runtime availability.
3. **Linux userspace** — official Debian stable-slim ARM64 OCI image.
4. **Image installer** — OCI registry authentication, ARM64 manifest selection, digest verification, guarded tar extraction, whiteout handling and staged rootfs activation.
5. **Native execution layer** — Termux-maintained PRoot, its unbundled loader, talloc and Android shared-memory library, prepared from pinned official Termux packages.
6. **Non-interactive command supervisor** — a process lease for the single active command, bounded output, maximum duration, live output callbacks and cancellation.
7. **Interactive terminal** — Termux's Apache-2.0-exception terminal-view / terminal-emulator modules. A PTY child is created by the native helper, the shell runs inside PRoot, and the terminal view renders ANSI output and routes Android keyboard input.
8. **Package layer** — APT update, search, install, remove and installed-package inventory; operation output is streamed into the App Center.
9. **Experimental graphical desktop** — LXQt + Openbox on a TigerVNC X11 display, exposed to an embedded Android WebView through noVNC/websockify. This is a software-rendered compatibility path, not a native Wayland compositor; physical-device validation remains required.
10. **Compatibility layer** — device-specific testing for graphical apps and games. This remains future work.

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
  libtermux.so             Provided by the terminal-emulator AAR
```

Modern Android storage can be mounted without executable permission. Native execution files are therefore packaged as native libraries and executed from Android's extracted native-library directory, not from ordinary writable app data. The terminal library's native PTY helper is separately packaged by its AAR dependency.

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

## Native runtime supply chain

The pinned ARM64 runtime packages are declared in `scripts/proot/runtime.lock.json`. The preparation script:
- Downloads official Termux keyring files from a pinned source commit and verifies their Git blob object IDs.
- Verifies the signed Termux `InRelease` document with `gpgv` using only those pinned public keys.
- Verifies the ARM64 package index size and SHA-256 against the authenticated `Release` payload.
- Downloads the pinned package versions and verifies each archive size and SHA-256 against the authenticated package index.
- Extracts PRoot, its external ELF loader, talloc and Android shared-memory support.
- Verifies each extracted ELF file is AArch64.
- Prepares the runtime under `app/src/main/jniLibs/arm64-v8a/`.
- Writes a provenance manifest to the build directory.

The keyring source commit and each key-file Git blob object ID are pinned in the project. The keyring still requires review and rotation when Termux changes signing keys.

## Process lifecycle and concurrency

- App Center operations and non-interactive Terminal commands share one `ProotCommandRunner` with a process lease.
- The process lease is reserved before `ProcessBuilder.start()`, so cancellation during process creation is not silently lost.
- Captured command output is capped at 128 KiB; command input and execution duration are bounded.
- A live output callback lets APT progress appear before the operation exits.
- The interactive terminal is a separate long-lived PTY session. It is owned by the ViewModel and can remain active while the user changes BaseplateOS sections.
- The PTY helper creates a new session for the child shell. Stop requests signal its process group, then fall back to the terminal library's own PID cleanup.
- This does not prove that every descendant has exited on every Android build. A guest program that calls `setsid()` can leave the PTY process group, and physical-device cleanup tests remain required.
- BaseplateOS cannot terminate arbitrary Android applications from its app sandbox.

## Performance targets

- ARM64 first.
- Avoid background services when the Linux workspace is stopped.
- Keep one managed Linux foreground operation active.
- Keep Compose rendering lightweight and defer expensive work.
- Use bounded output and explicit cancellation for package and command operations.
- Display measured host memory and storage rather than invented quotas.
- Do not promise better performance until measured on physical devices.

## Feature status

- [x] BaseplateOS system shell and Android-first application foundation.
- [x] Home, Apps, Files, System, Terminal, App Center and Game Center.
- [x] App-private runtime workspace manager.
- [x] Debian ARM64 OCI installer, digest verification, whiteouts and activation recovery.
- [x] Read-only rootfs browser with path containment checks.
- [x] Pinned PRoot preparation and signed Termux repository metadata verification.
- [x] Bounded non-interactive command runner and shared process lease.
- [x] Interactive PTY terminal and terminal emulation integrated into the app.
- [x] APT live output, package search, installed inventory and confirmed removal.
- [x] Stop action for the tracked command and PTY process group.
- [ ] Validate Debian installation and PRoot execution on physical ARM64 Android devices.
- [ ] Verify PTY keyboard, resize, terminal signals and process cleanup on Android 15/OEM firmware.
- [ ] Test package install/remove/recovery on the device.
- [x] Experimental LXQt/X11 desktop path using TigerVNC, noVNC and an embedded WebView.
- [ ] Validate touch/keyboard/mouse input, desktop windows, lifecycle and memory use on physical Android devices.
- [ ] Consider a native Wayland/Surface bridge only after measuring the current X11 path.
- [ ] Test GPU and graphical application compatibility per device.
- [ ] Research a bootable independent BaseplateOS target as a separate engineering project.

## Honest compatibility boundary

A Debian ARM64 userspace and PRoot can run command-line Linux software only when the Android-compatible runtime works on the device. The current X11-over-VNC path provides a graphical display bridge in code, but it is experimental and software-rendered. Successful compilation does not establish working touch, keyboard, window management or acceptable performance on a particular phone.
