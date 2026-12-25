# BaseplateOS installation modes

BaseplateOS offers two first-install choices from the Home screen:

- **Terminal only** installs the verified Debian ARM64 userspace and keeps the initial download smaller.
- **Desktop + Terminal** installs Debian first, then automatically installs LXQt and the local display bridge. The terminal remains included.

A Terminal-only installation can add the graphical desktop later from Home or the Desktop screen. Adding Desktop reuses the existing Debian installation; it does not reinstall the root filesystem.

Terminal and Desktop screens follow the device orientation rather than forcing landscape. The Android activity uses `adjustResize` so the app layout can respond when the software keyboard is shown.
