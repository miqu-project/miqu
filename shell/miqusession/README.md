# miqusession

Lightweight Wayland desktop session supervisor responsible for launching, monitoring, and cleanly shutting down Miqu shell services.

## Features

- Crash-loop protection with bounded restart backoff
- Control Unix domain socket created with `umask(0077)`, `SOCK_CLOEXEC`, and 2s read/write timeouts
- Safe argv parsing rejecting shell metacharacters
- Clean ordered teardown on `SIGTERM` / `SIGINT`

## Usage

```bash
miqusession --init-config   # ~/.config/miqusession/miqusession.conf
miqusession --help
```
