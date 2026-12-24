# BaseplateOS

**BaseplateOS Mobile** is an Android-first Linux environment and launcher project.

The first milestone is an Android application that manages a Debian ARM64 userspace and presents a touch-first hybrid desktop inspired by Windows and Linux. Android remains the host operating system: this project does not replace the device kernel or claim to be a bootable ROM.

## Current target

- Android 8.0+ (API 26+), ARM64 devices first
- Lightweight interface designed for phones and 4 GB RAM devices
- Debian userspace as the initial Linux distribution
- Launcher, terminal, files, app management and gaming compatibility as staged features

## Important architecture note

An Android launcher UI is not itself a Linux distribution. A usable Linux environment needs a userspace, a process/container compatibility layer (such as proot), storage permissions, networking, and a way to display graphical applications. Those pieces are being implemented in stages and will be clearly marked as unavailable until they actually work.

The first Android milestone focuses on the launcher shell and a safe runtime-management foundation. It will not promise desktop game compatibility or Roblox support until device-specific graphics and input support are verified.

## Project structure

- `app/` — Android application
- `docs/` — architecture, security and development notes
- `scripts/` — development helpers

## Build

Open this repository in Android Studio and sync the Gradle project. The app module uses Kotlin and Jetpack Compose.

## Status

Early development. Not ready to install as a daily-driver operating system.
