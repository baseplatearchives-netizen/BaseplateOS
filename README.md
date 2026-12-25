# BaseplateOS

**BaseplateOS is an Android-first Linux operating system project.** It has its own system identity and is being built as a usable OS: a Linux userspace, runtime and process management, applications, files, settings, terminal, package management, desktop integration and—later—verified gaming support.

Android is the first host platform and supplies the kernel. BaseplateOS manages a real Debian ARM64 userspace in app-private storage. This is an early OS implementation stage, not a bootable replacement for Android and not merely a visual desktop simulation.

> Active development branch: `mobile-linux-foundation`. This is an engineering build, not a daily-driver operating system.

## Implemented foundations

- Kotlin + Jetpack Compose BaseplateOS system shell
- Home, Apps, Files, System, Terminal, App Center and Game Center surfaces
- Official Debian stable-slim ARM64 OCI installer
- Registry manifest selection, metadata and layer SHA-256 verification, guarded OCI extraction and whiteout handling
- Staged root filesystem activation with recovery after interrupted swaps
- Read-only Debian filesystem browser with path and symlink containment checks
- App-private runtime workspace and measured Android memory/storage information
- Android-compatible PRoot runtime prepared from pinned official Termux packages
- Signed Termux repository metadata verification, authenticated package index and package archive hashes
- Interactive Debian shell using a real PTY and terminal emulation
- Terminal screen resize, Android keyboard integration, control-key shortcuts and persistent shell session across app sections
- Process-group stop request for the interactive terminal, plus bounded non-interactive PRoot command execution
- APT update/search/install/remove with streamed output, installed-package inventory and removal confirmation
- Third-party license texts and native package provenance output
- JVM tests for filesystem isolation and process-session lifecycle
- GitHub Actions verification and ARM64 debug APK artifact generation

## First-platform architecture

The current Android build is the first runtime target for BaseplateOS:

1. Android hosts the BaseplateOS application and supplies the Linux kernel.
2. BaseplateOS installs and manages Debian stable-slim ARM64 in app-private storage.
3. The Android-compatible PRoot engine starts Linux userspace commands without requiring Android root access.
4. The interactive terminal uses a PTY, a native PTY helper and an ANSI-capable terminal view.
5. BaseplateOS owns the system shell, runtime status, files view, package interface and Linux process controls.

This does **not** replace Android, flash a ROM, or boot independently. An experimental X11 desktop path (LXQt + TigerVNC + noVNC) is present in the engineering branch, but it still requires physical-device validation. GPU acceleration, x86 emulation and PC-game compatibility are not verified.

Read:
- [Architecture](docs/ARCHITECTURE.md)
- [Native runtime integration](docs/NATIVE_RUNTIME.md)
- [Graphical desktop engineering plan](docs/GRAPHICS_DESKTOP.md)
- [Third-party notices](app/src/main/assets/third-party-licenses/THIRD-PARTY-NOTICES.md)

## Current capability status

| Area | Status |
|---|---|
| BaseplateOS system shell | Implemented foundation |
| Debian ARM64 installer | Implemented; physical-device validation pending |
| Rootfs files browser | Implemented, read-only |
| PRoot native package bootstrap | Implemented and CI-verified; Android execution validation pending |
| Non-interactive Linux commands | Implemented with output/time limits |
| Interactive Debian PTY terminal | Implemented in code; Android device validation pending |
| Terminal keyboard and control keys | Implemented in code; device validation pending |
| APT live output and package inventory | Implemented in code; device validation pending |
| Linux process/session cancellation | Implemented for tracked command and PTY process group; descendant cleanup still needs device testing |
| Experimental LXQt/X11 desktop via TigerVNC + noVNC | Implemented in code; physical-device validation pending |
| GPU acceleration / PC gaming | Not verified; no compatibility promises |
| Bootable independent OS image | Not implemented |

## Process and resource behavior

BaseplateOS permits one managed foreground Linux operation at a time. Non-interactive commands have a process lease, bounded output and a maximum execution time. The interactive shell uses a separate PTY session; stopping it signals the PTY process group and falls back to the terminal library's process cleanup.

This is not an Android-wide task killer. A guest process that deliberately creates a new session may not belong to the PTY process group. Complete process-tree cleanup still requires physical-device testing. BaseplateOS cannot terminate arbitrary Android applications from its sandbox.

Linux work is not intended to run as an always-on background service. The runtime should remain idle when the user is not running a Linux operation. Memory and storage figures are measured from Android rather than presented as fabricated quotas.

## Verification and APK

GitHub Actions verifies pinned Termux keyring objects and signed repository metadata, checks package sizes and SHA-256 values, verifies native ELF architecture, compiles Kotlin, runs JVM tests and assembles an ARM64 debug APK. The APK is uploaded as a short-lived workflow artifact for testing; it is not a production-signed release.

These checks do not replace installing and testing on the target phone. The APK is an unsigned debug engineering build. Do not treat it as a production release or daily-driver OS.

A Debian ARM64 filesystem and PRoot do not automatically provide desktop graphics, x86 compatibility, GPU acceleration, Roblox compatibility or PC-game support. Those require independent display, input, graphics and compatibility layers, followed by device-specific testing.
