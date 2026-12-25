# BaseplateOS desktop runtime

## Implemented experimental display path

The optional graphical environment is installed into the existing Debian ARM64 root filesystem:

- **LXQt core + Openbox** provide the desktop shell and window manager.
- **PCManFM-Qt** provides a graphical file manager.
- **QTerminal** provides a terminal emulator inside the Linux desktop.
- **TigerVNC (Xtigervnc)** creates a virtual X11 display at 1280×720 and 16-bit color depth.
- **noVNC + websockify** expose that display through a local WebSocket endpoint.
- **Android WebView** displays the noVNC client inside BaseplateOS.

This is an X11-over-VNC compatibility path. It is not a native Wayland compositor and does not imply hardware GPU acceleration.

## Startup and local security

Each Desktop start generates a new eight-character VNC password using Android's secure random generator. TigerVNC's `tigervncpasswd -f` filter mode writes the password file inside the Debian guest with owner-only permissions. The session starts with `-SecurityTypes VncAuth` and `-rfbauth`; unauthenticated VNC access is not enabled.

The VNC server and websockify listener bind to loopback only. BaseplateOS waits for the X11 socket and both local TCP ports before signaling that Desktop is ready. The temporary password is shown only during the active session and is cleared when Desktop stops. The password file is removed by the session cleanup handler.

noVNC uses WebSockets, so websockify bridges its browser connection to the local VNC TCP server. See the [noVNC server requirements](https://novnc.com/noVNC/) and [TigerVNC password documentation](https://tigervnc.org/doc/vncpasswd.html).

## APT installation safety

Before installing the graphical packages, BaseplateOS removes only the cached APT list files and forces a fresh metadata download with retries and HTTP cache bypass. APT's signature and `Valid-Until` expiry checks remain enabled; BaseplateOS does not accept expired repository metadata by disabling those checks.

The install log includes the guest's UTC clock. If Debian still reports expired signed metadata after the fresh fetch, the app explains that Android's automatic date/time should be checked or the mirror may need to refresh. APT is not instructed to ignore repository expiry.

## Storage and permissions

All Linux packages and temporary session files stay inside BaseplateOS's app-private Debian storage. The Android app uses its existing Internet permission for repository access and the local WebView connection. It does not request root or broad Android file permissions.

## Validation status

The source includes package-presence checks, authenticated VNC startup, a readiness signal, and a stoppable PRoot session. A successful Android APK build verifies compilation only. It does **not** prove that LXQt, PCManFM-Qt, QTerminal, touch, keyboard, clipboard, rendering performance, or memory use work correctly on a specific phone. These still require on-device testing.

The desktop uses software-rendered virtual X11/VNC output unless a separate graphics bridge is implemented and measured. Performance and compatibility must not be inferred from successful package installation.
