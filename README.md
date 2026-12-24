# BaseplateOS

**BaseplateOS Mobile** is an Android-first launcher and Linux userspace project. The design combines a familiar desktop layout with a touch-first mobile interface.

> Development branch: `mobile-linux-foundation`. This is an early engineering build, not a daily-driver OS.

## What is in the repository

- Kotlin + Jetpack Compose Android shell
- Home, Apps, Files, System, Terminal and Game Center screens
- Debian ARM64 OCI installer for the official Debian `stable-slim` image
- SHA-256 verification for registry metadata and image layers
- Staged root filesystem extraction with OCI whiteout handling and a transactional install swap
- Read-only Debian rootfs file browser with path/symlink containment checks
- Guarded non-interactive PRoot command runner (requires a native PRoot runtime that is not bundled yet)
- JVM tests for rootfs browser isolation
- GitHub Actions compile/unit-test workflow; it does not package a distributable APK

## Platform and architecture

Android remains the host OS and supplies the kernel. BaseplateOS installs a Linux userspace in app-private storage; it does not replace Android, install a new kernel, or require root access.

The initial target is ARM64 Android devices. The Debian installer resolves the official OCI image for `linux/arm64`, verifies digests, then extracts it into an isolated staging directory before activating it.

See:
- [Architecture](docs/ARCHITECTURE.md)
- [Native PRoot integration plan](docs/NATIVE_RUNTIME.md)

## Current implementation status

| Area | Status |
|---|---|
| Android Compose shell | Implemented |
| Debian ARM64 OCI installer | Implemented; device validation pending |
| Rootfs file browser | Implemented as read-only |
| System information | Implemented |
| PRoot native executable | Not bundled yet |
| Working Linux command execution | Blocked on native PRoot integration |
| APT package center | Planned |
| Full PTY terminal | Planned |
| Graphical Linux desktop | Planned |
| Gaming / GPU bridge | Research and device validation required |

## Build and checks

Open the repository in Android Studio and sync Gradle. The project uses Java 17, Android Gradle Plugin 8.7.3 and Android API 35.

GitHub Actions runs `gradle :app:testDebugUnitTest` to compile the app and run JVM unit tests. It intentionally does not build or publish an installable APK at this stage.

## Important compatibility notes

A Debian ARM64 filesystem alone is not a Linux VM or a runnable desktop. A compatible Android PRoot executable and its native dependencies are still required for command execution. Graphical applications and games additionally need a display bridge and compatible graphics support. Neither GPU acceleration nor Roblox/PC game compatibility is promised.

BaseplateOS is under active development. Keep your normal Android installation intact; this project is designed to run alongside it.
