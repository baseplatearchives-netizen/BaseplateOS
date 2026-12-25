# BaseplateOS desktop runtime

The optional graphical desktop runs inside the Debian ARM64 root filesystem:

- LXQt core and Openbox provide the desktop shell and window manager.
- TigerVNC provides a virtual X11 display at 1280×720 and 16-bit color depth.
- noVNC plus websockify expose that display only on the Android loopback interface.
- Android WebView displays the noVNC client inside the BaseplateOS Desktop page.

The VNC and websockify listeners bind to 127.0.0.1, not the LAN or public interfaces.
Each start generates a cryptographically random eight-character VNC password. TigerVNC
uses VncAuth and a mode-0600 temporary password file; the password is shown only in the
active Desktop screen and cleared when the session stops. The VNC session is created as
one tracked PRoot PTY process group, so the Stop action terminates the desktop and its
display bridge together.

The install is explicit and optional because the graphical packages consume additional
rootfs storage. All packages are installed in app-private Debian storage. The Android
app only needs its existing INTERNET permission for Debian downloads and the loopback
WebView connection; it does not request root, all-files access, audio or microphone.

This is an X11-over-local-VNC compatibility bridge, not a native Android Wayland
compositor. Desktop graphics are rendered by the VNC server and presented by WebView.
Hardware GPU acceleration is not assumed.
