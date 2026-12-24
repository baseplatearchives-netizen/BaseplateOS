# BaseplateOS

**BaseplateOS is an Android-first Linux operating system project.** It has its own system identity and is being built as a usable OS: a Linux userspace, system services and runtime management, applications, files, settings, terminal, package management, desktop integration and—later—verified gaming support.

The first platform is Android. Android currently acts as the host system and supplies the kernel; BaseplateOS manages a real Debian ARM64 userspace in private application storage. This is an early implementation stage, not a bootable replacement for Android and not merely a visual simulation of a desktop.

> Active development branch: `mobile-linux-foundation`. This is an engineering build, not a daily-driver operating system.

## Implemented foundations

- Kotlin + Jetpack Compose BaseplateOS system shell
- Home, Apps, Files, System, Terminal, App Center and Game Center surfaces
- Official Debian stable-slim ARM64 OCI installer
- Registry manifest selection, metadata and layer SHA-256 verification, guarded OCI extraction and whiteout handling
- Staged root filesystem activation with recovery after interrupted swaps
- Read-only Debian filesystem browser with path and symlink containment checks
- App-private runtime workspace and measured Android memory/storage information
- APT package manager facade and Debian package search/install/remove operations
- Android-compatible PRoot native runtime prepared from pinned official Termux packages
- One shared Linux process supervisor for Terminal and package operations
- Visible cancellation controls for the currently tracked PRoot process
- Bounded command output, command length and execution timeout
- Third-party license texts and native package provenance output
- JVM tests for filesystem isolation and process-session lifecycle
- GitHub Actions checks for native runtime preparation, Kotlin compilation and JVM tests (no APK packaging)

## First-platform architecture

The current Android build is the first runtime target for BaseplateOS:

1. Android hosts the application and supplies the Linux kernel.
2. BaseplateOS installs and manages Debian stable-slim ARM64 in app-private storage.
3. The Android-compatible PRoot engine starts Linux userspace commands without requiring root access.
4. BaseplateOS owns the system-facing shell, runtime status, files view, package interface and command supervision.

This does **not** replace Android, flash a ROM, or boot independently. It does not yet provide a graphical Linux desktop, a full interactive PTY terminal, x86 emulation or verified GPU/game compatibility.

Read:
- [Architecture](docs/ARCHITECTURE.md)
- [Native runtime integration](docs/NATIVE_RUNTIME.md)
- [Third-party notices](app/src/main/assets/third-party-licenses/THIRD-PARTY-NOTICES.md)

## Current capability status

| Area | Status |
|---|---|
| BaseplateOS system shell | Implemented foundation |
| Debian ARM64 installer | Implemented; physical-device validation pending |
| Rootfs files browser | Implemented, read-only |
| PRoot native package bootstrap | Implemented in CI; Android execution validation pending |
| Non-interactive Linux commands | Implemented with output/time limits |
| Shared foreground process slot | Implemented |
| Cancel tracked PRoot process | Implemented; process-tree behavior needs device validation |
| APT package actions | Implemented behind runtime readiness checks; device validation pending |
| Full interactive PTY terminal | Not implemented |
| Graphical Linux desktop bridge | Not implemented |
| GPU acceleration / PC gaming | Not verified; no compatibility promises |
| Bootable independent OS image | Not implemented |

## Process and resource behavior

BaseplateOS currently permits one tracked PRoot command at a time across Terminal and App Center. The UI can request cancellation, command output is capped, and each command has a maximum execution time. The supervisor tracks and terminates the PRoot process it starts; it is not an Android-wide task killer, and complete cleanup of every guest descendant still requires device testing and a stronger process-group/session layer.

Linux work is not intended to run as an always-on background service. The runtime should remain idle when the user is not running a Linux operation. Memory and storage figures are measured from Android rather than presented as fabricated limits.

## Verification and limitations

GitHub Actions retrieves the pinned Termux ARM64 runtime packages, verifies the pinned Termux keyring objects and signed repository metadata, checks package sizes and SHA-256 values, verifies ELF architecture, compiles Kotlin and runs JVM tests. Those checks do not replace testing on the target phone.

A Debian ARM64 filesystem and PRoot do not automatically provide desktop graphics, x86 compatibility, GPU acceleration, Roblox compatibility or PC game support. Those require independent display, input, graphics and compatibility layers, followed by device-specific testing.

The workflow intentionally does not build or publish an APK yet. The project is being developed and validated in milestones before packaging.
