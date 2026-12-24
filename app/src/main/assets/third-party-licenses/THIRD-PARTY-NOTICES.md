# Third-party notices

BaseplateOS Mobile uses third-party software for the optional ARM64 Linux userspace runtime.

| Component | Pinned version | License | Upstream |
|---|---:|---|---|
| Termux PRoot | 5.1.107.105 | GPL-2.0 | https://github.com/termux/proot/tree/v5.1.107.105 |
| libtalloc | 2.6.0 | GPL-3.0 | https://www.samba.org/ftp/talloc/talloc-2.6.0.tar.gz |
| libandroid-shmem | 0.7 | BSD-3-Clause | https://github.com/termux/libandroid-shmem/tree/v0.7 |

License texts are stored in this directory:
- `PROOT-COPYING-GPL-2.0.txt`
- `LIBTALLOC-GPL-3.0.txt`
- `LIBANDROID-SHMEM-BSD-3-Clause.txt`

The exact package archive filename, SHA-256, size and extracted native-file SHA-256 are recorded by the native runtime preparation script in its build provenance output. Generated binary files are not committed to the repository.

PRoot is distributed under GPL-2.0. Any later redistribution of the native engine must preserve applicable license notices and satisfy the corresponding source-code availability requirements. The runtime bootstrap intentionally keeps the source project and package metadata pinned so a corresponding source bundle can be produced alongside any future binary distribution.
