# BaseplateOS Graphical Desktop

## Current implementation

BaseplateOS now has an experimental Linux desktop path in addition to its Android shell, Debian ARM64 userspace, PRoot command execution and interactive PTY terminal.

The current path is:

1. Debian ARM64 runs inside the app-private PRoot root filesystem.
2. LXQt and Openbox provide a lightweight X11 desktop session.
3. TigerVNC creates a virtual X11 display.
4. noVNC and websockify bridge the display to a local WebView inside BaseplateOS.
5. A temporary VNC password protects each local session; the VNC server and WebSocket bridge bind to loopback.
6. BaseplateOS waits for the X11 socket and local VNC/WebSocket ports before presenting the display as ready.

This is an X11-over-VNC implementation, **not** an embedded Wayland compositor. It does not claim direct GPU acceleration.

## What the install check verifies

The app checks for the LXQt startup command, PCManFM-Qt, QTerminal, TigerVNC, the TigerVNC password utility, dbus-run-session, websockify and the noVNC HTML client. Startup separately verifies the X11 socket and the local VNC and WebSocket ports.

These checks reduce false "installed" or "ready" states; they are not a replacement for testing actual windows and input on a physical Android device.

## Device acceptance tests still required

- Start the session and see the LXQt panel and desktop.
- Open PCManFM-Qt and browse the Debian root filesystem.
- Open QTerminal from the LXQt menu.
- Install and launch at least one additional GUI application from Debian.
- Type into GUI text fields with the Android keyboard.
- Verify touch-to-pointer behavior, scrolling, selection, and window controls.
- Rotate the phone, background/foreground the app, reconnect the WebView, and stop the session.
- Measure idle and active memory/CPU use on the target 4 GB Android device.
- Confirm no VNC, websockify, LXQt or Xvnc processes remain after Stop.

Until these device tests pass, the desktop should be described as an **experimental implementation awaiting on-device validation**, not a fully validated PC-like environment.

## Longer-term graphics direction

A native ARM64 Wayland compositor connected to an Android SurfaceView may eventually improve integration and rendering. This requires a separate native compositor host, controlled Wayland socket sharing, Android surface lifecycle handling, input mapping and measured graphics support. It is a future architecture option, not a dependency bundled by the current VNC implementation.
