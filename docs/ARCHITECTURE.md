# BaseplateOS Mobile Architecture

## Product decision

BaseplateOS starts as an Android application that launches and manages a Linux userspace. Android remains the host OS. This is the practical route for a mobile-first project and avoids pretending that an APK can replace the phone's kernel.

## Layers

1. **Android shell** — Kotlin + Jetpack Compose; touch-first desktop, app launcher, settings and navigation.
2. **Runtime manager** — app-private workspace, install state, lifecycle, logs and storage accounting.
3. **Linux userspace** — Debian ARM64 root filesystem.
4. **Execution layer** — a maintained ARM64 proot implementation, isolated to the app's private data.
5. **Display bridge** — initially terminal-first; graphical Linux apps require a separately validated display server and input bridge.
6. **Compatibility layer** — optional later work for game runtimes. It is not part of the first milestone.

## Runtime safety requirements

- Verify downloaded artifacts with published checksums and signatures where available.
- Use HTTPS and pinned, documented release sources.
- Never run downloaded setup scripts with Android or root privileges.
- Keep the root filesystem in app-private storage by default.
- Make uninstall/reset behavior explicit and warn before deleting user data.
- Do not request root access.
- Do not claim that Android apps can freely terminate other Android apps; Android restricts that behavior.

## Performance targets

- ARM64 first.
- Avoid background services when the environment is stopped.
- Do not keep the Linux runtime awake when the user leaves the workspace.
- Keep the shell lightweight and defer expensive UI work.
- Expose runtime storage and process information only when measured from the real runtime.

## Milestones

- [x] Create Android Gradle project and Compose launcher shell.
- [x] Establish repository architecture and safety constraints.
- [x] Add app-private runtime workspace manager and install-state detection.\n- [ ] Add verified Debian ARM64 bootstrap.
- [ ] Integrate and validate the proot execution layer.
- [ ] Add terminal session management.
- [ ] Add file browser and package-management UI backed by Debian tools.
- [ ] Add graphical Linux desktop bridge.
- [ ] Evaluate game compatibility per device and graphics backend.

## Honest compatibility boundary

A Debian ARM64 userspace can run many command-line Linux programs, but it does not automatically provide desktop graphics, x86 compatibility, GPU acceleration, or support for every PC game. Those capabilities need separate implementation and testing.
