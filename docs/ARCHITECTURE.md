# BaseplateOS Architecture

## Product identity and first platform

BaseplateOS is an operating system project with its own system identity. Its first implementation target is Android, where BaseplateOS runs as a system environment and manages a real Linux userspace. Android remains the host and supplies the kernel.

The current build does not replace Android, modify the boot image, request root, or claim to be a bootable ROM. This platform limitation does not change the product identity: BaseplateOS is being developed as an OS, not as a visual launcher or desktop simulation.

## Layers

1. **BaseplateOS system shell** — Kotlin + Jetpack Compose; touch-first Home, Apps, Files, System, Terminal, App Center and Game Center surfaces.
2. **Runtime manager** — app-private storage, installation state, rootfs size, host resource information and native runtime availability.
3. **Linux userspace** — official Debian stable-slim ARM64 OCI image.
4. **Image installer** — OCI registry authentication, ARM64 manifest selection, digest verification, tar extraction, whiteout handling and staged rootfs activation.
5. **Native execution layer** — Termux-maintained PRoot, its unbundled loader, talloc and Android shared-memory library; prepared from pinned official Termux packages.
6. **Process supervision** — a shared, single-operation process slot for Terminal and package actions, with a user-visible cancellation request, bounded output and execution timeout.
7. **Package layer** — APT update, search, install and remove facade.
8. **Display bridge** — a separate display server and input bridge for graphical Linux applications. This remains future work.
9. **Compatibility layer** — device-specific testing for graphical apps and games. This remains future work.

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
- Downloads the official Termux keyring files from a pinned Termux package-source commit and verifies each Git blob object ID.
- Verifies the signed Termux `InRelease` document with `gpgv` using only those pinned public keys.
- Verifies the ARM64 `Packages` index size and SHA-256 against the verified `Release` payload.
- Downloads the pinned package versions and checks each archive size and SHA-256 against the now-authenticated package index.
- Extracts PRoot, its external ELF loader, talloc and Android shared-memory support.
- Verifies each extracted ELF file is AArch64.
- Prepares the runtime under `app/src/main/jniLibs/arm64-v8a/` for Android native-library extraction.
- Writes a provenance manifest into the build directory.

Generated native binaries are intentionally not committed to Git. Repository metadata is authenticated through the pinned Termux public keyring and the signed `InRelease` document; the authenticated `Release` payload supplies the package-index digest, and the authenticated package index supplies each package digest. The pinned keyring still needs review and rotation when Termux changes its signing keys.

## Process lifecycle and concurrency

- Terminal and App Center share one `ProotCommandRunner`; a second Linux operation is rejected while a first operation owns the process slot.
- A process lease is reserved before `ProcessBuilder.start()`, so a cancellation request made during process creation is not silently lost.
- The UI can request cancellation for the tracked PRoot process.
- Output is capped at 128 KiB per command, command input is bounded, and command execution has a bounded timeout.
- The ViewModel requests cancellation of the tracked process when it is cleared.
- This is not a process-group supervisor yet. Killing the tracked PRoot process does not establish that every possible descendant has exited on every Android build; that needs physical-device validation and a stronger session/process-group implementation.
- BaseplateOS cannot terminate arbitrary Android applications from its sandbox.

## Performance targets

- ARM64 first.
- Avoid background services when the Linux workspace is stopped.
- Keep only one foreground PRoot command active.
- Stop the tracked PRoot process when cancellation is requested.
- Keep the Compose shell lightweight and defer expensive UI work.
- Display measured memory and storage rather than invented quotas.
- Do not promise higher performance until measured on physical devices.

## Feature status

- [x] BaseplateOS system shell and Android-first application foundation.
- [x] Home, Apps, Files, System, Terminal, App Center and Game Center surfaces.
- [x] App-private runtime workspace manager.
- [x] Debian ARM64 OCI installer implementation.
- [x] Registry metadata and image layer digest verification.
- [x] Staged rootfs extraction, whiteouts and activation rollback.
- [x] Read-only rootfs browser with path containment checks.
- [x] Pinned native PRoot package preparation script.
- [x] Bounded command runner and APT package facade.
- [x] Shared PRoot process slot and cancellation UI.
- [x] JVM tests for rootfs browser isolation and process-session management.
- [ ] Independently verify signed Termux repository metadata.
- [ ] Validate Debian installation on physical ARM64 Android devices.
- [ ] Validate native PRoot startup and commands on physical devices.
- [ ] Confirm descendant process cleanup on Android 13, 14 and 15 devices.
- [ ] Implement a real PTY for interactive shells, readline and full-screen terminal programs.
- [ ] Add package transaction progress, cancellation and recovery at the APT layer.
- [ ] Implement a graphical desktop bridge and touch/keyboard input.
- [ ] Test GPU and game compatibility per device.
- [ ] Research a bootable independent BaseplateOS platform as a separate engineering target.

## Honest compatibility boundary

A Debian ARM64 userspace can run many command-line Linux programs only with a working Android-compatible PRoot engine. It does not automatically provide desktop graphics, x86 compatibility, GPU acceleration, or support for PC games. Each additional layer requires its own implementation and device testing.
