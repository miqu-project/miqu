# miquarchive

Native Wayland archive browser, extractor, and creator powered by `libarchive` and `miqutoolkit`.

## Features

- Browse `.zip`, `.tar`, `.tar.gz`, `.tar.xz`, `.tar.zst`, `.tar.bz2`, `.7z`, `.rar`, `.iso`, `.deb`, and `.rpm` archives
- Create `.zip`, `.tar`, `.tar.gz`, `.tar.xz`, `.tar.zst`, and `.tar.bz2` archives via XDG portal picker
- Hardened extraction: rejects `..` path traversal (Zip-Slip), absolute paths, and escaping symlinks/hardlinks; drops unsafe ACL/FFLAGS; RAII `libarchive` handles; `O_CLOEXEC | O_NOFOLLOW` on source reads
- Non-blocking worker thread with progress bar and live inotify theme reload

## Usage

```bash
miquarchive --init-config   # ~/.config/miquarchive/miquarchive.conf
miquarchive archive.tar.gz
```
