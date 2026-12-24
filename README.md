# BaseplateOS

**BaseplateOS Mobile** is an Android-first Linux environment and launcher. Its hybrid Windows/Linux-inspired interface is designed for touch screens, with a lightweight ARM64-first runtime.

> Active development branch: `mobile-linux-foundation`. This is an engineering build, not a daily-driver operating system.

## What is implemented

- Kotlin + Jetpack Compose Android shell
- Home, Apps, Files, System, Terminal, App Center and Game Center screens
- Debian stable-slim ARM64 OCI image installer
- Registry manifest selection, layer SHA-256 verification and guarded OCI extraction
- Staged root filesystem installation with recovery/rollback intent
- Read-only Debian rootfs browser with path and symlink containment checks
- App-private workspace and measured Android memory/storage information
- APT package manager facade and App Center UI
- Bounded, non-interactive PRoot command runner
- Native ARM64 PRoot engine preparation script using pinned official Termux packages
- Third-party license texts and package/native-file provenance output
- JVM tests for filesystem browser isolation
- GitHub Actions verification (native engine preparation + Kotlin/JVM tests; no APK packaging)

## Platform architecture

Android remains the host OS and supplies the kernel. BaseplateOS manages a Debian Linux userspace inside app-private storage; it does not replace Android, flash a ROM, or require root access.

The initial execution stack uses:
- Official Debian ARM64 userspace
- Termux-maintained PRoot built for Android/Bionic
- Native loader and required shared libraries placed under Android's native library directory
- A guarded command runner to launch commands inside Debian

Read:
- [Architecture](docs/ARCHITECTURE.md)
- [Native runtime integration](docs/NATIVE_RUNTIME.md)
- [Third-party notices](app/src/main/assets/third-party-licenses/THIRD-PARTY-NOTICES.md)

## Current feature status

| Area | Status |
|---|---|
| Android launcher shell | Implemented |
| Debian ARM64 installer | Implemented; physical-device validation pending |
| Rootfs files browser | Implemented, read-only |
| APT package actions | Implemented behind runtime readiness checks; device validation pending |
| PRoot native package bootstrap | Implemented in CI; Android execution validation pending |
| Non-interactive Linux commands | Implemented, depends on verified native runtime |
| Full PTY terminal | Not implemented |
| Graphical Linux desktop | Not implemented |
| GPU acceleration / PC gaming | Not verified; no compatibility promises |

## Performance and compatibility

BaseplateOS is designed to avoid unnecessary background work and keep Linux stopped when it is not in use. Memory figures are measured from Android and are not a fabricated BaseplateOS quota.

A Debian ARM64 filesystem does not automatically provide desktop graphics, x86 emulation, GPU acceleration, or compatibility with Roblox or PC games. Those require a separate display/input stack and device-specific testing.

## Development verification

The CI workflow:
1. Retrieves the pinned Termux ARM64 PRoot packages.
2. Checks package sizes and SHA-256 values from the official HTTPS package index.
3. Verifies the extracted runtime ELF architecture.
4. Compiles Kotlin sources and runs JVM tests.

The workflow intentionally does not produce or publish an installable APK yet. Physical Android validation is still required before calling the Linux runtime usable on a specific phone.
