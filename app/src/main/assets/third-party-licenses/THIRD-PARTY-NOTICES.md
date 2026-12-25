# Third-party notices

BaseplateOS uses third-party software for its ARM64 Linux runtime and interactive terminal.

| Component | Pinned version | License | Upstream |
|---|---:|---|---|
| Termux PRoot | 5.1.107.105 | GPL-2.0 | https://github.com/termux/proot/tree/v5.1.107.105 |
| libtalloc | 2.6.0 | GPL-3.0 | https://www.samba.org/ftp/talloc/talloc-2.6.0.tar.gz |
| libandroid-shmem | 0.7 | BSD-3-Clause | https://github.com/termux/libandroid-shmem/tree/v0.7 |
| Termux terminal-view / terminal-emulator | 0.118.0 | Apache-2.0 (upstream exception) | https://github.com/termux/termux-app/tree/v0.118.3/terminal-view |
| Android Terminal Emulator base code | upstream revision used by Termux | Apache-2.0 | https://github.com/jackpal/Android-Terminal-Emulator |

License texts are stored in this directory:
- `PROOT-COPYING-GPL-2.0.txt`
- `LIBTALLOC-GPL-3.0.txt`
- `LIBANDROID-SHMEM-BSD-3-Clause.txt`
- `ANDROID-TERMINAL-EMULATOR-APACHE-2.0.txt`

The exact package archive filename, SHA-256, size and extracted native-file SHA-256 are recorded by the native runtime preparation script in its build provenance output. Generated binary files are not committed to the repository.

The Termux repository's LICENSE.md explicitly identifies `terminal-view` and `terminal-emulator` as an Apache-2.0 exception based on Android Terminal Emulator code. Their Apache license text is included above. The app does not import Termux's GPL-only main application or `termux-shared` modules.

PRoot is distributed under GPL-2.0. Any later redistribution of the native engine must preserve applicable license notices and satisfy the corresponding source-code availability requirements. The runtime bootstrap intentionally keeps the source project and package metadata pinned so a corresponding source bundle can be produced alongside any future binary distribution.
