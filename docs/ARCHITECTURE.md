# BaseplateOS Mobile Architecture

## Product decision

BaseplateOS starts as an Android application that manages a Linux userspace. Android remains the host operating system and supplies the kernel. The app does not replace Android, modify the boot image, request root, or claim to be a bootable ROM.

## Layers

1. **Android shell** — Kotlin + Jetpack Compose; touch-first home, applications, file browser, system screen, terminal and game center.
2. **Runtime manager** — app-private storage, installation state, rootfs size and runtime availability.
3. **Linux userspace** — official Debian stable-slim ARM64 OCI image.
4. **Image installer** — registry token acquisition, OCI manifest selection, digest verification, layer download, tar extraction, whiteout handling and a staging-to-live rootfs transaction.
5. **Execution layer** — Android/Bionic-compatible PRoot build plus native dependencies and loaders. This is still pending.
6. **Display bridge** — a separate display server and input bridge for graphical Linux applications. This is still pending.
7. **Compatibility layer** — device-specific testing for graphical apps and games. This is still pending.

## Runtime storage

The current app-private layout is:

```text
files/baseplate/
  rootfs/                 Active Debian filesystem
  rootfs.installing/      Temporary installation
  rootfs.previous/        Rollback copy during activation
  downloads/              Temporary OCI layers
  logs/
  config/
  bin/proot               Expected native executable location
```

The native PRoot dependency bundle will be added only after its source revision, dependencies, loader requirements and licensing are confirmed. See [NATIVE_RUNTIME.md](NATIVE_RUNTIME.md).

## Installer safety

- Pull the official `library/debian:stable-slim` image through Docker Hub's OCI registry.
- Resolve the multi-architecture manifest and select only `linux/arm64`.
- Verify SHA-256 for registry metadata, config and every downloaded layer.
- Reject malformed digests, oversized layers, archive path traversal and symlinks that resolve outside the staging root.
- Apply OCI whiteouts when extracting layers.
- Never create device nodes, sockets or FIFOs in app storage.
- Extract into `rootfs.installing/` and activate only after Debian validation.
- Preserve the previous rootfs until the new rootfs is activated.
- Keep the runtime in app-private storage; do not request Android root access.

## Performance targets

- ARM64 first.
- Avoid background processes when the Linux workspace is stopped.
- Do not keep the Linux runtime awake when the user leaves the workspace.
- Keep the Compose shell lightweight and defer expensive UI work.
- Display measured memory and storage information rather than invented limits.
- Avoid promising performance improvements until measured on physical devices.

## Feature status

- [x] Android Gradle project and Compose launcher shell.
- [x] Home, Apps, Files, System, Terminal and Game Center UI.
- [x] App-private runtime workspace manager.
- [x] Debian ARM64 OCI installer implementation.
- [x] Registry metadata and image layer digest verification.
- [x] Staged rootfs extraction, whiteouts and transactional activation.
- [x] Read-only rootfs browser with path containment checks.
- [x] Guarded command runner interface.
- [x] JVM tests for rootfs browser isolation.
- [ ] Physical-device validation of Debian installation.
- [ ] Build and package the official Android PRoot runtime and all dependencies.
- [ ] Enable and validate actual Linux command execution.
- [ ] Implement a real PTY terminal.
- [ ] Implement APT package search/install/remove UI.
- [ ] Add a graphical desktop bridge and input support.
- [ ] Test GPU and game compatibility per device.

## Honest compatibility boundary

A Debian ARM64 userspace can run many command-line Linux programs only after a compatible PRoot runtime is installed. It does not automatically provide desktop graphics, x86 compatibility, GPU acceleration, or support for PC games. Each additional layer requires its own implementation and device testing.

The GitHub workflow runs JVM tests and compiles the Kotlin sources without generating or publishing a distributable APK. APK packaging is intentionally postponed.
