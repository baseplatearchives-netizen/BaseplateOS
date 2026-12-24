# Native Linux Runtime Integration

## Why this is a separate milestone

The Debian installer creates a filesystem. Android still supplies the kernel, and Debian's ARM64 glibc executables do not become runnable just because their files exist.

BaseplateOS needs a compatible PRoot build for Android/Bionic, plus every native dependency and loader file required by that build. The command console is intentionally gated on the presence of that executable.

## Source and licensing

The preferred source is the Termux-maintained PRoot fork:
- https://github.com/termux/proot

The Termux package recipe documents the Android-specific build configuration and runtime dependencies:
- https://github.com/termux/termux-packages/tree/master/packages/proot

The current Termux package recipe identifies GPL-2.0 licensing and dependencies including `libandroid-shmem` and `libtalloc`. These are not optional details: copying only a `proot` executable can leave the runtime unusable or non-relocatable.

PRoot-Distro's upstream documentation explains the PRoot container model and documents its own minimum compatible PRoot version:
- https://github.com/termux/proot-distro

BaseplateOS must keep the notices and corresponding source available for every bundled native component, and must verify the exact release/source revision and SHA-256 values used in each build.

## Intended packaging layout

The Android app will install the verified native runtime into its own private directory:

```text
files/baseplate/
  bin/
    proot
  lib/
    libtalloc.so
    libandroid-shmem.so
  libexec/
    proot/
      loader
      loader32
  rootfs/
    ... Debian ARM64 filesystem ...
```

The final names and files must follow the selected PRoot build's actual install layout. Do not assume the illustrative layout above is correct until confirmed against the compiled binary.

## Required integration work

1. Pin an official Termux PRoot source revision and its package recipe.
2. Build for Android `arm64-v8a` with a supported Android NDK.
3. Build and package the exact native dependencies and loader assets.
4. Record source revisions, licenses, build flags and SHA-256 hashes.
5. Stage runtime files in app-private storage and verify them before activation.
6. Set only the environment variables required by the selected build; never inherit arbitrary host environment variables.
7. Run a compatibility self-test before enabling Terminal:
   - `proot --version`
   - `uname -m` inside Debian should report `aarch64`.
   - `dpkg --print-architecture` should report `arm64`.
   - A simple command such as `id` and a short filesystem read should complete successfully.
8. Validate on physical ARM64 Android devices and multiple Android releases.

## Current status

The Kotlin command runner and Terminal interface are present, but the native PRoot executable, dependency bundle and loader are **not yet in this repository**. Therefore Linux command execution is not yet available. The UI reports this instead of faking a working shell.

The current command runner is non-interactive. A real PTY implementation is still required for readline behavior, full-screen terminal programs and long-running interactive package tools.

## Graphics and games

PRoot does not provide a graphical desktop or GPU acceleration by itself. A separate display server/input bridge is required. Game support also depends on the game's CPU architecture, graphics API, Android driver, input handling, memory use and compatibility layer. BaseplateOS will show only compatibility that has actually been tested on the relevant device.
