# BaseplateOS Graphical Desktop Engineering Plan

## Current state

BaseplateOS currently has a native Android shell, a Debian ARM64 userspace, PRoot command execution and an interactive PTY terminal. It does **not** yet have a graphical Linux desktop. A terminal and package manager are not a replacement for a compositor, X server or window system.

No fake desktop screen is presented as working. The desktop and gaming surfaces must remain marked as unavailable until a real display path exists and has been tested.

## Architecture decision

For a single BaseplateOS APK, the long-term direction is an **embedded Wayland compositor** connected directly to an Android `SurfaceView` or equivalent surface. This avoids requiring users to install a separate X server APK.

A viable architecture has these parts:

1. **Native compositor host** — an ARM64 native component inside the APK starts a Wayland compositor and owns its lifecycle.
2. **Private Wayland socket** — the compositor creates a Unix-domain socket under BaseplateOS app-private storage; the Debian guest receives a controlled bind mount and `XDG_RUNTIME_DIR` / `WAYLAND_DISPLAY`.
3. **Android rendering bridge** — compositor output is presented on an Android surface, with frame scheduling and surface recreation handled when the activity pauses/resumes.
4. **Input bridge** — Android touch, mouse, hardware keyboard, on-screen keyboard and text input are mapped to a Wayland seat and keyboard events.
5. **Legacy X11 support** — Xwayland is added only after native Wayland clients work; it must be built for ARM64 and launched inside the guest.
6. **Optional audio** — PulseAudio/PipeWire-compatible routing is a separate capability, not implied by drawing pixels.
7. **Resource controls** — compositor and guest processes must be visible to BaseplateOS, stoppable as a session, and measured for memory and CPU use.

## Reference implementations to evaluate

These are engineering references, not dependencies already included in BaseplateOS:

- [Local Desktop](https://github.com/artisdom/localdesktop) describes a PRoot-backed ARM64 desktop with an in-app Wayland compositor and Xfce.
- [TAWC](https://github.com/wmww/tawc) describes an Android Wayland compositor, Linux guest runtime and hardware-accelerated graphical applications.
- [WLDroid](https://github.com/Shelnutt2/wldroid) describes a reusable Android Wayland/wlroots-oriented compositor stack.
- [Termux:X11](https://github.com/termux/termux-x11) is a separate X server app and companion package. It is useful as a compatibility reference but is not the target single-APK architecture.

Each upstream project needs an explicit license, maintenance, ABI, native dependency and API compatibility review before code is reused. BaseplateOS does not currently bundle any of these projects.

## Implementation sequence

### Stage A — Android surface and compositor lifecycle
Create a native Android surface host, compositor startup/shutdown controller, Unix-socket ownership and crash recovery. Verify surface resize, rotation, background/foreground and activity recreation.

### Stage B — Wayland client connectivity
Bind the private Wayland socket into Debian, launch a minimal Wayland test client, verify input and render loops, and validate clean teardown. Do not add a full desktop environment until this passes.

### Stage C — desktop session
Add a lightweight ARM64 desktop session, such as a minimal Xfce or another maintained environment, with app launch/exit tracking. Test idle memory use before adding optional desktop components.

### Stage D — compatibility
Add Xwayland only if needed, then test GTK, Qt and SDL applications. Test clipboard, mouse, keyboard layout, IME, audio and multi-window behavior independently.

### Stage E — graphics and games
Measure the device's actual graphics API, driver and available memory. Validate hardware acceleration per device. Software rendering may be useful for basic desktop fallback, but it must be opt-in and clearly marked as slower. Never infer game compatibility from a successful terminal session.

## Acceptance criteria

A graphical desktop is not complete until BaseplateOS can:
- start a real compositor and connect a real Linux GUI client
- display and resize the client on an Android surface
- route touch and keyboard input correctly
- close the desktop session without leaving Linux guest processes behind
- recover cleanly after activity pause/resume and surface recreation
- expose measured memory/CPU use and a reliable Stop action
- pass tests on the target ARM64 device

Until those criteria pass, the desktop bridge remains **not implemented**, and Game Center must not claim GPU or PC-game support.
